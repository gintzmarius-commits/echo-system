package main

import (
	"encoding/json"
	"strings"
	"testing"
	"time"
)

// Un faux téléphone et un faux programme Windows notent les ordres qu'ils reçoivent.
func TestCasque(t *testing.T) {
	n, srv := preparer(t)
	annonces := make(chan avis, 8)
	n.notifier = func(a avis) { annonces <- a }
	code, _ := n.associer()
	tel, err := connecter(t, srv, code, false)
	if err != nil {
		t.Fatal(err)
	}
	const buds = "A4C6F0112233"
	defer func(d time.Duration) { tenue = d }(tenue)
	tenue = 60 * time.Millisecond
	ordres := make(chan string, 20)
	refus, rate := "", false
	go func() {
		for {
			p, err := tel.s.lire(tel.ctx)
			if err != nil {
				return
			}
			var q struct{ Faire, Adresse string }
			json.Unmarshal(p.P, &q)
			r := paquet{ID: p.ID, R: json.RawMessage(`true`)}
			if q.Faire != "voir" {
				ordres <- "tel " + q.Faire
			}
			if q.Faire == "lacher" && refus != "" {
				r = paquet{ID: p.ID, E: refus}
			}
			tel.s.ecrire(r)
		}
	}()
	go func() {
		for o := range n.casqueOrdres {
			ordres <- "pc " + strings.TrimSuffix(o, " "+buds)
			if rate && strings.HasPrefix(o, "prendre") {
				n.lireCasque("casque-fait 0")
			} else {
				n.lireCasque("casque-fait 1")
			}
		}
	}()
	dire := func(ici string, joue bool) {
		b, _ := json.Marshal(casque{ici, joue, map[string]string{buds: "Galaxy Buds3", "111111111111": "Enceinte"}})
		tel.s.ecrire(paquet{Ev: "casque", P: b})
	}
	attendus := func(voulus ...string) {
		t.Helper()
		for i, v := range voulus {
			select {
			case o := <-ordres:
				if o != v {
					t.Fatalf("ordre %d : %q au lieu de %q", i, o, v)
				}
			case <-time.After(3 * time.Second):
				t.Fatalf("ordre %d : rien au lieu de %q", i, v)
			}
		}
		select {
		case o := <-ordres:
			t.Fatalf("ordre en trop : %q", o)
		case <-time.After(150 * time.Millisecond):
		}
	}
	calmer := func() {
		n.casquePasse.Lock() // le passage est fini
		n.casquePasse.Unlock()
		n.mu.Lock()
		n.casqueRepos = time.Time{}
		n.mu.Unlock()
	}

	// Connectés au PC. La musique démarre sur le téléphone : ils y vont. Elle continue : rien de plus.
	n.lireCasque("casque " + buds + " 1 " + buds + ",222222222222")
	dire("", false)
	attendus()
	if v := n.voirCasque(); v != (vueCasque{buds, "Galaxy Buds3", "pc", ""}) {
		t.Fatalf("vue %+v", v)
	}
	dire("", true)
	attendus("tel pause", "pc lacher", "tel prendre")
	n.lireCasque("casque - 0 " + buds)
	dire(buds, true)
	calmer()
	attendus()

	// Puis elle démarre sur le PC : ils reviennent, et la goutte le dit.
	n.lireCasque("casque - 1 " + buds)
	attendus("pc pause", "tel lacher", "pc prendre")
	if a := <-annonces; a.Nom != "Galaxy Buds3" || !a.casque {
		t.Fatalf("annonce %+v", a)
	}
	calmer()

	// En plein appel, le téléphone les garde, et la musique du PC reprend sans eux.
	refus = "En appel."
	n.lireCasque("casque - 0 " + buds)
	n.lireCasque("casque - 1 " + buds)
	attendus("pc pause", "tel lacher", "pc reprendre")
	refus = ""
	calmer()

	// S'ils ne viennent pas, le téléphone les reprend, et la lecture suivante joue sans eux.
	rate = true
	n.lireCasque("casque - 0 " + buds)
	n.lireCasque("casque - 1 " + buds)
	attendus("pc pause", "tel lacher", "pc prendre", "tel prendre")
	n.lireCasque("casque - 0 " + buds)
	n.lireCasque("casque - 1 " + buds)
	attendus()
	rate = false
	calmer()

	// Connectés nulle part, on les montre quand même. Les demander ici ne dérange pas l'autre appareil s'ils ne viennent pas.
	dire("", false)
	time.Sleep(100 * time.Millisecond)
	n.lireCasque("casque - 0 " + buds)
	if v := n.voirCasque(); v != (vueCasque{buds, "Galaxy Buds3", "loin", ""}) {
		t.Fatalf("vue %+v", v)
	}
	if n.demanderCasque("pc") != nil {
		t.Fatal("ils auraient dû venir")
	}
	attendus("pc pause", "tel lacher", "pc prendre")
	calmer()
	rate = true
	if n.demanderCasque("pc") == nil {
		t.Fatal("échec passé sous silence")
	}
	attendus("pc pause", "tel lacher", "pc prendre")
	rate = false
	calmer()

	// Connectés aux deux à la fois.
	dire(buds, false)
	time.Sleep(100 * time.Millisecond)
	n.lireCasque("casque " + buds + " 0 " + buds)
	time.Sleep(2 * tenue)
	sur := func(ou string) {
		t.Helper()
		if v := n.voirCasque(); v.Ou != ou {
			t.Fatalf("vue %+v au lieu de %s", v, ou)
		}
	}
	sur("pc") // le dernier qui a joué
	dire(buds, true)
	attendus()
	sur("tel")
	n.lireCasque("casque " + buds + " 1 " + buds)
	attendus("tel pause")
	sur("pc")
	calmer()
	n.demanderCasque("tel")
	attendus("pc pause", "tel reprendre")
	sur("tel")
	calmer()
	// Ce casque tient deux connexions : pour l'avoir sur le téléphone, le PC n'a pas à le lâcher.
	dire("", false)
	time.Sleep(100 * time.Millisecond)
	dire("", true)
	attendus("tel pause", "pc pause", "tel prendre")
	calmer()

	// Des écouteurs que le PC ne connaît pas ne bougent pas.
	dire("111111111111", false)
	time.Sleep(100 * time.Millisecond)
	n.lireCasque("casque - 0 " + buds)
	n.lireCasque("casque - 1 " + buds)
	attendus()
	if v := n.voirCasque(); v != (vueCasque{"111111111111", "Enceinte", "tel", "pc"}) || n.demanderCasque("pc") == nil {
		t.Fatalf("vue %+v", v)
	}
	if n.demanderCasque("frigo") == nil {
		t.Fatal("appareil inconnu accepté")
	}
}
