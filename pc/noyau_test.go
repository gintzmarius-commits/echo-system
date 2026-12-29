package main

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
)

// Même vecteur que android/app/src/test/.../LienTest.kt : les deux programmes doivent chiffrer pareil.
func TestVecteurPartage(t *testing.T) {
	cle, n1, n2 := bytes.Repeat([]byte{1}, 32), bytes.Repeat([]byte{2}, 16), bytes.Repeat([]byte{3}, 16)
	a, b, err := deriver(cle, n1, n2)
	if err != nil {
		t.Fatal(err)
	}
	a.nonce() // deuxième trame, pour vérifier le compteur
	got := hex.EncodeToString(a.aead.Seal(nil, a.nonce(), []byte("salut"), nil)) + " " +
		hex.EncodeToString(b.aead.Seal(nil, b.nonce(), []byte("salut"), nil))
	const attendu = "df32c2f56efbfe034499c0e204e0eadc468e72fa21 f1f1920ade20452954e21cf2deaeed6951f0376824"
	if got != attendu {
		t.Fatalf("got %s", got)
	}
}

type fauxTel struct {
	s   *session
	ctx context.Context
}

func connecter(t *testing.T, srv *httptest.Server, code string, falsifier bool) (*fauxTel, error) {
	t.Helper()
	b, err := base64.RawURLEncoding.DecodeString(strings.TrimPrefix(code, "ECHO1:"))
	if err != nil {
		t.Fatal(err)
	}
	var q struct {
		I string
		K []byte
	}
	json.Unmarshal(b, &q)
	if falsifier {
		q.K[0] ^= 1
	}
	ctx, stop := context.WithTimeout(context.Background(), 20*time.Second)
	t.Cleanup(stop)
	ws, _, err := websocket.Dial(ctx, "ws"+strings.TrimPrefix(srv.URL, "http")+"/lien", nil)
	if err != nil {
		t.Fatal(err)
	}
	nTel := alea(16)
	h, _ := json.Marshal(map[string]any{"id": q.I, "n": nTel})
	ws.Write(ctx, websocket.MessageText, h)
	_, b, err = ws.Read(ctx)
	if err != nil {
		return nil, err
	}
	var r struct{ N []byte }
	json.Unmarshal(b, &r)
	envoi, recu, _ := deriver(q.K, nTel, r.N)
	s := &session{ws: ws, envoi: envoi, recu: recu}
	s.fin, s.fermer = context.WithCancel(ctx)
	s.ecrire(paquet{Ev: "bonjour", P: json.RawMessage(`{"nom":"Xiaomi de test"}`)})
	p, err := s.lire(ctx)
	if err != nil {
		return nil, err
	}
	if p.Ev != "bonjour" {
		t.Fatalf("bonjour attendu, reçu %+v", p)
	}
	return &fauxTel{s, ctx}, nil
}

func preparer(t *testing.T) (*noyau, *httptest.Server) {
	t.Setenv("ECHO_DIR", t.TempDir())
	n, err := nouveauNoyau()
	if err != nil {
		t.Fatal(err)
	}
	srv := httptest.NewServer(n.lien(wifi))
	t.Cleanup(srv.Close)
	return n, srv
}

func TestAssociationEtQuestions(t *testing.T) {
	n, srv := preparer(t)
	notif := make(chan string, 1)
	n.notifier = func(m avis) { notif <- m.Nom + "|" + m.Texte }
	code, _ := n.associer()

	if _, err := connecter(t, srv, code, true); err == nil {
		t.Fatal("une mauvaise clé ne doit pas pouvoir se connecter")
	}
	if n.etat().Relie {
		t.Fatal("la mauvaise clé a relié un téléphone")
	}
	tel, err := connecter(t, srv, code, false)
	if err != nil {
		t.Fatal(err)
	}
	if e := n.etat(); !e.Relie || !e.Connecte || e.Nom != "Xiaomi de test" {
		t.Fatalf("état %+v", e)
	}
	go func() {
		p, _ := tel.s.lire(tel.ctx)
		tel.s.ecrire(paquet{ID: p.ID, R: json.RawMessage(`["` + p.M + `"]`)})
		p, _ = tel.s.lire(tel.ctx)
		tel.s.ecrire(paquet{ID: p.ID, E: "Pas de réseau."})
		tel.s.ecrire(paquet{Ev: "recu", P: json.RawMessage(`{"fil":3,"nom":"Léa","texte":"coucou"}`)})
	}()
	r, err := n.appeler(tel.ctx, "fils", json.RawMessage(`{}`))
	if err != nil || string(r) != `["fils"]` {
		t.Fatalf("%s %v", r, err)
	}
	if _, err = n.appeler(tel.ctx, "envoyer", json.RawMessage(`{}`)); err == nil || err.Error() != "Pas de réseau." {
		t.Fatalf("l'erreur du téléphone doit remonter, reçu %v", err)
	}
	if s := <-notif; s != "Léa|coucou" {
		t.Fatal(s)
	}

	// Le même QR relie encore ce téléphone après un redémarrage du noyau, plus après « oublier ».
	n2, _ := nouveauNoyau()
	if n2.cfg.Tel == nil || n2.cfg.Tel.Nom != "Xiaomi de test" {
		t.Fatal("téléphone non enregistré")
	}
	n.oublier()
	if _, err := connecter(t, srv, code, false); err == nil {
		t.Fatal("un téléphone oublié ne doit plus se connecter")
	}
}

// Une sonnerie s'arrête toujours : quand on décroche, et même si la liaison se coupe.
func TestAppels(t *testing.T) {
	n, srv := preparer(t)
	notif := make(chan string, 4)
	n.notifier = func(m avis) { notif <- fmt.Sprint(m.appel, " ", m.Nom) }
	code, _ := n.associer()
	tel, err := connecter(t, srv, code, false)
	if err != nil {
		t.Fatal(err)
	}
	dire := func(liste string) {
		tel.s.ecrire(paquet{Ev: "appels", P: json.RawMessage(`{"liste":[` + liste + `]}`)})
	}
	attendre := func(voulu string) {
		t.Helper()
		select {
		case s := <-notif:
			if s != voulu {
				t.Fatalf("reçu %q au lieu de %q", s, voulu)
			}
		case <-time.After(5 * time.Second):
			t.Fatalf("%q n'est pas arrivé", voulu)
		}
	}
	dire(`{"etat":"sonne","nom":"Maman"}`)
	attendre("true Maman")
	dire(`{"etat":"actif","nom":"Maman"}`)
	attendre("true ")
	dire(``)
	dire(`{"etat":"sonne","nom":"Zoé"}`)
	attendre("true Zoé")
	tel.s.ws.CloseNow()
	attendre("true ")
}

// Les deux liaisons vivent côte à côte : le Bluetooth porte les questions, le Wi-Fi les photos, et chacun remplace l'autre.
func TestDeuxVoies(t *testing.T) {
	n, srv := preparer(t)
	fil := make(attente)
	mux := http.NewServeMux()
	mux.HandleFunc("/lien", n.lien(bluetooth))
	go http.Serve(fil, mux)
	l, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { l.Close() })
	go func() {
		for {
			c, err := l.Accept()
			if err != nil {
				return
			}
			fil <- brancher(c, "AABBCCDDEEFF")
		}
	}()
	repondre := func(tel *fauxTel, nom string) {
		for {
			p, err := tel.s.lire(tel.ctx)
			if err != nil {
				return
			}
			tel.s.ecrire(paquet{ID: p.ID, R: json.RawMessage(`"` + nom + `"`)})
		}
	}
	code, _ := n.associer()
	parWifi, err := connecter(t, srv, code, false)
	if err != nil {
		t.Fatal(err)
	}
	go repondre(parWifi, "wifi")
	demander := func(m, voulu string) {
		t.Helper()
		if r, err := n.appeler(context.Background(), m, json.RawMessage(`{}`)); err != nil || string(r) != `"`+voulu+`"` {
			t.Fatalf("%s : %s %v au lieu de %s", m, r, err, voulu)
		}
	}
	demander("fils", "wifi")
	parBT, err := connecter(t, &httptest.Server{URL: "http://" + l.Addr().String()}, code, false)
	if err != nil {
		t.Fatal(err)
	}
	go repondre(parBT, "bt")
	demander("fils", "bt")
	demander("image", "wifi")
	if e := n.etat(); e.Voie != "bt" || !e.BT || n.ordreMainsLibres() != "AABBCCDDEEFF -" {
		t.Fatalf("état %+v, ordre %s", e, n.ordreMainsLibres())
	}
	attendre := func(quoi string, f func() bool) {
		t.Helper()
		for range 200 {
			if f() {
				return
			}
			time.Sleep(10 * time.Millisecond)
		}
		t.Fatal(quoi)
	}
	parBT.s.ecrire(paquet{Ev: "appels", P: json.RawMessage(`{"pc":true,"liste":[{"etat":"appelle","nom":"Maman"}]}`)})
	attendre("l'appel mené ici doit sortir ici", func() bool { return n.ordreMainsLibres() == "AABBCCDDEEFF pc" })
	parWifi.s.ws.CloseNow()
	attendre("Wi-Fi coupé", func() bool { n.mu.Lock(); defer n.mu.Unlock(); return n.voies[wifi] == nil })
	if n.ordreMainsLibres() != "AABBCCDDEEFF pc" {
		t.Fatal("perdre le Wi-Fi ne doit pas toucher à l'appel")
	}
	demander("image", "bt")
	parBT.s.ws.CloseNow()
	attendre("plus rien", func() bool { return !n.etat().Connecte && n.ordreMainsLibres() == "AABBCCDDEEFF -" })
}

func TestQRExpire(t *testing.T) {
	n, srv := preparer(t)
	code, _ := n.associer()
	n.expire = time.Now().Add(-time.Second)
	if _, err := connecter(t, srv, code, false); err == nil {
		t.Fatal("QR expiré accepté")
	}
}

func TestPortLocalProtege(t *testing.T) {
	n, _ := preparer(t)
	h := n.web()
	essai := func(hote, jeton string) int {
		r := httptest.NewRequest("GET", "/api/etat", nil)
		r.Host = hote
		if jeton != "" {
			r.AddCookie(&http.Cookie{Name: "echo", Value: jeton})
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w.Code
	}
	bon := "127.0.0.1:" + portLocal
	ouvrir := func(corps string) int {
		r := httptest.NewRequest("POST", "/api/ouvrir", strings.NewReader(corps))
		r.Host = "127.0.0.1:" + portLocal
		r.AddCookie(&http.Cookie{Name: "echo", Value: n.cfg.Jeton})
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w.Code
	}
	for _, corps := range []string{`{"app":"calc"}`, `{"app":"../x"}`, `{"app":"messages","num":"\" & calc"}`, `"messages"`} {
		if c := ouvrir(corps); c != 400 {
			t.Errorf("%s accepté : %d", corps, c)
		}
	}
	if essai(bon, n.cfg.Jeton) != 200 || essai(bon, "") != 403 || essai(bon, "x") != 403 || essai("site.example", n.cfg.Jeton) != 403 {
		t.Fatal("protection du port local incorrecte")
	}
}

// Le lecteur demande un son ou une vidéo par morceaux ; le téléphone n'est sollicité qu'une fois, et rien d'autre ne passe par là.
func TestMediaParMorceaux(t *testing.T) {
	n, srv := preparer(t)
	code, _ := n.associer()
	tel, err := connecter(t, srv, code, false)
	if err != nil {
		t.Fatal(err)
	}
	go func() {
		for _, r := range []string{`{"type":"video/mp4","b":"MDEyMzQ1Njc4OQ=="}`, `{"type":"text/html","b":"PGI+"}`} {
			p, err := tel.s.lire(tel.ctx)
			if err != nil {
				return
			}
			tel.s.ecrire(paquet{ID: p.ID, R: json.RawMessage(r)})
		}
	}()
	h := n.web()
	demander := func(id, morceau string) *httptest.ResponseRecorder {
		r := httptest.NewRequest("GET", "/api/media/"+id, nil)
		r.Host = "127.0.0.1:" + portLocal
		r.Header.Set("Range", morceau)
		r.AddCookie(&http.Cookie{Name: "echo", Value: n.cfg.Jeton})
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w
	}
	if w := demander("p1", "bytes=2-4"); w.Code != 206 || w.Body.String() != "234" || w.Header().Get("Content-Type") != "video/mp4" {
		t.Fatalf("%d %q %s", w.Code, w.Body, w.Header())
	}
	if w := demander("p1", "bytes=8-"); w.Code != 206 || w.Body.String() != "89" {
		t.Fatalf("deuxième morceau : %d %q", w.Code, w.Body)
	}
	if w := demander("p2", "bytes=0-"); w.Code != 415 {
		t.Fatalf("une page web ne doit pas passer par là : %d", w.Code)
	}
}
