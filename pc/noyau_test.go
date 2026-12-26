package main

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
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
	ctx, stop := context.WithTimeout(context.Background(), 5*time.Second)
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
	srv := httptest.NewServer(http.HandlerFunc(n.lien))
	t.Cleanup(srv.Close)
	return n, srv
}

func TestAssociationEtQuestions(t *testing.T) {
	n, srv := preparer(t)
	notif := make(chan string, 1)
	n.notifier = func(nom, texte string, fil int64) { notif <- nom + "|" + texte }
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
	if essai(bon, n.cfg.Jeton) != 200 || essai(bon, "") != 403 || essai(bon, "x") != 403 || essai("site.example", n.cfg.Jeton) != 403 {
		t.Fatal("protection du port local incorrecte")
	}
}
