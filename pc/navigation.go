package main

import (
	"cmp"
	"context"
	"encoding/json"
	"errors"
	"log"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"time"
)

// Ce que Navigateur retient. Les favoris sont les mêmes sur le PC et sur le téléphone ; l'historique reste sur l'appareil où on a lu ;
// et chacun montre à l'autre les onglets qu'il a ouverts.

type favori struct {
	URL   string `json:"url"`
	Titre string `json:"titre"`
	Icone string `json:"icone,omitempty"`
	Date  int64  `json:"date"`          // son dernier changement : le plus récent l'emporte
	Ote   bool   `json:"ote,omitempty"` // retiré : l'autre appareil doit l'apprendre
}
type visite struct {
	URL   string `json:"url"`
	Titre string `json:"titre"`
	Date  int64  `json:"date"`
	N     int    `json:"n"`
}
type pageOuverte struct {
	URL   string `json:"url"`
	Titre string `json:"titre"`
	Icone string `json:"icone,omitempty"`
}
type navigation struct {
	mu       sync.Mutex
	Favoris  []favori      `json:"favoris"`
	Visites  []visite      `json:"visites"`
	Session  []pageOuverte `json:"session"`
	Moteur   string        `json:"moteur,omitempty"`
	lointain []pageOuverte // les onglets du téléphone. Jamais sur le disque
	fichier  string
	attend   *time.Timer
}

const maxVisites = 4000

func ouvrirNavigation() *navigation {
	v := &navigation{fichier: filepath.Join(dossier(), "navigateur.json")}
	if b, err := os.ReadFile(v.fichier); err == nil {
		if err := json.Unmarshal(b, v); err != nil {
			log.Print("navigateur.json illisible : ", err)
		}
	}
	return v
}

// sauver écrit un peu plus tard : une page qui s'ouvre fait plusieurs changements. À appeler avec mu.
func (v *navigation) sauver() {
	if v.attend == nil {
		v.attend = time.AfterFunc(2*time.Second, func() {
			v.mu.Lock()
			defer v.mu.Unlock()
			v.attend = nil
			b, err := json.Marshal(v)
			if err == nil {
				if err = os.WriteFile(v.fichier+".neuf", b, 0o600); err == nil {
					err = os.Rename(v.fichier+".neuf", v.fichier)
				}
			}
			if err != nil {
				log.Print("navigateur : ", err)
			}
		})
	}
}

// pageSure : du web, et rien d'autre. Ce qui vient de l'autre appareil ne doit pas pouvoir ouvrir un fichier ou lancer un programme.
func pageSure(s string) bool {
	u, err := url.Parse(s)
	return err == nil && len(s) < 8000 && (u.Scheme == "http" || u.Scheme == "https") && u.Host != ""
}
func court(s string, n int) string {
	if r := []rune(s); len(r) > n {
		return string(r[:n])
	}
	return s
}
func iconeSure(s string) string {
	if len(s) > 60_000 || !strings.HasPrefix(s, "data:image/") {
		return ""
	}
	return s
}

// fusionner garde, pour chaque adresse, le changement le plus récent. Renvoie vrai si quelque chose a bougé.
func (v *navigation) fusionner(l []favori) (change bool) {
	for _, f := range l {
		f.Titre, f.Icone = court(f.Titre, 200), iconeSure(f.Icone)
		if !pageSure(f.URL) || f.Date > time.Now().Add(time.Hour).UnixMilli() {
			continue
		}
		i := slices.IndexFunc(v.Favoris, func(x favori) bool { return x.URL == f.URL })
		if i < 0 {
			v.Favoris, change = append(v.Favoris, f), true
		} else if f.Date > v.Favoris[i].Date {
			f.Icone = cmp.Or(f.Icone, v.Favoris[i].Icone)
			v.Favoris[i], change = f, true
		}
	}
	if len(v.Favoris) > 500 { // les plus anciens retirés n'ont plus personne à prévenir
		v.Favoris = slices.DeleteFunc(v.Favoris, func(f favori) bool { return f.Ote && time.Since(time.UnixMilli(f.Date)) > 90*24*time.Hour })
	}
	return
}

func (v *navigation) visiter(p pageOuverte) {
	if !pageSure(p.URL) {
		return
	}
	n := 1
	if i := slices.IndexFunc(v.Visites, func(x visite) bool { return x.URL == p.URL }); i >= 0 {
		n = v.Visites[i].N + 1
		v.Visites = slices.Delete(v.Visites, i, i+1)
	}
	v.Visites = append(v.Visites, visite{p.URL, court(p.Titre, 200), time.Now().UnixMilli(), n})
	if len(v.Visites) > maxVisites {
		v.Visites = v.Visites[len(v.Visites)-maxVisites:]
	}
}

// proposer : les pages déjà vues qui ressemblent à ce qu'on tape. Celles où on va souvent d'abord ; sans rien, les dernières.
func (v *navigation) proposer(q string, n int) []visite {
	mots := strings.Fields(sansAccent(q))
	type note struct {
		v visite
		k float64
	}
	var l []note
	for i, x := range v.Visites {
		k := float64(i) / float64(len(v.Visites))
		if len(mots) > 0 {
			u, err := url.Parse(x.URL)
			if err != nil {
				continue
			}
			hote, tout := strings.TrimPrefix(u.Host, "www."), sansAccent(x.Titre+" "+x.URL)
			if !slices.ContainsFunc(mots, func(m string) bool { return !strings.Contains(tout, m) }) {
				k += float64(min(x.N, 20)) / 5
				if strings.HasPrefix(hote, mots[0]) {
					k += 4
				}
				if u.Path == "" || u.Path == "/" {
					k++
				}
			} else {
				continue
			}
		}
		l = append(l, note{x, k})
	}
	slices.SortStableFunc(l, func(a, b note) int { return cmp.Compare(b.k, a.k) })
	r := []visite{}
	for _, x := range l[:min(n, len(l))] {
		r = append(r, x.v)
	}
	return r
}

type etatNav struct {
	Favoris  []favori      `json:"favoris"`
	Session  []pageOuverte `json:"session"`
	Lointain []pageOuverte `json:"lointain"`
	Moteur   string        `json:"moteur"`
}

// etat : ce que montre l'interface. À appeler avec mu.
func (v *navigation) etat() etatNav {
	f := []favori{}
	for _, x := range v.Favoris {
		if !x.Ote {
			f = append(f, x)
		}
	}
	return etatNav{f, append([]pageOuverte{}, v.Session...), append([]pageOuverte{}, v.lointain...), v.Moteur}
}

// partagerNavigation dit au téléphone nos onglets et nos favoris. Il répond par les siens.
func (n *noyau) partagerNavigation() {
	n.nav.mu.Lock()
	p, err := json.Marshal(map[string]any{"favoris": n.nav.Favoris, "onglets": sansIcones(n.nav.Session)})
	n.nav.mu.Unlock()
	if err != nil {
		return
	}
	r, err := n.appeler(context.Background(), "nav", p)
	if err == nil {
		n.recevoirNavigation(r)
	}
}
func sansIcones(l []pageOuverte) []pageOuverte {
	r := []pageOuverte{}
	for _, p := range l {
		r = append(r, pageOuverte{URL: p.URL, Titre: p.Titre})
	}
	return r
}

func (n *noyau) recevoirNavigation(b json.RawMessage) {
	var p struct {
		Favoris []favori
		Onglets []pageOuverte
		Ouvrir  *pageOuverte
		Premier bool // le téléphone vient d'arriver : il attend les nôtres
	}
	if json.Unmarshal(b, &p) != nil {
		return
	}
	n.nav.mu.Lock()
	if n.nav.fusionner(p.Favoris) {
		n.nav.sauver()
	}
	if p.Onglets != nil {
		n.nav.lointain = nil
		for _, o := range p.Onglets[:min(len(p.Onglets), 200)] {
			if pageSure(o.URL) {
				n.nav.lointain = append(n.nav.lointain, pageOuverte{URL: o.URL, Titre: court(o.Titre, 200)})
			}
		}
	}
	e := n.nav.etat()
	n.nav.mu.Unlock()
	n.diffuser("nav", e)
	if p.Premier {
		go n.partagerNavigation()
	}
	if p.Ouvrir != nil && pageSure(p.Ouvrir.URL) {
		n.pageEnvoyee(*p.Ouvrir)
	}
}

// pageEnvoyee : une page lue sur le téléphone continue ici. Dans le navigateur s'il est ouvert, sinon dans une goutte de verre à toucher.
func (n *noyau) pageEnvoyee(p pageOuverte) {
	n.mu.Lock()
	notifier, ouvert := n.notifier, n.fenetresNav > 0
	n.mu.Unlock()
	if ouvert {
		n.diffuser("nav-ouvrir", p.URL)
	}
	if u, err := url.Parse(p.URL); err == nil && notifier != nil {
		notifier(avis{Nom: cmp.Or(court(p.Titre, 80), u.Host), Texte: "Page envoyée de ton téléphone", appli: "page:" + map[bool]string{true: "", false: p.URL}[ouvert]})
	}
}

func (n *noyau) routesNavigation(mux *http.ServeMux) {
	route := func(nom string, f func(p pageOuverte, corps json.RawMessage) (any, error)) {
		mux.HandleFunc("POST /api/nav/"+nom, func(w http.ResponseWriter, r *http.Request) {
			var b json.RawMessage
			var p pageOuverte
			if json.NewDecoder(http.MaxBytesReader(w, r.Body, 4<<20)).Decode(&b) != nil {
				http.Error(w, "requête invalide", http.StatusBadRequest)
				return
			}
			json.Unmarshal(b, &p)
			v, err := f(p, b)
			repondreJSON(w, v, err)
		})
	}
	n.routesExtensions(route)
	verrou := func(f func()) { n.nav.mu.Lock(); f(); n.nav.mu.Unlock() }
	route("etat", func(pageOuverte, json.RawMessage) (e any, _ error) { verrou(func() { e = n.nav.etat() }); return })
	route("visite", func(p pageOuverte, _ json.RawMessage) (any, error) {
		verrou(func() { n.nav.visiter(p); n.nav.sauver() })
		return true, nil
	})
	route("proposer", func(_ pageOuverte, b json.RawMessage) (r any, _ error) {
		var q struct {
			Q string
			N int
		}
		json.Unmarshal(b, &q)
		verrou(func() { r = n.nav.proposer(q.Q, min(max(q.N, 1), 500)) })
		return
	})
	route("oublier", func(p pageOuverte, _ json.RawMessage) (any, error) { // une page, ou tout l'historique
		verrou(func() {
			n.nav.Visites = slices.DeleteFunc(n.nav.Visites, func(x visite) bool { return p.URL == "" || x.URL == p.URL })
			n.nav.sauver()
		})
		return true, nil
	})
	route("favori", func(p pageOuverte, b json.RawMessage) (any, error) {
		var q struct{ Oui bool }
		json.Unmarshal(b, &q)
		if !pageSure(p.URL) {
			return nil, errors.New("Cette page ne peut pas être un favori.")
		}
		var e etatNav
		verrou(func() {
			n.nav.fusionner([]favori{{URL: p.URL, Titre: p.Titre, Icone: p.Icone, Date: time.Now().UnixMilli(), Ote: !q.Oui}})
			n.nav.sauver()
			e = n.nav.etat()
		})
		n.diffuser("nav", e)
		go n.partagerNavigation()
		return true, nil
	})
	route("onglets", func(_ pageOuverte, b json.RawMessage) (any, error) {
		var q struct{ L []pageOuverte }
		if err := json.Unmarshal(b, &q); err != nil {
			return nil, err
		}
		change := false
		verrou(func() {
			q.L = slices.DeleteFunc(q.L, func(p pageOuverte) bool { return !pageSure(p.URL) })
			change = !slices.Equal(sansIcones(q.L), sansIcones(n.nav.Session))
			n.nav.Session = q.L
			n.nav.sauver()
		})
		if change {
			go n.partagerNavigation()
		}
		return true, nil
	})
	route("moteur", func(_ pageOuverte, b json.RawMessage) (any, error) {
		var q struct{ Moteur string }
		json.Unmarshal(b, &q)
		verrou(func() { n.nav.Moteur = court(q.Moteur, 20); n.nav.sauver() })
		return true, nil
	})
	// envoyer : continuer cette page sur le téléphone.
	route("envoyer", func(p pageOuverte, _ json.RawMessage) (any, error) {
		if !pageSure(p.URL) {
			return nil, errors.New("Cette page ne peut pas aller sur le téléphone.")
		}
		b, _ := json.Marshal(map[string]any{"ouvrir": pageOuverte{URL: p.URL, Titre: court(p.Titre, 200)}})
		_, err := n.appeler(context.Background(), "nav", b)
		return true, err
	})
	// ouvrir : un lien venu d'une autre appli de ce PC, quand Navigateur est déjà ouvert.
	route("ouvrir", func(p pageOuverte, _ json.RawMessage) (any, error) {
		if pageSure(p.URL) {
			n.diffuser("nav-ouvrir", p.URL)
		}
		return true, nil
	})
}
