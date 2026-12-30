package main

import (
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// Les trois sources répondent, puis l'une d'elles tombe : les deux autres suffisent. Mêmes réponses que dans PlanTest.kt.
func TestRelais(t *testing.T) {
	const loin = `{"items":[{"name":"PL1","type":["parcel_locker"],"location":{"longitude":21,"latitude":52}}]}`
	panne := false
	s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		q := r.URL.Query()
		rep := ""
		switch {
		case r.URL.Path == "/reverse":
			rep = `{"features":[{"properties":{"city":"Sète","postcode":"34200","countrycode":"FR"}}]}`
		case strings.HasPrefix(r.URL.Path, "/data-fair/"):
			if g := q.Get("geo_distance"); g != "3.696600,43.402800,15000m" {
				t.Error(g)
			}
			rep = `{"results":[{"libelle_du_site":"SETE PRINCIPAL","adresse":"3 QUAI DE BOSC","code_postal":"34200","localite":"SETE","latitude":43.4028,"longitude":3.6966,"caracteristique_du_site":"Bureau de Poste"},{"libelle_du_site":"SANS PLACE"}]}`
		case panne:
			w.WriteHeader(500)
		case r.URL.Path == "/v1/points" && q.Get("city") == "SETE" && q.Get("country") == "FR":
			rep = `{"items":[{"name":"FR1","type":["pok","pop"],"location":{"longitude":3.70,"latitude":43.41},"location_description_1":"TABAC DU PORT","opening_hours":null,"location_247":false,"address":{"line1":"1 RUE X"},"address_details":{"city":"SETE","post_code":"34200"},
				"operating_hours_extended":{"customer":{"monday":[{"start":480,"end":720},{"start":840,"end":1140}],"tuesday":[{"start":480,"end":720},{"start":840,"end":1140}],"wednesday":[{"start":480,"end":720}],"thursday":[],"friday":[],"saturday":[],"sunday":[]}}},
				{"name":"FR2","type":["parcel_locker"],"location":{"longitude":3.71,"latitude":43.41},"location_description_1":null,"opening_hours":"24/7","location_247":true,"address":{"line1":"2 Rue Y"},"address_details":{"city":"Sète","post_code":"34200"},"operating_hours_extended":{"customer":null}}]}`
		case r.URL.Path == "/v1/points": // un filtre inconnu : le service répond comme si de rien n'était
			rep = loin
		default:
			rep = `{"elements":[{"type":"node","id":7,"lat":43.41,"lon":3.7001,"tags":{"amenity":"parcel_locker","brand":"Mondial Relay"}},{"type":"way","id":8,"center":{"lat":43.42,"lon":3.70},"tags":{"amenity":"parcel_locker","brand":"Amazon Locker","name":"Amazon Locker - Plume"}},
				{"type":"node","id":9,"lat":43.42,"lon":3.70,"tags":{"amenity":"parcel_locker","brand":"Amazon Locker"}},{"type":"node","id":10,"lat":43.43,"lon":3.70,"tags":{"shop":"florist","name":"Fleurs","post_office":"post_partner","post_office:brand":"Pickup;UPS"}},{"type":"node","id":11,"lat":43.44,"lon":3.70,"tags":{"amenity":"parcel_locker"}}]}`
		}
		io.WriteString(w, rep)
	}))
	defer s.Close()
	t.Setenv("ECHO_CARTE", s.URL)
	dire := func() (s string) {
		l, err := relais(place{3.6966, 43.4028})
		if err != nil {
			t.Fatal(err)
		}
		for _, x := range l {
			s += strings.Join([]string{x.Nom, x.Genre, x.Adresse, x.Horaires}, "|") + "\n"
		}
		return
	}
	voulu := `Sete Principal|La Poste, bureau|3 Quai de Bosc, 34200 Sete|
Tabac du Port|Mondial Relay, commerce|1 Rue X, 34200 Sete|lun. à mar. 08:00 à 12:00, 14:00 à 19:00
mer. 08:00 à 12:00
jeu. à dim. fermé
Casier FR2|Mondial Relay, casier|2 Rue Y, 34200 Sète|Ouvert jour et nuit
Amazon Locker - Plume|Amazon Locker, casier à colis||
Fleurs|Pickup, point relais||
Casier à colis|Casier à colis||
`
	if vu := dire(); vu != voulu {
		t.Errorf("%s\nau lieu de\n%s", vu, voulu)
	}
	panne = true
	if vu := dire(); vu != strings.SplitAfter(voulu, "\n")[0] {
		t.Error("la panne d'une source ne doit pas cacher les autres :", vu)
	}
}

// Sans Echo-system sur ce PC, Echo-maps marche seule ; et on ne lui demande que ce qui est prévu.
func TestSeule(t *testing.T) {
	t.Setenv("ECHO_DIR", t.TempDir())
	h := web("127.0.0.1:1", "x")
	demander := func(chemin, corps, jeton string) (int, string) {
		r := httptest.NewRequest("POST", chemin, strings.NewReader(corps))
		r.Host = "127.0.0.1:1"
		r.AddCookie(&http.Cookie{Name: "echo", Value: jeton})
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w.Code, w.Body.String()
	}
	if c, b := demander("/api/etat", "{}", "x"); c != 200 || !strings.Contains(b, `"echo":false`) {
		t.Error(c, b)
	}
	for _, e := range [][3]string{{"/api/etat", "{}", "y"}, {"/api/echo/tel/sms", "{}", "x"}, {"/api/echo/oublier", "{}", "x"}, {"/api/naviguer", `"file:///c:/x"`, "x"}} {
		if c, _ := demander(e[0], e[1], e[2]); c != 400 && c != 403 {
			t.Error(e, "accepté :", c)
		}
	}
}
