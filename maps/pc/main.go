// Echo-maps pour Windows : la carte, la recherche, les itinéraires, les transports et les points relais.
// Une appli à part, libre, gratuite et sans publicité (licence MIT). Elle marche seule ; avec Echo-system, elle parle aussi au téléphone.
package main

import (
	"bytes"
	"crypto/rand"
	"embed"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"runtime"
	"slices"
	"time"

	"echo-maps/commun"
)

const (
	titre = "Echo-maps"
	port  = "47802" // toujours le même : la fenêtre y retrouve ses réglages
	echo  = "http://127.0.0.1:47801/api/"
)

var version = "essai" // remplacée par fabriquer.sh

//go:embed ui
var ui embed.FS

var lienSur = regexp.MustCompile(`^https?://[^\s"<>]+$`)

func dossier(nom string) string {
	base, err := os.UserCacheDir() // %LOCALAPPDATA% sous Windows
	if err != nil {
		log.Fatal(err)
	}
	return filepath.Join(base, nom)
}

// jetonEcho : ce qui ouvre la porte d'Echo-system, s'il est installé sur ce PC pour le même utilisateur.
func jetonEcho() string {
	d := os.Getenv("ECHO_DIR")
	if d == "" {
		d = dossier("Echo-system")
	}
	var c struct{ Jeton string }
	b, err := os.ReadFile(filepath.Join(d, "config.json"))
	if err != nil || json.Unmarshal(b, &c) != nil {
		return ""
	}
	return c.Jeton
}

// Ce qu'on demande à Echo-system : où est le téléphone, lui montrer un lieu, lui faire appeler un numéro.
var demandesEcho = []string{"tel/position", "tel/carte", "tel/appeler", "ouvrir"}

func demanderEcho(quoi string, p []byte) (json.RawMessage, error) {
	r, err := http.NewRequest("POST", echo+quoi, bytes.NewReader(p))
	if err != nil {
		return nil, err
	}
	r.AddCookie(&http.Cookie{Name: "echo", Value: jetonEcho()})
	rep, err := (&http.Client{Timeout: 30 * time.Second}).Do(r)
	if err != nil {
		log.Print(err)
		return nil, errors.New("Echo-system est fermé sur ce PC. Ouvre-le, puis réessaie.")
	}
	defer rep.Body.Close()
	b, err := io.ReadAll(io.LimitReader(rep.Body, 1<<20))
	var e struct{ Erreur string }
	if err == nil && rep.StatusCode != 200 {
		json.Unmarshal(b, &e)
		if e.Erreur == "" {
			e.Erreur = "Echo-system n'a pas répondu. Réessaie."
		}
		err = errors.New(e.Erreur)
	}
	return b, err
}

func web(adresse, jeton string) http.Handler {
	mux := http.NewServeMux()
	mux.Handle("GET /", http.FileServerFS(commun.Pages(ui)))
	mux.HandleFunc("POST /api/etat", func(w http.ResponseWriter, r *http.Request) {
		commun.RepondreJSON(w, map[string]bool{"echo": jetonEcho() != ""}, nil)
	})
	mux.HandleFunc("POST /api/carte/{quoi}", func(w http.ResponseWriter, r *http.Request) {
		var d demandeCarte
		if json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&d) != nil {
			http.Error(w, "requête invalide", http.StatusBadRequest)
			return
		}
		if r.PathValue("quoi") == "relais" {
			l, err := relais(d.Place)
			commun.RepondreJSON(w, l, err)
			return
		}
		res, err := demanderCarte(r.PathValue("quoi"), d)
		commun.RepondreJSON(w, res, err)
	})
	mux.HandleFunc("POST /api/echo/{quoi...}", func(w http.ResponseWriter, r *http.Request) {
		p, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 4096))
		if err != nil || !json.Valid(p) || !slices.Contains(demandesEcho, r.PathValue("quoi")) {
			http.Error(w, "requête invalide", http.StatusBadRequest)
			return
		}
		res, err := demanderEcho(r.PathValue("quoi"), p)
		commun.RepondreJSON(w, res, err)
	})
	// Un site s'ouvre dans le navigateur, jamais dans notre fenêtre.
	mux.HandleFunc("POST /api/naviguer", func(w http.ResponseWriter, r *http.Request) {
		var lien string
		if json.NewDecoder(r.Body).Decode(&lien) != nil || !lienSur.MatchString(lien) {
			http.Error(w, "lien refusé", http.StatusBadRequest)
			return
		}
		commun.RepondreJSON(w, true, commun.OuvrirLien(lien))
	})
	// La fenêtre charge elle-même les morceaux de carte, et rien d'autre.
	return commun.Proteger(adresse, jeton, "; connect-src 'self' "+servicePlan, func(url.Values) string { return "/maps.html" }, mux)
}

func main() {
	if commun.RemettreDevant(titre) {
		return
	}
	donnees := dossier(titre)
	if err := os.MkdirAll(donnees, 0o700); err != nil {
		commun.Alerte(titre, err.Error())
		return
	}
	if f, err := os.Create(filepath.Join(donnees, "journal.txt")); err == nil && runtime.GOOS == "windows" {
		log.SetOutput(f)
	}
	l, err := net.Listen("tcp4", "127.0.0.1:"+port)
	if err != nil { // pris par un autre utilisateur de ce PC
		l, err = net.Listen("tcp4", "127.0.0.1:0")
	}
	if err != nil {
		commun.Alerte(titre, err.Error())
		return
	}
	adresse, jeton := l.Addr().String(), rand.Text()
	go http.Serve(l, web(adresse, jeton))
	commun.Fenetre(titre, donnees, "http://"+adresse+"/entrer?jeton="+jeton)
}
