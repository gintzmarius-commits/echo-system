package main

import (
	"bytes"
	"context"
	"crypto/subtle"
	"embed"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"html"
	"io"
	"io/fs"
	"log"
	"mime"
	"net/http"
	"net/url"
	"path"
	"regexp"
	"slices"
	"strings"
	"sync"
	"time"

	qrcode "github.com/skip2/go-qrcode"
)

//go:embed ui
var ui embed.FS

const lienAPK = "https://github.com/gintzmarius-commits/echo-system/releases/latest/download/Echo-system.apk"

var (
	typesImage = regexp.MustCompile(`^image/(jpeg|jpg|png|gif|webp|bmp)$`)
	typesMedia = regexp.MustCompile(`^((audio|video)/[a-z0-9.+-]+|application/ogg)$`)
	lienSur    = regexp.MustCompile(`^(https?://|mailto:)[^\s"<>]+$`)
	numeroSur  = regexp.MustCompile(`^[+\d\s().*#-]{0,40}$`)
)

type media struct {
	id, typ string
	b       []byte
}

func repondreJSON(w http.ResponseWriter, v any, err error) {
	w.Header().Set("Content-Type", "application/json")
	if err != nil {
		w.WriteHeader(http.StatusBadGateway)
		v = map[string]string{"erreur": err.Error()}
	}
	json.NewEncoder(w).Encode(v)
}

func imageQR(texte string) (string, error) {
	b, err := qrcode.Encode(texte, qrcode.Medium, 640)
	return "data:image/png;base64," + base64.StdEncoding.EncodeToString(b), err
}

func (n *noyau) web() http.Handler {
	pages, _ := fs.Sub(ui, "ui")
	mux := http.NewServeMux()
	mux.Handle("GET /", http.FileServerFS(pages))

	mux.HandleFunc("GET /api/etat", func(w http.ResponseWriter, r *http.Request) { repondreJSON(w, n.etat(), nil) })

	mux.HandleFunc("GET /api/evenements", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/event-stream")
		ch := make(chan []byte, 32)
		n.mu.Lock()
		n.abonnes[ch] = true
		n.mu.Unlock()
		defer func() {
			n.mu.Lock()
			delete(n.abonnes, ch)
			if r.URL.Query().Get("app") == "messages" {
				n.lecture = false
			}
			n.mu.Unlock()
		}()
		e, _ := json.Marshal(map[string]any{"ev": "etat", "p": n.etat()})
		fmt.Fprintf(w, "data: %s\n\n", e)
		w.(http.Flusher).Flush()
		for {
			select {
			case <-r.Context().Done():
				return
			case b := <-ch:
				fmt.Fprintf(w, "data: %s\n\n", b)
			case <-time.After(20 * time.Second):
				fmt.Fprint(w, ":\n\n")
			}
			w.(http.Flusher).Flush()
		}
	})

	mux.HandleFunc("POST /api/associer", func(w http.ResponseWriter, r *http.Request) {
		io.Copy(io.Discard, r.Body) // sinon Windows coupe parfois la réponse d'une connexion qui se ferme
		code, err := n.associer()
		if err != nil {
			repondreJSON(w, nil, err)
			return
		}
		img, err := imageQR(code)
		apk, err2 := imageQR(lienAPK)
		if err == nil {
			err = err2
		}
		repondreJSON(w, map[string]any{"code": code, "qr": img, "apk": apk, "secondes": int(dureeQR.Seconds())}, err)
	})

	mux.HandleFunc("POST /api/oublier", func(w http.ResponseWriter, r *http.Request) { repondreJSON(w, true, n.oublier()) })

	mux.HandleFunc("POST /api/lecture", func(w http.ResponseWriter, r *http.Request) {
		var actif bool
		err := json.NewDecoder(r.Body).Decode(&actif)
		n.mu.Lock()
		n.lecture = actif
		n.mu.Unlock()
		repondreJSON(w, true, err)
	})

	// Ouvre une autre fenêtre de la suite, ou la remet devant. num : à qui écrire.
	mux.HandleFunc("POST /api/ouvrir", func(w http.ResponseWriter, r *http.Request) {
		var p struct{ App, Num string }
		if json.NewDecoder(r.Body).Decode(&p) != nil || titres[p.App] == "" || !numeroSur.MatchString(p.Num) {
			http.Error(w, "requête invalide", http.StatusBadRequest)
			return
		}
		if p.Num != "" {
			n.diffuser("ecrire", p.Num) // si Messages est déjà ouvert
		}
		err := lancer(p.App, "--num", p.Num)
		if err != nil {
			log.Print("ouverture : ", err)
			err = fmt.Errorf("%s ne s'ouvre pas. Réinstalle Echo-system.", titres[p.App])
		}
		repondreJSON(w, true, err)
	})

	mux.HandleFunc("POST /api/casque", func(w http.ResponseWriter, r *http.Request) {
		var d demandeCasque
		err := json.NewDecoder(r.Body).Decode(&d)
		if err == nil {
			err = n.demanderCasque(d.Adresse, d.Faire)
		}
		repondreJSON(w, true, err)
	})

	mux.HandleFunc("POST /api/notifs", func(w http.ResponseWriter, r *http.Request) {
		var oui bool
		err := json.NewDecoder(r.Body).Decode(&oui)
		if err == nil {
			err = n.mettreEnVerre(oui)
		}
		repondreJSON(w, true, err)
	})

	mux.HandleFunc("POST /api/carte/{quoi}", func(w http.ResponseWriter, r *http.Request) {
		var d demandeCarte
		if json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&d) != nil {
			http.Error(w, "requête invalide", http.StatusBadRequest)
			return
		}
		res, err := demanderCarte(r.PathValue("quoi"), d)
		repondreJSON(w, res, err)
	})

	mux.HandleFunc("POST /api/bluetooth", func(w http.ResponseWriter, r *http.Request) {
		repondreJSON(w, true, ouvrirLien("ms-settings:bluetooth"))
	})

	// Un lien reçu dans un message s'ouvre dans le navigateur, jamais dans nos fenêtres.
	mux.HandleFunc("POST /api/naviguer", func(w http.ResponseWriter, r *http.Request) {
		var lien string
		if json.NewDecoder(r.Body).Decode(&lien) != nil || !lienSur.MatchString(lien) {
			http.Error(w, "lien refusé", http.StatusBadRequest)
			return
		}
		repondreJSON(w, true, ouvrirLien(lien))
	})

	// Les fenêtres parlent directement au téléphone, le noyau ne garde aucun message.
	mux.HandleFunc("POST /api/tel/{m}", func(w http.ResponseWriter, r *http.Request) {
		p, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 30<<20)) // les pièces jointes : 20 Mo au plus, un tiers de plus en base64
		if err != nil || !json.Valid(p) {
			http.Error(w, "requête invalide", http.StatusBadRequest)
			return
		}
		res, err := n.appeler(r.Context(), r.PathValue("m"), p)
		repondreJSON(w, res, err)
	})

	piece := func(w http.ResponseWriter, r *http.Request) (typ string, b []byte, ok bool) {
		p, _ := json.Marshal(map[string]any{"id": r.PathValue("id"), "entier": strings.HasPrefix(r.URL.Path, "/api/piece/")})
		res, err := n.appeler(r.Context(), "image", p)
		var x struct {
			Type string `json:"type"`
			B    []byte `json:"b"`
		}
		if err != nil || json.Unmarshal(res, &x) != nil {
			http.Error(w, "pièce jointe indisponible", http.StatusBadGateway)
			return "", nil, false
		}
		return x.Type, x.B, true
	}
	mux.HandleFunc("GET /api/image/{id}", func(w http.ResponseWriter, r *http.Request) {
		typ, b, ok := piece(w, r)
		if !ok {
			return
		}
		if !typesImage.MatchString(typ) {
			http.Error(w, "ce n'est pas une image", http.StatusUnsupportedMediaType)
			return
		}
		w.Header().Set("Content-Type", typ)
		w.Header().Set("Cache-Control", "private, max-age=600")
		w.Write(b)
	})
	// Un son ou une vidéo se lit dans la fenêtre. Le lecteur les demande par petits bouts : on garde les derniers.
	var garde struct {
		sync.Mutex
		l []media
	}
	mux.HandleFunc("GET /api/media/{id}", func(w http.ResponseWriter, r *http.Request) {
		id := r.PathValue("id")
		garde.Lock()
		i := slices.IndexFunc(garde.l, func(m media) bool { return m.id == id })
		var m media
		if i >= 0 {
			m = garde.l[i]
		}
		garde.Unlock()
		if i < 0 {
			typ, b, ok := piece(w, r)
			if !ok {
				return
			}
			if !typesMedia.MatchString(typ) {
				http.Error(w, "ce n'est ni un son ni une vidéo", http.StatusUnsupportedMediaType)
				return
			}
			m = media{id, typ, b}
			garde.Lock()
			garde.l = append(garde.l, m)
			if len(garde.l) > 6 {
				garde.l = garde.l[1:]
			}
			garde.Unlock()
		}
		w.Header().Set("Content-Type", m.typ)
		w.Header().Set("Cache-Control", "private, max-age=600")
		http.ServeContent(w, r, "", time.Time{}, bytes.NewReader(m.b))
	})
	// Toute autre pièce s'enregistre, elle ne s'affiche jamais telle quelle dans nos fenêtres.
	mux.HandleFunc("GET /api/piece/{id}", func(w http.ResponseWriter, r *http.Request) {
		if _, b, ok := piece(w, r); ok {
			w.Header().Set("Content-Type", "application/octet-stream")
			w.Header().Set("Content-Disposition", mime.FormatMediaType("attachment", map[string]string{"filename": path.Base(r.URL.Query().Get("nom"))}))
			w.Write(b)
		}
	})

	return n.proteger(mux)
}

func (n *noyau) appeler(ctx context.Context, m string, p json.RawMessage) (json.RawMessage, error) {
	n.mu.Lock()
	s := n.session(m == "image" || len(p) > 20_000)
	n.mu.Unlock()
	if s == nil {
		return nil, errHorsLigne
	}
	ctx, stop := context.WithTimeout(ctx, 6*time.Minute) // un MMS peut prendre 5 minutes
	defer stop()
	return s.appeler(ctx, m, p)
}

// proteger : seules nos fenêtres ont le jeton. Un site web ou un autre utilisateur du PC n'a pas accès aux SMS.
func (n *noyau) proteger(h http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Host != "127.0.0.1:"+portLocal {
			http.Error(w, "interdit", http.StatusForbidden)
			return
		}
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Referrer-Policy", "no-referrer")
		regles := "default-src 'self'; img-src 'self' data: blob:; media-src 'self' blob:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'"
		if r.URL.Path == "/maps.html" || strings.HasPrefix(r.URL.Path, "/carte/") { // la seule fenêtre qui parle à un serveur, celui des morceaux de carte
			regles += "; connect-src 'self' " + servicePlan
		}
		w.Header().Set("Content-Security-Policy", regles)
		bon := func(s string) bool { return subtle.ConstantTimeCompare([]byte(s), []byte(n.cfg.Jeton)) == 1 }
		if r.URL.Path == "/entrer" && bon(r.URL.Query().Get("jeton")) {
			http.SetCookie(w, &http.Cookie{Name: "echo", Value: n.cfg.Jeton, Path: "/", HttpOnly: true, SameSite: http.SameSiteStrictMode})
			vers, q := "/", r.URL.Query()
			if app := q.Get("app"); app != "echo-system" && titres[app] != "" {
				vers = "/" + app + ".html?" + html.EscapeString(url.Values{"fil": q["fil"], "num": q["num"]}.Encode())
			}
			// Page intermédiaire : avec SameSite=Strict, une simple redirection peut perdre le cookie.
			w.Header().Set("Content-Type", "text/html")
			fmt.Fprintf(w, `<meta http-equiv="refresh" content="0;url=%s">`, vers)
			return
		}
		c, err := r.Cookie("echo")
		if err != nil || !bon(c.Value) {
			http.Error(w, "interdit", http.StatusForbidden)
			return
		}
		h.ServeHTTP(w, r)
	})
}
