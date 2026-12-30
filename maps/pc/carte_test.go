package main

import (
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestCarte(t *testing.T) {
	var vu, corps string
	s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		b, _ := io.ReadAll(r.Body)
		vu, corps = r.Method+" "+r.URL.String(), string(b)
		if !strings.HasPrefix(r.UserAgent(), "Echo-maps") {
			t.Error("le service ne sait pas qui l'appelle :", r.UserAgent())
		}
		if strings.Contains(vu, "q=stop") {
			w.WriteHeader(429)
			return
		}
		io.WriteString(w, `{"features":[]}`)
	}))
	defer s.Close()
	t.Setenv("ECHO_CARTE", s.URL)
	sete := place{3.6966, 43.4028}
	for _, c := range []struct {
		quoi, vu, corps string
		d               demandeCarte
	}{
		{"chercher", "GET /api?lang=fr&lat=43.402800&limit=8&lon=3.696600&q=caf%C3%A9+%26+th%C3%A9&zoom=17", "", demandeCarte{Q: "café & thé", Place: sete, Zoom: 19.4}},
		{"autour", "GET /reverse?lang=fr&lat=43.402800&limit=20&lon=3.696600&osm_tag=amenity%3Apharmacy&radius=15", "", demandeCarte{Tag: "amenity:pharmacy", Place: sete}},
		{"trajet", "POST /route", `{"costing":"pedestrian","language":"fr-FR","locations":[{"lat":43.4028,"lon":3.6966},{"lat":43.6,"lon":3.88}],"units":"kilometers"}`, demandeCarte{De: sete, Vers: place{3.88, 43.6}, Mode: "pied"}},
		{"fiche", "POST /api/interpreter", "data=%5Bout%3Ajson%5D%5Btimeout%3A15%5D%3Bway%2842%29%3Bout+tags%3B", demandeCarte{Type: "W", Id: 42}},
		{"arrets", "GET /api/v1/reverse-geocode?numResults=40&place=43.402800%2C3.696600&type=STOP", "", demandeCarte{Place: sete}},
		{"passages", "GET /api/v6/stoptimes?center=43.402800%2C3.696600&language=fr&n=30&radius=150", "", demandeCarte{Place: sete}},
		{"passages", "GET /api/v6/stoptimes?center=43.402800%2C3.696600&language=fr&n=30&radius=50&stopId=fr_a%26b", "", demandeCarte{Place: sete, Arret: "fr_a&b"}},
		{"voyages", "GET /api/v6/plan?fromPlace=43.402800%2C3.696600&language=fr&maxItineraries=8&numItineraries=5&pageCursor=LATER%7C1&toPlace=43.600000%2C3.880000", "", demandeCarte{De: sete, Vers: place{3.88, 43.6}, Suite: "LATER|1"}},
	} {
		if _, err := demanderCarte(c.quoi, c.d); err != nil || vu != c.vu || corps != c.corps {
			t.Errorf("%s : %v\n%s\n%s", c.quoi, err, vu, corps)
		}
	}
	vu = ""
	for quoi, d := range map[string]demandeCarte{"autour": {Tag: "amenity:x&y"}, "trajet": {Mode: "fusée"}, "fiche": {Type: "N;", Id: 3}, "ici": {Place: place{3, 143}}, "autre": {}} {
		if _, err := demanderCarte(quoi, d); err == nil || vu != "" {
			t.Errorf("%s %+v aurait dû être refusé", quoi, d)
		}
	}
	if _, err := demanderCarte("chercher", demandeCarte{Q: "stop"}); err == nil || !strings.Contains(err.Error(), "Trop de demandes") {
		t.Error(err)
	}
}
