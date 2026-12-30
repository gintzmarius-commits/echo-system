package main

import (
	"cmp"
	"encoding/json"
	"fmt"
	"log"
	"math"
	"net/http"
	"net/url"
	"regexp"
	"slices"
	"strings"
	"sync"
	"unicode"
)

// Où déposer ou retirer un colis. Trois sources, demandées ensemble : la liste officielle de La Poste, celle de Mondial Relay,
// et OpenStreetMap pour tous les autres réseaux (Amazon, Vinted Go, Pickup, Relais Colis…), qui ne publient pas la leur.
const (
	servicePoste   = "https://data.laposte.fr"
	serviceMondial = "https://api-global-points.easypack24.net" // InPost, la maison mère
	rayonRelais    = 15000
)

// lieuColis a la forme des lieux de maps.js.
type lieuColis struct {
	Nom      string     `json:"nom"`
	Reseau   string     `json:"-"`
	Genre    string     `json:"genre"`
	Place    [2]float64 `json:"place"`
	Adresse  string     `json:"adresse"`
	Horaires string     `json:"horaires,omitempty"`
	Cle      string     `json:"cle"`
	Type     string     `json:"type,omitempty"`
	Id       int64      `json:"id,omitempty"`
}

func metres(a, b [2]float64) float64 {
	return math.Hypot((a[0]-b[0])*math.Cos(a[1]*math.Pi/180), a[1]-b[1]) * 111195
}

func relais(la place) ([]lieuColis, error) {
	if !la.bonne() {
		return nil, fmt.Errorf("position invalide")
	}
	var (
		r       [3][]lieuColis
		erreurs [3]error
		tous    sync.WaitGroup
	)
	for i, f := range []func(place) ([]lieuColis, error){relaisPoste, relaisMondial, relaisAutres} {
		tous.Go(func() { r[i], erreurs[i] = f(la) })
	}
	tous.Wait()
	if erreurs[0] != nil && erreurs[1] != nil && erreurs[2] != nil {
		return nil, erreurs[0]
	}
	l := reunir(r[0], r[1], r[2])
	ici := [2]float64{la.Lon, la.Lat}
	slices.SortFunc(l, func(a, b lieuColis) int { return cmp.Compare(metres(ici, a.Place), metres(ici, b.Place)) })
	return l[:min(len(l), 100)], nil
}

// reunir : les listes officielles d'abord. Un point d'OpenStreetMap ne s'y ajoute que s'il n'y est pas déjà.
func reunir(poste, mondial, autres []lieuColis) []lieuColis {
	l := slices.Concat([]lieuColis{}, poste, mondial)
	for _, x := range autres {
		if x.Reseau == "Mondial Relay" && len(mondial) > 0 || x.Reseau == "La Poste" && len(poste) > 0 {
			continue
		}
		if !slices.ContainsFunc(l, func(y lieuColis) bool { return y.Reseau == x.Reseau && metres(x.Place, y.Place) < 40 }) {
			l = append(l, x)
		}
	}
	return l
}

func lireRelais(quoi, adresse string, q url.Values, v any) error {
	r, err := http.NewRequest("GET", adresse+"?"+q.Encode(), nil)
	if err != nil {
		return err
	}
	b, err := interroger(quoi, r)
	if err != nil {
		return err
	}
	return json.Unmarshal(b, v)
}

var mot = regexp.MustCompile(`\p{L}+`)

// propre : « TABAC DU PORT » devient « Tabac du Port ». Ce qui est déjà écrit normalement ne change pas.
func propre(s string) string {
	s = strings.TrimSpace(s)
	if strings.IndexFunc(s, unicode.IsLower) >= 0 {
		return s
	}
	premier := true
	return mot.ReplaceAllStringFunc(strings.ToLower(s), func(m string) string {
		petit := !premier && slices.Contains(strings.Fields("de du des la le les et à a au aux en sur sous d l"), m)
		premier = false
		if petit {
			return m
		}
		r := []rune(m)
		r[0] = unicode.ToUpper(r[0])
		return string(r)
	})
}

func virgules(l ...string) string {
	return strings.Join(slices.DeleteFunc(l, func(s string) bool { return strings.TrimSpace(s) == "" }), ", ")
}

func relaisPoste(la place) (l []lieuColis, err error) {
	var r struct {
		Results []struct {
			Nom      string   `json:"libelle_du_site"`
			Adresse  string   `json:"adresse"`
			Code     string   `json:"code_postal"`
			Localite string   `json:"localite"`
			Lat      *float64 `json:"latitude"`
			Lon      *float64 `json:"longitude"`
			Sorte    string   `json:"caracteristique_du_site"`
		}
	}
	// déjà rangés du plus proche au plus loin
	err = lireRelais("poste", adresseCarte(servicePoste)+"/data-fair/api/v1/datasets/laposte-poincont2/lines", url.Values{"size": {"60"}, "geo_distance": {fmt.Sprintf("%.6f,%.6f,%dm", la.Lon, la.Lat, rayonRelais)}}, &r)
	for _, x := range r.Results {
		if x.Lat == nil || x.Lon == nil {
			continue
		}
		genre, s := "La Poste", strings.ToLower(x.Sorte)
		switch {
		case strings.Contains(s, "bureau"):
			genre += ", bureau"
		case strings.Contains(s, "relais"), strings.Contains(s, "partenaire"):
			genre += ", relais"
		case strings.Contains(s, "agence"):
			genre += ", agence"
		}
		l = append(l, lieuColis{Nom: cmp.Or(propre(x.Nom), "La Poste"), Reseau: "La Poste", Genre: genre, Place: [2]float64{*x.Lon, *x.Lat}, Adresse: virgules(propre(x.Adresse), strings.TrimSpace(x.Code+" "+propre(x.Localite))), Cle: "colis"})
	}
	return l, err
}

type plage struct{ Start, End int }

type pointMondial struct {
	Name     string
	Type     []string
	Location struct{ Longitude, Latitude *float64 }
	Nom      string                                `json:"location_description_1"`
	Toujours bool                                  `json:"location_247"`
	Ouvert   string                                `json:"opening_hours"`
	Heures   struct{ Customer map[string][]plage } `json:"operating_hours_extended"`
	Address  struct{ Line1 string }
	Details  struct {
		City string
		Code string `json:"post_code"`
	} `json:"address_details"`
}

func relaisMondial(la place) ([]lieuColis, error) {
	var ou struct {
		Features []struct {
			Properties struct{ City, Postcode, Countrycode string }
		}
	}
	if err := lireRelais("commune", adresseCarte(serviceLieux)+"/reverse", url.Values{"lat": {fmt.Sprintf("%.6f", la.Lat)}, "lon": {fmt.Sprintf("%.6f", la.Lon)}, "limit": {"1"}}, &ou); err != nil {
		return nil, err
	}
	ville, code, pays := "", "", "FR"
	if len(ou.Features) > 0 {
		p := ou.Features[0].Properties
		ville, code, pays = p.City, p.Postcode, cmp.Or(p.Countrycode, pays)
	}
	// Ce service laisse passer sans rien dire un filtre qu'il ne connaît pas : on ne le croit que si ses points sont vraiment près d'ici.
	loin := fmt.Sprint(rayonRelais)
	for _, filtre := range []url.Values{
		{"relative_point": {fmt.Sprintf("%.6f,%.6f", la.Lat, la.Lon)}, "max_distance": {loin}},
		{"relative_post_code": {code}, "max_distance": {loin}},
		{"city": {strings.ToUpper(sansAccent(ville))}},
	} {
		if filtre.Has("relative_post_code") && code == "" || filtre.Has("city") && ville == "" {
			continue
		}
		filtre.Set("country", pays)
		filtre.Set("status", "Operating")
		filtre.Set("per_page", "100")
		filtre.Set("fields", "name,type,location,location_description_1,location_247,opening_hours,operating_hours_extended,address,address_details")
		var r struct{ Items []pointMondial }
		if err := lireRelais("mondial", adresseCarte(serviceMondial)+"/v1/points", filtre, &r); err != nil {
			log.Print("Mondial Relay : ", err)
			continue
		}
		var l []lieuColis
		for _, x := range r.Items {
			if x := x.lieu(); x != nil && metres([2]float64{la.Lon, la.Lat}, x.Place) < rayonRelais {
				l = append(l, *x)
			}
		}
		if len(l) > 0 {
			return l, nil
		}
	}
	return nil, nil
}

func (x pointMondial) lieu() *lieuColis {
	if x.Location.Longitude == nil || x.Location.Latitude == nil {
		return nil
	}
	l := lieuColis{Nom: propre(x.Nom), Reseau: "Mondial Relay", Genre: "Mondial Relay, commerce", Place: [2]float64{*x.Location.Longitude, *x.Location.Latitude}, Cle: "colis"}
	rue := propre(x.Address.Line1)
	if slices.Contains(x.Type, "parcel_locker") {
		l.Genre = "Mondial Relay, casier"
		l.Nom = cmp.Or(l.Nom, "Casier "+x.Name)
	}
	l.Nom = cmp.Or(l.Nom, rue)
	l.Adresse = virgules(rue, strings.TrimSpace(x.Details.Code+" "+propre(x.Details.City)))
	if x.Toujours || x.Ouvert == "24/7" && x.Heures.Customer == nil {
		l.Horaires = "Ouvert jour et nuit"
	} else {
		l.Horaires = semaine(x.Heures.Customer)
	}
	return &l
}

// semaine réunit les jours qui se suivent avec les mêmes heures : « lun. à ven. 08:00 à 19:00 ».
func semaine(h map[string][]plage) string {
	type suite struct{ de, a, heures string }
	var l []suite
	ouvert := false
	for _, j := range [][2]string{{"monday", "lun."}, {"tuesday", "mar."}, {"wednesday", "mer."}, {"thursday", "jeu."}, {"friday", "ven."}, {"saturday", "sam."}, {"sunday", "dim."}} {
		var t []string
		for _, p := range h[j[0]] {
			t = append(t, fmt.Sprintf("%02d:%02d à %02d:%02d", p.Start/60, p.Start%60, p.End/60, p.End%60))
		}
		ouvert = ouvert || t != nil
		heures := cmp.Or(strings.Join(t, ", "), "fermé")
		if n := len(l); n > 0 && l[n-1].heures == heures {
			l[n-1].a = j[1]
		} else {
			l = append(l, suite{j[1], j[1], heures})
		}
	}
	if !ouvert {
		return ""
	}
	var s []string
	for _, x := range l {
		if x.a != x.de {
			x.de += " à " + x.a
		}
		s = append(s, x.de+" "+x.heures)
	}
	return strings.Join(s, "\n")
}

var filiale = regexp.MustCompile(`(?i)mondial|inpost`)

func relaisAutres(la place) (l []lieuColis, err error) {
	ici := fmt.Sprintf("(around:8000,%.6f,%.6f)", la.Lat, la.Lon)
	r, err := requeteOverpass("[out:json][timeout:15];(nwr" + ici + "[amenity=parcel_locker];nwr" + ici + "[post_office=post_partner];nwr" + ici + `["post_office:parcel_pickup"];nwr` + ici + "[parcel_pickup][parcel_pickup!=no];);out center tags 600;")
	if err != nil {
		return nil, err
	}
	b, err := interroger("autres relais", r)
	if err != nil {
		return nil, err
	}
	type coin struct{ Lon, Lat float64 }
	var d struct {
		Elements []struct {
			coin
			Type   string
			Id     int64
			Center *coin
			Tags   map[string]string
		}
	}
	err = json.Unmarshal(b, &d)
	for _, x := range d.Elements {
		c, t := x.coin, x.Tags
		if x.Center != nil {
			c = *x.Center
		}
		marque, sorte := "", "Point relais"
		if t["amenity"] == "parcel_locker" {
			marque, sorte = t["brand"], "Casier à colis"
		}
		marque, _, _ = strings.Cut(cmp.Or(marque, t["post_office:brand"], t["network"], t["operator"]), ";")
		if filiale.MatchString(marque) {
			marque = "Mondial Relay"
		}
		genre := sorte
		if marque != "" {
			genre = marque + ", " + strings.ToLower(sorte[:1]) + sorte[1:]
		}
		l = append(l, lieuColis{
			Nom: cmp.Or(t["name"], marque, sorte), Reseau: cmp.Or(marque, sorte), Genre: genre, Place: [2]float64{c.Lon, c.Lat}, Cle: "colis", Type: strings.ToUpper(x.Type[:min(1, len(x.Type))]), Id: x.Id,
			Adresse: virgules(strings.TrimSpace(t["addr:housenumber"]+" "+t["addr:street"]), strings.TrimSpace(t["addr:postcode"]+" "+t["addr:city"])),
		})
	}
	return l, err
}

// sansAccent pour les villes de France : ce service les écrit « SETE », « BEZIERS ».
func sansAccent(s string) string {
	return strings.NewReplacer("à", "a", "â", "a", "ä", "a", "ç", "c", "é", "e", "è", "e", "ê", "e", "ë", "e", "î", "i", "ï", "i", "ô", "o", "ö", "o", "ù", "u", "û", "u", "ü", "u", "ÿ", "y", "œ", "oe").Replace(strings.ToLower(s))
}
