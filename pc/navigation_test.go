package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestNavigation(t *testing.T) {
	n, srv := preparer(t)
	h := n.web()
	demander := func(route, corps string) string {
		r := httptest.NewRequest("POST", "/api/nav/"+route, strings.NewReader(corps))
		r.Host = "127.0.0.1:" + portLocal
		r.AddCookie(&http.Cookie{Name: "echo", Value: n.cfg.Jeton})
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w.Body.String()
	}
	for _, v := range []string{`{"url":"https://fr.wikipedia.org/wiki/Sète","titre":"Sète"}`, `{"url":"https://www.youtube.com/","titre":"YouTube"}`, `{"url":"https://www.youtube.com/","titre":"YouTube"}`,
		`{"url":"https://exemple.fr/?q=youtube","titre":"Autre chose"}`, `{"url":"file:///C:/secret.txt","titre":"youtube"}`, `{"url":"javascript:alert(1)","titre":"youtube"}`} {
		demander("visite", v)
	}
	var l []visite
	json.Unmarshal([]byte(demander("proposer", `{"q":"you","n":5}`)), &l)
	if len(l) != 2 || l[0].URL != "https://www.youtube.com/" || l[0].N != 2 {
		t.Fatalf("%+v", l)
	}
	json.Unmarshal([]byte(demander("proposer", `{"q":"sete wiki","n":5}`)), &l)
	if len(l) != 1 || l[0].Titre != "Sète" {
		t.Fatalf("sans accent : %+v", l)
	}

	// les favoris : le changement le plus récent l'emporte, dans les deux sens, et une page piégée n'entre pas
	code, _ := n.associer()
	tel, err := connecter(t, srv, code, false)
	if err != nil {
		t.Fatal(err)
	}
	recus := make(chan paquet, 8)
	go func() {
		for {
			p, err := tel.s.lire(tel.ctx)
			if err != nil {
				return
			}
			recus <- p
			tel.s.ecrire(paquet{ID: p.ID, R: json.RawMessage(`{"favoris":[{"url":"https://sete.fr/","titre":"Ville de Sète","date":5},{"url":"file:///etc/passwd","titre":"x","date":5}],"onglets":[{"url":"https://roblox.com/","titre":"Roblox"},{"url":"intent://x","titre":"x"}]}`)})
		}
	}()
	demander("favori", `{"url":"https://www.youtube.com/","titre":"YouTube","oui":true}`)
	if p := <-recus; p.M != "nav" || !strings.Contains(string(p.P), "youtube.com") {
		t.Fatalf("%+v", p)
	}
	var e etatNav
	for range 100 {
		if json.Unmarshal([]byte(demander("etat", `{}`)), &e); len(e.Lointain) > 0 {
			break
		}
		time.Sleep(20 * time.Millisecond)
	}
	if len(e.Favoris) != 2 || len(e.Lointain) != 1 || e.Lointain[0].Titre != "Roblox" {
		t.Fatalf("%+v", e)
	}
	arrive := make(chan avis, 1)
	n.notifier = func(m avis) { arrive <- m }
	tel.s.ecrire(paquet{Ev: "nav", P: json.RawMessage(`{"favoris":[{"url":"https://sete.fr/","date":9,"ote":true},{"url":"https://www.youtube.com/","date":1,"ote":true}],"ouvrir":{"url":"file:///C:/x","titre":"piège"}}`)})
	tel.s.ecrire(paquet{Ev: "nav", P: json.RawMessage(`{"ouvrir":{"url":"https://sete.fr/plages","titre":"Les plages"}}`)})
	if m := <-arrive; m.Nom != "Les plages" || m.appli != "page:https://sete.fr/plages" {
		t.Fatalf("%+v", m)
	}
	if json.Unmarshal([]byte(demander("etat", `{}`)), &e); len(e.Favoris) != 1 || e.Favoris[0].Titre != "YouTube" {
		t.Fatalf("%+v", e.Favoris)
	}

	// tout est gardé, sauf les onglets du téléphone
	demander("onglets", `{"l":[{"url":"https://sete.fr/","titre":"Sète"},{"url":"about:blank"}]}`)
	n.nav.attend.Reset(0)
	time.Sleep(100 * time.Millisecond)
	b, _ := os.ReadFile(filepath.Join(dossier(), "navigateur.json"))
	if v := ouvrirNavigation(); len(v.Session) != 1 || len(v.Visites) != 3 || strings.Contains(string(b), "roblox") {
		t.Fatalf("%s", b)
	}
	demander("oublier", `{}`)
	if json.Unmarshal([]byte(demander("proposer", `{"n":9}`)), &l); len(l) != 0 {
		t.Fatal("l'historique n'est pas vide")
	}
}
