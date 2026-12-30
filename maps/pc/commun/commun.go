// Package commun : ce qu'Echo-maps partage avec les fenêtres d'Echo-system. L'apparence (ui/), la fenêtre, et ce qui la protège.
package commun

import (
	"crypto/subtle"
	"embed"
	"encoding/json"
	"fmt"
	"html"
	"io/fs"
	"net/http"
	"net/url"
)

//go:embed ui
var communs embed.FS

type couches []fs.FS

func (c couches) Open(nom string) (f fs.File, err error) {
	for _, d := range c {
		if f, err = d.Open(nom); err == nil {
			return
		}
	}
	return
}

// Pages réunit le dossier ui d'une appli et les fichiers communs.
func Pages(appli embed.FS) fs.FS {
	siens, _ := fs.Sub(appli, "ui")
	nos, _ := fs.Sub(communs, "ui")
	return couches{siens, nos}
}

func RepondreJSON(w http.ResponseWriter, v any, err error) {
	w.Header().Set("Content-Type", "application/json")
	if err != nil {
		w.WriteHeader(http.StatusBadGateway)
		v = map[string]string{"erreur": err.Error()}
	}
	json.NewEncoder(w).Encode(v)
}

// Proteger : seules nos fenêtres ont le jeton. Un site web ou un autre utilisateur du PC ne peut rien demander.
// entrer donne la première page d'une fenêtre. plus : ce que ses pages ont le droit de faire en plus.
func Proteger(adresse, jeton, plus string, entrer func(url.Values) string, h http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// l'origine : une page servie par un autre programme de ce PC partage nos cookies, elle ne doit rien pouvoir faire non plus
		if o := r.Header.Get("Origin"); r.Host != adresse || o != "" && o != "http://"+adresse {
			http.Error(w, "interdit", http.StatusForbidden)
			return
		}
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; img-src 'self' data: blob:; media-src 'self' blob:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'"+plus)
		bon := func(s string) bool { return subtle.ConstantTimeCompare([]byte(s), []byte(jeton)) == 1 }
		if r.URL.Path == "/entrer" && bon(r.URL.Query().Get("jeton")) {
			http.SetCookie(w, &http.Cookie{Name: "echo", Value: jeton, Path: "/", HttpOnly: true, SameSite: http.SameSiteStrictMode})
			// Page intermédiaire : avec SameSite=Strict, une simple redirection peut perdre le cookie.
			w.Header().Set("Content-Type", "text/html")
			fmt.Fprintf(w, `<meta http-equiv="refresh" content="0;url=%s">`, html.EscapeString(entrer(r.URL.Query())))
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
