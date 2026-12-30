package main

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func creer(t *testing.T, contenu string, morceaux ...string) string {
	t.Helper()
	c := filepath.Join(morceaux...)
	os.MkdirAll(filepath.Dir(c), 0o755)
	if err := os.WriteFile(c, []byte(contenu), 0o644); err != nil {
		t.Fatal(err)
	}
	return c
}

func gesteOK[T any](t *testing.T, d rangement, m string, g geste) T {
	t.Helper()
	r, err := d.faire(m, g)
	if err != nil {
		t.Fatalf("%s : %v", m, err)
	}
	return r.(T)
}

func nomsDe(l []element) string {
	var s []string
	for _, e := range l {
		s = append(s, e.Nom)
	}
	return strings.Join(s, ",")
}

func TestGestesSurLesFichiers(t *testing.T) {
	d, r := rangement{}, t.TempDir()
	a := creer(t, "un", r, "Été.txt")
	creer(t, "caché", r, ".secret")

	neuf := gesteOK[element](t, d, "creer", geste{Dossier: r, Nom: "Vacances"})
	if l, _ := listerDossier(r); nomsDe(l) != "Vacances,Été.txt" {
		t.Fatal(nomsDe(l))
	}
	// deux fois le même nom : le deuxième en prend un autre, rien n'est écrasé
	gesteOK[bool](t, d, "deplacer", geste{Chemins: []string{a}, Dossier: neuf.Chemin, Garder: true})
	gesteOK[bool](t, d, "deplacer", geste{Chemins: []string{a}, Dossier: neuf.Chemin})
	if l, _ := listerDossier(neuf.Chemin); nomsDe(l) != "Été (2).txt,Été.txt" {
		t.Fatal(nomsDe(l))
	}
	if _, err := d.faire("deplacer", geste{Chemins: []string{neuf.Chemin}, Dossier: filepath.Join(neuf.Chemin, "dedans")}); err == nil {
		t.Fatal("un dossier est allé dans lui-même")
	}
	if l := gesteOK[[]element](t, d, "chercher", geste{Chemin: r, Q: "ete"}); len(l) != 2 {
		t.Fatalf("recherche sans accent : %v", l)
	}
	c := gesteOK[string](t, d, "renommer", geste{Chemin: filepath.Join(neuf.Chemin, "Été.txt"), Nom: "../../plage.txt"})
	if filepath.Dir(c) != neuf.Chemin {
		t.Fatal("un nom a changé de dossier : ", c)
	}
	if _, err := d.faire("renommer", geste{Chemin: c, Nom: "Été (2).txt"}); err == nil {
		t.Fatal("renommer a écrasé un autre fichier")
	}
	for _, nom := range []string{"", "..", "con", "NUL.txt", " . "} {
		if n, err := nomSur(nom); err == nil {
			t.Errorf("nom accepté : %q", n)
		}
	}

	// un fichier qui arrive en morceaux ne prend son nom qu'à la fin
	gesteOK[string](t, d, "ecrire", geste{Dossier: r, Nom: "film.mp4", ID: "0123456789abcdef", B: []byte("abc")})
	if l, _ := listerDossier(r); nomsDe(l) != "Vacances" {
		t.Fatal("fichier incomplet visible : ", nomsDe(l))
	}
	f := gesteOK[string](t, d, "ecrire", geste{Dossier: r, Nom: "film.mp4", ID: "0123456789abcdef", De: 3, B: []byte("def"), Fin: true, Date: 1700000000000})
	if m := gesteOK[morceau](t, d, "lire", geste{Chemin: f, De: 2, N: 3}); string(m.B) != "cde" || m.Taille != 6 || m.Date != 1700000000000 || m.Type != "video/mp4" {
		t.Fatalf("%+v", m)
	}
	if _, err := d.faire("ecrire", geste{Dossier: r, Nom: "x", ID: "../../x", B: []byte("x"), Fin: true}); err == nil {
		t.Fatal("identifiant piégé accepté")
	}
}

// Le téléphone n'entre que dans les dossiers de l'utilisateur, et n'en sort par aucun chemin.
func TestDossiersOuverts(t *testing.T) {
	r := t.TempDir()
	t.Setenv("ECHO_FICHIERS", r)
	t.Setenv("ECHO_DIR", t.TempDir())
	dedans := creer(t, "bonjour", r, "Documents", "note.txt")
	dehors := creer(t, "secret", r, "prive", "cle.txt")
	for _, l := range lieuxPC() {
		os.MkdirAll(l.Chemin, 0o755)
	}
	os.Symlink(filepath.Join(r, "prive"), filepath.Join(r, "Documents", "raccourci"))
	d := rangement{lieuxPC()}
	if m := gesteOK[morceau](t, d, "lire", geste{Chemin: dedans, N: 100}); string(m.B) != "bonjour" {
		t.Fatal(string(m.B))
	}
	docs := filepath.Join(r, "Documents")
	for _, g := range []struct {
		m string
		g geste
	}{
		{"lire", geste{Chemin: dehors, N: 9}}, {"lister", geste{Chemin: r}}, {"lister", geste{Chemin: docs + "/../prive"}},
		{"lire", geste{Chemin: filepath.Join(docs, "raccourci", "cle.txt"), N: 9}}, {"ecrire", geste{Dossier: filepath.Join(docs, "raccourci"), Nom: "x", ID: "0123456789abcdef", Fin: true}},
		{"supprimer", geste{Chemins: []string{dedans, dehors}}}, {"deplacer", geste{Chemins: []string{dehors}, Dossier: docs}}, {"deplacer", geste{Chemins: []string{dedans}, Dossier: r}},
		{"lire", geste{Chemin: "note.txt"}}, {"supprimer", geste{Chemins: []string{docs}}}, {"renommer", geste{Chemin: docs, Nom: "autre"}},
	} {
		if _, err := d.faire(g.m, g.g); err == nil {
			t.Errorf("%s %+v accepté", g.m, g.g)
		}
	}
	gesteOK[bool](t, d, "supprimer", geste{Chemins: []string{dedans}})
	if _, err := os.Stat(filepath.Join(dossier(), "corbeille", "note.txt")); err != nil {
		t.Fatal("supprimé sans passer par la corbeille")
	}
}

// repondreFichiers : le faux téléphone fait sur un dossier ce que le vrai fait sur les siens.
func (f *fauxTel) repondreFichiers(d rangement, reponses chan paquet) {
	for {
		p, err := f.s.lire(f.ctx)
		if err != nil {
			return
		}
		m, ok := strings.CutPrefix(p.M, "fichiers.")
		if !ok {
			if p.M == "reponse" {
				reponses <- p
			}
			f.s.ecrire(paquet{ID: p.ID, R: json.RawMessage("true")})
			continue
		}
		var g geste
		json.Unmarshal(p.P, &g)
		r, err := d.faire(m, g)
		if err != nil {
			f.s.ecrire(paquet{ID: p.ID, E: err.Error()})
			continue
		}
		b, _ := json.Marshal(r)
		f.s.ecrire(paquet{ID: p.ID, R: b})
	}
}

func TestTransferts(t *testing.T) {
	pc, tel := t.TempDir(), t.TempDir()
	t.Setenv("ECHO_FICHIERS", pc)
	n, srv := preparer(t)
	for _, l := range lieuxPC() {
		os.MkdirAll(l.Chemin, 0o755)
	}
	code, _ := n.associer()
	f, err := connecter(t, srv, code, false)
	if err != nil {
		t.Fatal(err)
	}
	f.s.ws.SetReadLimit(32 << 20)
	reponses := make(chan paquet, 1)
	go f.repondreFichiers(rangement{}, reponses)

	gros := strings.Repeat("0123456789", 250_000) // plus de deux morceaux
	video := creer(t, gros, tel, "DCIM", "Camera", "plage.mp4")
	creer(t, "", tel, "DCIM", "vide.txt")
	os.Chtimes(video, time.Time{}, time.UnixMilli(1700000000000))
	a, err := n.transferer(context.Background(), transfert{De: "tel", Vers: "pc", Chemins: []string{filepath.Join(tel, "DCIM")}}, rangement{})
	if err != nil {
		t.Fatal(err)
	}
	arrive := filepath.Join(pc, "Téléchargements", "DCIM", "Camera", "plage.mp4")
	b, err := os.ReadFile(arrive)
	if err != nil || string(b) != gros || a.N != 2 || a.Fait != int64(len(gros)) || !a.Fini {
		t.Fatalf("%v %d %+v", err, len(b), a)
	}
	if i, _ := os.Stat(arrive); i.ModTime().UnixMilli() != 1700000000000 {
		t.Fatal("la date de la vidéo est perdue")
	}
	if _, err := n.transferer(context.Background(), transfert{De: "pc", Vers: "tel", Chemins: []string{arrive}, Dossier: tel}, rangement{}); err != nil {
		t.Fatal(err)
	}
	if b, _ := os.ReadFile(filepath.Join(tel, "plage.mp4")); string(b) != gros {
		t.Fatal("mal arrivé sur le téléphone")
	}

	// une vidéo du téléphone se regarde sans être copiée, et on peut y avancer
	h := n.web()
	demander := func(methode, adresse, corps, morceau string) *httptest.ResponseRecorder {
		r := httptest.NewRequest(methode, adresse, strings.NewReader(corps))
		r.Host = "127.0.0.1:" + portLocal
		if morceau != "" {
			r.Header.Set("Range", morceau)
		}
		r.AddCookie(&http.Cookie{Name: "echo", Value: n.cfg.Jeton})
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w
	}
	if w := demander("GET", "/api/fichier/tel?chemin="+url.QueryEscape(video), "", "bytes=2000003-2000006"); w.Code != 206 || w.Body.String() != "3456" || w.Header().Get("Content-Type") != "video/mp4" {
		t.Fatalf("%d %q %v", w.Code, w.Body, w.Header())
	}
	page := creer(t, "<script>1</script>", tel, "piege.html")
	if w := demander("GET", "/api/fichier/tel?chemin="+url.QueryEscape(page), "", ""); w.Header().Get("Content-Type") != "application/octet-stream" || !strings.HasPrefix(w.Header().Get("Content-Disposition"), "attachment") {
		t.Fatalf("une page web s'afficherait dans nos fenêtres : %v", w.Header())
	}
	if w := demander("POST", "/api/deposer/tel?nom=note.txt&dossier="+url.QueryEscape(tel), "du bureau", ""); w.Code != 200 {
		t.Fatal(w.Body)
	}
	if b, _ := os.ReadFile(filepath.Join(tel, "note.txt")); string(b) != "du bureau" {
		t.Fatalf("%q", b)
	}

	// le téléphone demande à voir ce PC : non, tant qu'on ne l'a pas permis ici
	demande := func(m, p string) paquet {
		f.s.ecrire(paquet{Ev: "demande", P: json.RawMessage(`{"n":7,"m":"` + m + `","p":` + p + `}`)})
		return <-reponses
	}
	if r := demande("racines", "{}"); !bytes.Contains(r.P, []byte(`"e":"Sur ton PC`)) || bytes.Contains(r.P, []byte("lieux")) {
		t.Fatalf("%s", r.P)
	}
	arrives := make(chan avis, 1)
	n.notifier = func(m avis) { arrives <- m }
	p, _ := json.Marshal(transfert{De: "tel", Vers: "pc", Chemins: []string{video}})
	if r := demande("transferer", string(p)); bytes.Contains(r.P, []byte(`"e":`)) {
		t.Fatalf("envoyer dans les téléchargements est toujours permis : %s", r.P)
	}
	if m := <-arrives; m.Nom != "plage.mp4" || m.appli != "fichiers:"+filepath.Join(pc, "Téléchargements") {
		t.Fatalf("%+v", m)
	}
	n.notifier = func(avis) {}
	p, _ = json.Marshal(transfert{De: "tel", Vers: "pc", Chemins: []string{video}, Dossier: filepath.Join(pc, "Images")})
	if r := demande("transferer", string(p)); !bytes.Contains(r.P, []byte(`"e":"Sur ton PC`)) {
		t.Fatalf("%s", r.P)
	}
	if w := demander("POST", "/api/ouvert", "true", ""); w.Code != 200 || !n.etat().Ouvert {
		t.Fatal(w.Body)
	}
	if r := demande("racines", "{}"); !bytes.Contains(r.P, []byte("Documents")) || bytes.Contains(r.P, []byte("Disque")) {
		t.Fatalf("%s", r.P)
	}
	p, _ = json.Marshal(geste{Chemin: tel})
	if r := demande("lister", string(p)); !bytes.Contains(r.P, []byte("pas ouvert au téléphone")) {
		t.Fatalf("%s", r.P)
	}
	p, _ = json.Marshal(transfert{De: "tel", Vers: "pc", Chemins: []string{video}, Dossier: filepath.Join(pc, "Images")})
	if r := demande("transferer", string(p)); bytes.Contains(r.P, []byte(`"e":`)) {
		t.Fatalf("%s", r.P)
	}
	if _, err := os.Stat(filepath.Join(pc, "Images", "plage.mp4")); err != nil {
		t.Fatal(err)
	}
	if l := photosPC(); len(l) != 1 || l[0].Album != "Images" {
		t.Fatalf("%+v", l)
	}
}
