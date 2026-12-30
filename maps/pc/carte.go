package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/url"
	"os"
	"regexp"
	"strconv"
	"sync"
	"time"
)

// Echo-maps : la recherche, les itinéraires et les fiches des lieux viennent de services libres, sans compte ni clé. Le noyau les interroge
// pour la fenêtre, en se présentant comme ils le demandent. La fenêtre charge elle-même les morceaux de carte.
const (
	serviceLieux  = "https://geocode.versatiles.org"     // Photon. Au plus 5 demandes par seconde
	serviceTrajet = "https://valhalla1.openstreetmap.de" // Valhalla, tenu par FOSSGIS. Au plus une par seconde
	serviceFiches = "https://overpass-api.de"            // Overpass
	servicePlan   = "https://tiles.versatiles.org"       // les morceaux de carte
)

var (
	clientCarte = http.Client{Timeout: 20 * time.Second}
	tagSur      = regexp.MustCompile(`^[a-z_]+:[a-z_]+$`)
	typesOSM    = map[string]string{"N": "node", "W": "way", "R": "relation"}
	couts       = map[string]string{"voiture": "auto", "velo": "bicycle", "pied": "pedestrian"}
)

type place struct{ Lon, Lat float64 }

func (p place) bonne() bool { return p.Lat >= -90 && p.Lat <= 90 && p.Lon >= -180 && p.Lon <= 180 }

type demandeCarte struct {
	Q        string
	Place    place // autour d'où chercher, ou le lieu lui-même
	Zoom     float64
	Tag      string // amenity:pharmacy…
	De, Vers place
	Mode     string
	Type     string // N, W ou R : le genre d'objet d'OpenStreetMap
	Id       int64
}

// requete traduit une demande de la fenêtre pour le service qui y répond.
func (d demandeCarte) requete(quoi string) (*http.Request, error) {
	if !d.Place.bonne() || !d.De.bonne() || !d.Vers.bonne() {
		return nil, errors.New("position invalide")
	}
	nombre := func(f float64) string { return strconv.FormatFloat(f, 'f', 6, 64) }
	q := url.Values{"lang": {"fr"}, "lat": {nombre(d.Place.Lat)}, "lon": {nombre(d.Place.Lon)}}
	switch quoi {
	case "chercher":
		q.Set("q", d.Q)
		q.Set("limit", "8")
		q.Set("zoom", strconv.Itoa(int(min(max(d.Zoom, 5), 17))))
		return http.NewRequest("GET", adresseCarte(serviceLieux)+"/api?"+q.Encode(), nil)
	case "autour", "ici":
		q.Set("limit", "1")
		if quoi == "autour" {
			if !tagSur.MatchString(d.Tag) {
				return nil, errors.New("genre de lieu inconnu")
			}
			q.Set("osm_tag", d.Tag)
			q.Set("limit", "20")
			q.Set("radius", "15")
		}
		return http.NewRequest("GET", adresseCarte(serviceLieux)+"/reverse?"+q.Encode(), nil)
	case "trajet":
		cout := couts[d.Mode]
		if cout == "" {
			return nil, errors.New("moyen de transport inconnu")
		}
		b, _ := json.Marshal(map[string]any{
			"locations": []map[string]float64{{"lat": d.De.Lat, "lon": d.De.Lon}, {"lat": d.Vers.Lat, "lon": d.Vers.Lon}},
			"costing":   cout, "language": "fr-FR", "units": "kilometers",
		})
		return http.NewRequest("POST", adresseCarte(serviceTrajet)+"/route", bytes.NewReader(b))
	case "fiche":
		typ := typesOSM[d.Type]
		if typ == "" || d.Id <= 0 {
			return nil, errors.New("lieu inconnu")
		}
		b := url.Values{"data": {fmt.Sprintf("[out:json][timeout:15];%s(%d);out tags;", typ, d.Id)}}.Encode()
		r, err := http.NewRequest("POST", adresseCarte(serviceFiches)+"/api/interpreter", bytes.NewReader([]byte(b)))
		if err == nil {
			r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		}
		return r, err
	}
	return nil, errors.New("demande inconnue")
}

// adresseCarte : les essais automatiques remplacent tous ces services par scripts/faux_carte.py.
func adresseCarte(service string) string {
	if a := os.Getenv("ECHO_CARTE"); a != "" {
		return a
	}
	return service
}

var (
	tourTrajet    sync.Mutex // une demande d'itinéraire à la fois, et une par seconde
	dernierTrajet time.Time
)

func demanderCarte(quoi string, d demandeCarte) (json.RawMessage, error) {
	r, err := d.requete(quoi)
	if err != nil {
		return nil, err
	}
	if quoi == "trajet" {
		tourTrajet.Lock()
		defer tourTrajet.Unlock()
		time.Sleep(time.Until(dernierTrajet.Add(time.Second)))
		defer func() { dernierTrajet = time.Now() }()
	}
	r.Header.Set("User-Agent", "Echo-maps (+https://github.com/gintzmarius-commits/echo-system)")
	rep, err := clientCarte.Do(r)
	if err != nil {
		log.Printf("carte, %s : %v", quoi, err)
		return nil, errors.New("Pas de réponse. Vérifie ta connexion à Internet.")
	}
	defer rep.Body.Close()
	b, err := io.ReadAll(io.LimitReader(rep.Body, 8<<20))
	switch {
	case err != nil:
		return nil, errors.New("La réponse a été coupée. Réessaie.")
	case rep.StatusCode == 429:
		return nil, errors.New("Trop de demandes d'affilée. Attends quelques secondes, puis réessaie.")
	case quoi == "trajet" && rep.StatusCode == 400:
		return nil, errors.New("Aucun chemin trouvé entre ces deux endroits.")
	case rep.StatusCode != 200 || !json.Valid(b):
		log.Printf("carte, %s : %s", quoi, rep.Status)
		return nil, errors.New("Ce service de carte est en panne pour l'instant. Réessaie plus tard.")
	}
	return b, nil
}
