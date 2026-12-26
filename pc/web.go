package main

import (
	"context"
	"crypto/subtle"
	"embed"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"io"
	"io/fs"
	"net/http"
	"net/url"
	"regexp"
	"time"

	qrcode "github.com/skip2/go-qrcode"
)

//go:embed ui
var ui embed.FS

const lienAPK = "https://github.com/gintzmarius-commits/echo-system/releases/latest/download/Echo-system.apk"

var typesImage = regexp.MustCompile(`^image/(jpeg|jpg|png|gif|webp|bmp)$`)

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

	mux.HandleFunc("POST /api/ouvrir", func(w http.ResponseWriter, r *http.Request) {
		repondreJSON(w, true, lancer("messages"))
	})

	// Les fenêtres parlent directement au téléphone, le noyau ne garde aucun message.
	mux.HandleFunc("POST /api/tel/{m}", func(w http.ResponseWriter, r *http.Request) {
		p, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 1<<20))
		if err != nil || !json.Valid(p) {
			http.Error(w, "requête invalide", http.StatusBadRequest)
			return
		}
		res, err := n.appeler(r.Context(), r.PathValue("m"), p)
		repondreJSON(w, res, err)
	})

	mux.HandleFunc("GET /api/image/{id}", func(w http.ResponseWriter, r *http.Request) {
		p, _ := json.Marshal(map[string]string{"id": r.PathValue("id")})
		res, err := n.appeler(r.Context(), "image", p)
		var img struct {
			Type string `json:"type"`
			B    []byte `json:"b"`
		}
		if err != nil || json.Unmarshal(res, &img) != nil || !typesImage.MatchString(img.Type) {
			http.Error(w, "image indisponible", http.StatusBadGateway)
			return
		}
		w.Header().Set("Content-Type", img.Type)
		w.Header().Set("Cache-Control", "private, max-age=86400")
		w.Write(img.B)
	})

	return n.proteger(mux)
}

func (n *noyau) appeler(ctx context.Context, m string, p json.RawMessage) (json.RawMessage, error) {
	n.mu.Lock()
	s := n.ses
	n.mu.Unlock()
	if s == nil {
		return nil, errHorsLigne
	}
	ctx, stop := context.WithTimeout(ctx, 75*time.Second) // un envoi de SMS peut prendre 60 s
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
		w.Header().Set("Content-Security-Policy", "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'")
		bon := func(s string) bool { return subtle.ConstantTimeCompare([]byte(s), []byte(n.cfg.Jeton)) == 1 }
		if r.URL.Path == "/entrer" && bon(r.URL.Query().Get("jeton")) {
			http.SetCookie(w, &http.Cookie{Name: "echo", Value: n.cfg.Jeton, Path: "/", HttpOnly: true, SameSite: http.SameSiteStrictMode})
			vers := "/"
			if r.URL.Query().Get("app") == "messages" {
				vers = "/messages.html?fil=" + url.QueryEscape(r.URL.Query().Get("fil"))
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
