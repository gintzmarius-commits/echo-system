package main

import (
	"encoding/json"
	"fmt"
	"slices"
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
	partages := make(chan string, 20)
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
			if strings.HasPrefix(o, "partager") {
				partages <- strings.Fields(o)[1]
				continue
			}
			ordres <- "pc " + strings.Fields(o)[0]
			if a, prend := strings.CutPrefix(o, "prendre "); prend && !slices.ContainsFunc(n.voirCasques(), func(v vueCasque) bool { return v.Adresse == a && v.Ou == "pc" && v.Passe }) {
				t.Error("sa bulle n'est pas encore sur le PC")
			}
			if rate && strings.HasPrefix(o, "prendre") {
				n.lireCasque("casque-fait 0")
			} else {
				n.lireCasque("casque-fait 1")
			}
		}
	}()
	const autre = "111111111111"
	dire := func(joue bool, ici ...string) {
		b, _ := json.Marshal(casque{ici, joue, map[string]string{buds: "Galaxy Buds3", autre: "ACCENTUM"}})
		tel.s.ecrire(paquet{Ev: "casque", P: b})
		time.Sleep(60 * time.Millisecond)
	}
	pc := func(ici string, joue int) { n.lireCasque(fmt.Sprintf("casque %s %d %s,%s", ici, joue, buds, autre)) }
	vue := func(a string) vueCasque {
		for _, v := range n.voirCasques() {
			if v.Adresse == a {
				return v
			}
		}
		return vueCasque{}
	}
	sur := func(a, ou, fixe string) {
		t.Helper()
		if v := vue(a); v.Ou != ou || v.Fixe != fixe {
			t.Fatalf("%+v au lieu de %q, %q", v, ou, fixe)
		}
	}
	demander := func(a, faire string) {
		t.Helper()
		if err := n.demanderCasque(a, faire); err != nil {
			t.Fatal(faire, " : ", err)
		}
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

	// Le premier casque connu des deux entre tout seul dans l'écosystème, les autres attendent qu'on les ajoute.
	pc(buds, 0)
	dire(false)
	attendus()
	if v := vue(buds); v != (vueCasque{buds, "Galaxy Buds3", true, "", "pc", false, false, ""}) {
		t.Fatalf("vue %+v", v)
	}
	if v := vue(autre); v != (vueCasque{autre, "ACCENTUM", false, "", "", false, false, ""}) {
		t.Fatalf("vue %+v", v)
	}

	// La musique démarre sur le téléphone : ils y vont. Elle continue : rien de plus.
	dire(true)
	attendus("tel pause", "pc lacher", "tel prendre")
	pc("-", 0)
	dire(true, buds)
	calmer()
	attendus()

	// Puis elle démarre sur le PC : ils reviennent, et la goutte le dit.
	pc("-", 1)
	attendus("pc pause", "tel lacher", "pc prendre")
	if a := <-annonces; a.Nom != "Galaxy Buds3" || !a.casque {
		t.Fatalf("annonce %+v", a)
	}
	calmer()

	// En plein appel, le téléphone les garde, et la musique du PC reprend sans eux.
	refus = "En appel."
	pc("-", 0)
	pc("-", 1)
	attendus("pc pause", "tel lacher", "pc reprendre")
	refus = ""
	calmer()

	// S'ils ne viennent pas, le téléphone les reprend, et la lecture suivante joue sans eux.
	rate = true
	pc("-", 0)
	pc("-", 1)
	attendus("pc pause", "tel lacher", "pc prendre", "tel prendre")
	pc("-", 0)
	pc("-", 1)
	attendus()
	rate = false
	calmer()

	// Un casque qu'on n'a pas ajouté ne bouge pas.
	pc("-", 0)
	dire(false, autre)
	pc("-", 1)
	attendus()

	// Ajouté, il suit le son comme le premier.
	demander(autre, "ajouter")
	pc("-", 0)
	pc("-", 1)
	attendus("pc pause", "tel lacher", "pc prendre")
	calmer()
	// Un chacun : le PC joue dans le sien, qu'on vient d'allumer. Il ne prend pas celui du téléphone.
	pc(buds, 0)
	pc(buds, 1)
	attendus()
	// La lecture passe au téléphone : c'est celui qu'on écoutait qui suit, même si le téléphone en a déjà un.
	dire(true, autre)
	attendus("tel pause", "pc lacher", "tel prendre")
	dire(false, autre)
	calmer()
	pc("-", 0)

	// Glissé dans la bulle du téléphone, il y reste quand la musique démarre sur le PC.
	demander(autre, "fixer-tel")
	attendus()
	pc("-", 0)
	pc("-", 1)
	attendus()
	sur(autre, "tel", "tel")
	// S'il se connecte aussi au PC, le PC le laisse, sans rien mettre en pause.
	pc(autre, 1)
	attendus("pc ecarter")
	calmer()
	// Glissé dans celle du PC : le téléphone lâche la musique, et seulement elle, puisqu'il tient les deux.
	demander(autre, "fixer-pc")
	attendus("tel lacher-musique")
	calmer()
	dire(false)
	sur(autre, "pc", "pc")
	dire(true)
	attendus()
	// Il revient sur le téléphone tout seul : le PC le reprend.
	pc("-", 0)
	dire(false, autre)
	attendus("pc pause", "tel ecarter-musique", "pc prendre")
	dire(false)
	calmer()
	// Un casque gardé n'empêche pas un autre de suivre le son.
	pc(autre, 0)
	dire(false, buds)
	pc(autre, 1)
	attendus("pc pause", "tel lacher", "pc prendre")
	calmer()
	// Deux casques sur le PC : il joue dans les deux. Un seul : comme d'habitude.
	for _, c := range [][2]string{{buds + "," + autre, buds + "," + autre}, {autre, "-"}} {
		pc(c[0], 0)
		for o := ""; o != c[1]; {
			select {
			case o = <-partages:
			case <-time.After(3 * time.Second):
				t.Fatalf("partage %q attendu", c[1])
			}
		}
	}
	n.lireCasque("casque-muets " + autre)
	if v := vue(autre); !v.Muet || vue(buds).Muet {
		t.Fatalf("vue %+v", v)
	}
	n.lireCasque("casque-muets -")
	// Deux demandes à la fois : la deuxième attend son tour, et sa bulle est déjà arrivée.
	demander(autre, "liberer")
	pc(autre+","+buds, 0)
	dire(false)
	calmer()
	n.casquePasse.Lock()
	fini := make(chan error, 2)
	for _, a := range []string{buds, autre} {
		go func() { fini <- n.demanderCasque(a, "tel") }()
	}
	time.Sleep(60 * time.Millisecond)
	sur(buds, "tel", "")
	sur(autre, "tel", "")
	n.casquePasse.Unlock()
	for range 2 {
		if err := <-fini; err != nil {
			t.Fatal(err)
		}
	}
	for len(ordres) > 0 {
		<-ordres
	}
	calmer()
	pc(autre, 0)
	demander(autre, "fixer-pc")
	attendus()
	// Le choix survit à un redémarrage.
	if c, err := lireConfig(); err != nil || !slices.Equal(c.Casques, []ajoute{{buds, "Galaxy Buds3", ""}, {autre, "ACCENTUM", "pc"}}) {
		t.Fatalf("config %+v, %v", c.Casques, err)
	}
	// Glissé dehors pendant que le téléphone joue : il y va.
	pc(autre, 0)
	dire(true)
	go n.demanderCasque(autre, "liberer")
	attendus("tel pause", "pc pause", "tel prendre")
	calmer()
	demander(autre, "retirer")

	// Connectés nulle part, ils n'ont plus de place.
	dire(false)
	pc("-", 0)
	sur(buds, "", "")
	pc("-", 1)
	pc("-", 0)

	// Connectés aux deux à la fois.
	dire(false, buds)
	pc(buds, 0)
	time.Sleep(2 * tenue)
	sur(buds, "pc", "") // le dernier qui a joué
	dire(true, buds)
	attendus()
	sur(buds, "tel", "")
	pc(buds, 1)
	attendus("pc pause", "tel lacher-musique", "pc prendre")
	calmer()
	sur(buds, "pc", "")
	// Plus rien ne joue sur le téléphone, mais il a eu le son en dernier : il doit quand même lâcher la musique.
	dire(false, buds)
	pc(buds, 0)
	dire(true, buds)
	dire(false, buds)
	pc(buds, 1)
	attendus("pc pause", "tel lacher-musique", "pc prendre")
	calmer()
	// Le PC l'avait déjà : rien à faire.
	pc(buds, 0)
	pc(buds, 1)
	attendus()
	demander(buds, "tel")
	attendus("pc pause", "tel reprendre")
	sur(buds, "tel", "")
	calmer()
	// Ce casque tient deux connexions : pour l'avoir sur le téléphone, le PC n'a pas à le lâcher.
	dire(false)
	dire(true)
	attendus("tel pause", "pc pause", "tel prendre")
	calmer()

	// Des écouteurs que l'autre ne connaît pas : on dit où les appairer. Leur nom vient de Windows si le téléphone ne les connaît pas.
	n.lireCasque("casque-nom 222222222222 Mon casque")
	n.lireCasque("casque 222222222222 0 222222222222")
	if v := vue("222222222222"); v != (vueCasque{"222222222222", "Mon casque", false, "", "pc", false, false, "tel"}) || n.demanderCasque("222222222222", "fixer-tel") == nil {
		t.Fatalf("vue %+v", v)
	}
	for _, d := range [][2]string{{buds, "frigo"}, {buds, "fixer-frigo"}, {"333333333333", "ajouter"}} {
		if n.demanderCasque(d[0], d[1]) == nil {
			t.Fatalf("%v accepté", d)
		}
	}
}
