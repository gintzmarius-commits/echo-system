package main

import (
	"cmp"
	"context"
	_ "embed"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"maps"
	"slices"
	"strings"
	"time"
)

// Les casques ajoutés à l'écosystème suivent le son : quand il démarre sur un appareil, ils quittent l'autre pour lui.
// Ceux qu'on a glissés dans la bulle d'un appareil y restent, d'où que sorte le son.
// Des Galaxy Buds ne tiennent qu'une connexion à la fois, alors l'un doit lâcher avant que l'autre prenne. D'autres casques en tiennent deux :
// là, le PC n'a qu'à se mettre en pause, et le téléphone ne lâche que la musique. Le noyau voit les deux, c'est lui qui décide.

const (
	surPC = iota
	surTel
)

var (
	cotes = [2]string{"pc", "tel"}
	noms  = [2]string{"PC", "téléphone"}
	tenue = 8 * time.Second
)

//go:embed casque.png
var imageCasque []byte

// casque : ce que dit un appareil. echo-mains-libres.exe pour le PC (mainslibres/src/casque.rs), Casque.kt pour le téléphone.
type casque struct {
	Ici  []string          `json:"ici"`  // les adresses des casques connectés à cet appareil, d'abord celui d'où sort le son
	Joue bool              `json:"joue"` // de la musique ou une vidéo y joue
	Noms map[string]string `json:"noms"` // tous ceux qu'il connaît
}

// ajoute : un casque que l'utilisateur a mis dans l'écosystème, gardé dans config.json.
type ajoute struct {
	Adresse string `json:"adresse"`
	Nom     string `json:"nom"`
	Fixe    string `json:"fixe"` // pc ou tel : il reste sur cet appareil. Vide : il suit le son
}

// vueCasque : ce que montrent les fenêtres et le téléphone, pour chaque casque connu.
type vueCasque struct {
	Adresse string `json:"adresse"`
	Nom     string `json:"nom"`
	Ajoute  bool   `json:"ajoute"`
	Fixe    string `json:"fixe"`
	Ou      string `json:"ou"`     // pc, tel, deux s'il est connecté aux deux et que rien n'a encore joué, vide s'il n'est pas connecté
	Passe   bool   `json:"passe"`  // il est en route vers là
	Muet    bool   `json:"muet"`   // sur le PC avec un autre casque, mais Windows n'y joue pas : son pilote n'en sert qu'un à la fois
	Manque  string `json:"manque"` // pc ou tel : l'appareil avec lequel il faut encore l'appairer
}

var errOccupe = errors.New("Tes écouteurs servent à un appel en cours.")

// chercherCasque renvoie ce que l'utilisateur a choisi pour ce casque, ou nil s'il ne l'a pas ajouté. À appeler avec mu.
func (n *noyau) chercherCasque(adresse string) *ajoute {
	if i := slices.IndexFunc(n.cfg.Casques, func(e ajoute) bool { return e.Adresse == adresse }); i >= 0 {
		return &n.cfg.Casques[i]
	}
	return nil
}

// suitLeSon : ajouté, et pas glissé dans une bulle. À appeler avec mu.
func (n *noyau) suitLeSon(adresse string) bool {
	e := n.chercherCasque(adresse)
	return e != nil && e.Fixe == ""
}

// aCeder renvoie le casque que cet appareil peut prendre à l'autre : celui dont on se sert, c'est-à-dire le dernier allumé ou écouté.
// Le son ne va de toute façon que dans un seul, alors les autres ne bougent pas. À appeler avec mu.
func (n *noyau) aCeder(vers int) string {
	ici, la := n.casques[vers], n.casques[1-vers]
	peut := func(a string) bool {
		_, connu := ici.Noms[a]
		return connu && n.suitLeSon(a)
	}
	if d := n.casqueDernier; slices.Contains(la.Ici, d) && !slices.Contains(ici.Ici, d) && peut(d) {
		return d
	}
	if i := slices.IndexFunc(la.Ici, peut); i >= 0 && !slices.ContainsFunc(ici.Ici, n.suitLeSon) {
		return la.Ici[i]
	}
	return ""
}

// voirCasques : d'abord ceux de l'écosystème, dans l'ordre où on les a ajoutés, puis les autres par ordre alphabétique.
func (n *noyau) voirCasques() []vueCasque {
	n.mu.Lock()
	defer n.mu.Unlock()
	pc, tel := n.casques[surPC], n.casques[surTel]
	voir := func(e ajoute, ajoute bool) vueCasque {
		a := e.Adresse
		v := vueCasque{Adresse: a, Nom: cmp.Or(tel.Noms[a], pc.Noms[a], e.Nom, "Casque Bluetooth"), Ajoute: ajoute, Fixe: e.Fixe}
		if _, connu := tel.Noms[a]; !connu {
			v.Manque = "tel"
		} else if _, connu := pc.Noms[a]; !connu {
			v.Manque = "pc"
		}
		ici, la := slices.Contains(pc.Ici, a), slices.Contains(tel.Ici, a)
		vers, route := n.casqueRoute[a]
		switch {
		case route: // montré tout de suite là où il va
			v.Ou, v.Passe = cotes[vers], true
		case ici && la: // gardé quelque part, il y est
			v.Ou = cmp.Or(e.Fixe, n.casqueSon, "deux")
		case ici:
			v.Ou, v.Muet = "pc", slices.Contains(n.casquesMuets, a)
		case la:
			v.Ou = "tel"
		}
		return v
	}
	l, autres := []vueCasque{}, []vueCasque{}
	for _, e := range n.cfg.Casques {
		l = append(l, voir(e, true))
	}
	tous := maps.Clone(pc.Noms)
	if tous == nil {
		tous = map[string]string{}
	}
	maps.Copy(tous, tel.Noms)
	for a := range tous {
		if n.chercherCasque(a) == nil {
			autres = append(autres, voir(ajoute{Adresse: a}, false))
		}
	}
	slices.SortFunc(autres, func(x, y vueCasque) int {
		return cmp.Compare(strings.ToLower(x.Nom)+x.Adresse, strings.ToLower(y.Nom)+y.Adresse)
	})
	return append(l, autres...)
}

// direCasques montre partout où sont les casques, si ça a changé.
func (n *noyau) direCasques() {
	n.casqueDire.Lock()
	defer n.casqueDire.Unlock()
	n.mu.Lock()
	avant := n.casquesVus
	n.mu.Unlock()
	l := n.voirCasques()
	for i, v := range l {
		k := slices.IndexFunc(avant, func(w vueCasque) bool { return w.Adresse == v.Adresse })
		if v.Ou != "" || k < 0 || avant[k].Ou == "" {
			delete(n.casquePerdu, v.Adresse)
			continue
		}
		// il n'est plus nulle part : l'autre appareil le prend peut-être, sa bulle attend un peu
		if n.casquePerdu[v.Adresse].IsZero() {
			n.casquePerdu[v.Adresse] = time.Now()
			time.AfterFunc(1600*time.Millisecond, n.direCasques)
		}
		if time.Since(n.casquePerdu[v.Adresse]) < 1500*time.Millisecond {
			l[i].Ou = avant[k].Ou
		}
	}
	n.partagerSon(l)
	if slices.Equal(l, avant) {
		return
	}
	n.mu.Lock()
	n.casquesVus = l
	n.mu.Unlock()
	for _, v := range l {
		if v.Ajoute && !slices.Contains(avant, v) {
			log.Printf("écouteurs : %+v", v)
		}
	}
	n.diffuser("casques", l)
	n.montrerCasques(l, "")
}

// partagerSon : quand plusieurs casques de l'écosystème sont sur le PC, il joue dans tous à la fois (mainslibres/src/partage.rs). Sous casqueDire.
func (n *noyau) partagerSon(l []vueCasque) {
	n.mu.Lock()
	ici := n.casques[surPC].Ici
	n.mu.Unlock()
	var a []string
	for _, v := range l {
		if v.Ajoute && slices.Contains(ici, v.Adresse) {
			a = append(a, v.Adresse)
		}
	}
	o := "-"
	if len(a) > 1 {
		o = strings.Join(a, ",")
	}
	if o == cmp.Or(n.casquePartage, "-") {
		return
	}
	select {
	case n.casqueOrdres <- "partager " + o:
		n.casquePartage = o
		log.Print("écouteurs : le PC joue ensemble dans ", o)
	case <-time.After(time.Second):
		n.casquePartage = "" // le programme n'est plus là
	}
}

// montrerCasques les montre sur le téléphone. refus : pourquoi sa dernière demande n'a pas marché.
func (n *noyau) montrerCasques(l []vueCasque, refus string) {
	q, _ := json.Marshal(map[string]any{"faire": "voir", "casques": l, "refus": refus})
	ctx, stop := context.WithTimeout(context.Background(), 5*time.Second)
	defer stop()
	n.appeler(ctx, "casque", q)
}

// suivreCasque reçoit l'état d'un appareil. Une musique qui démarre fait venir le casque ; une musique qui continue, non.
func (n *noyau) suivreCasque(qui int, c casque) {
	n.mu.Lock()
	avant, autre := n.casques[qui], n.casques[1-qui]
	demarre, son := c.Joue && !avant.Joue, n.casqueSon
	if demarre {
		n.casqueSon = cotes[qui]
	} else if !c.Joue && autre.Joue {
		n.casqueSon = cotes[1-qui]
	}
	if demarre && time.Now().Before(n.casqueRepos) {
		log.Printf("écouteurs : la lecture qui démarre sur le %s ne compte pas, un changement vient de finir", noms[qui])
		demarre = false
	}
	n.casques[qui] = c
	if n.cfg.Casques == nil { // le premier casque s'ajoute tout seul, les suivants avec le bouton
		for _, a := range slices.Concat(c.Ici, autre.Ici) {
			if _, connu := c.Noms[a]; !connu {
				continue
			}
			if _, connu := autre.Noms[a]; connu {
				n.cfg.Casques = []ajoute{{Adresse: a, Nom: cmp.Or(n.casques[surTel].Noms[a], c.Noms[a])}}
				n.sauver()
				break
			}
		}
	}
	deux, egares := "", []string{}
	for _, a := range c.Ici {
		aussi := slices.Contains(autre.Ici, a)
		if aussi && deux == "" && n.suitLeSon(a) {
			deux = a
		}
		if e := n.chercherCasque(a); e != nil && e.Fixe != "" && !slices.Contains(avant.Ici, a) {
			egares = append(egares, a)
		}
		if aussi { // un passage le montre un instant aux deux : ça ne compte que si ça dure
			time.AfterFunc(tenue, func() {
				n.mu.Lock()
				defer n.mu.Unlock()
				if _, route := n.casqueRoute[a]; !route && slices.Contains(n.casques[surPC].Ici, a) && slices.Contains(n.casques[surTel].Ici, a) {
					n.casqueDouble[a] = true
				}
			})
		}
	}
	for _, a := range slices.Backward(c.Ici) {
		if !slices.Contains(avant.Ici, a) && n.suitLeSon(a) {
			n.casqueDernier = a
		}
	}
	adresse := n.aCeder(qui)
	if c.Joue && len(c.Ici) > 0 && n.suitLeSon(c.Ici[0]) {
		n.casqueDernier = c.Ici[0]
	}
	n.mu.Unlock()
	if !slices.Equal(avant.Ici, c.Ici) || !maps.Equal(avant.Noms, c.Noms) {
		log.Printf("écouteurs, %s : connectés %q, connus %v", noms[qui], c.Ici, c.Noms)
	}
	go n.direCasques()
	for _, a := range egares {
		go n.garderCasque(a, false)
	}
	if demarre {
		log.Print("écouteurs : une lecture démarre sur le ", noms[qui])
	}
	if demarre && adresse != "" {
		go n.passerCasque(qui, adresse, false)
	} else if demarre && deux != "" && (autre.Joue || qui == surPC && son == "tel") {
		go n.donnerSon(qui, deux)
	}
}

// donnerSon : le casque est connecté aux deux et joue le premier qui a commencé. On met l'autre en pause pour entendre celui-ci.
func (n *noyau) donnerSon(vers int, adresse string) {
	if vers == surPC { // un ACCENTUM reste accroché au téléphone même quand plus rien n'y joue : il faut que le téléphone lâche la musique
		n.passerCasque(surPC, adresse, false)
		return
	}
	if !n.casquePasse.TryLock() {
		return
	}
	defer n.casquePasse.Unlock()
	n.ordreCasque(1-vers, "pause", adresse)
	n.mu.Lock()
	n.casqueSon, n.casqueRepos = cotes[vers], time.Now().Add(3*time.Second)
	n.mu.Unlock()
	log.Print("écouteurs : connectés aux deux, le son passe sur le ", noms[vers])
	go n.direCasques()
}

// tourCasque : un seul casque change d'appareil à la fois. Ce que l'utilisateur a voulu attend son tour, le reste laisse tomber.
func (n *noyau) tourCasque(voulu bool) bool {
	if voulu {
		n.casquePasse.Lock()
		return true
	}
	return n.casquePasse.TryLock()
}

// enRoute montre tout de suite ce casque sur l'appareil où il va. La fonction renvoyée le remet là où il est vraiment.
func (n *noyau) enRoute(adresse string, vers int) func() {
	n.mu.Lock()
	n.casqueRoute[adresse] = vers
	n.mu.Unlock()
	go n.direCasques()
	return func() {
		n.mu.Lock()
		delete(n.casqueRoute, adresse)
		n.mu.Unlock()
		go n.direCasques()
	}
}

// garderCasque ramène un casque dans la bulle où on l'a glissé. voulu : on vient de l'y glisser. Sinon il s'est connecté à l'autre appareil,
// dont la musique n'a pas à s'arrêter.
func (n *noyau) garderCasque(adresse string, voulu bool) error {
	if !n.tourCasque(voulu) {
		time.AfterFunc(5*time.Second, func() { n.garderCasque(adresse, false) })
		return nil
	}
	defer n.casquePasse.Unlock()
	n.mu.Lock()
	e := n.chercherCasque(adresse)
	if e == nil || e.Fixe == "" || !voulu && time.Now().Before(n.casqueRepos) {
		n.mu.Unlock()
		return nil
	}
	vers := slices.Index(cotes[:], e.Fixe)
	ici, la := slices.Contains(n.casques[vers].Ici, adresse), slices.Contains(n.casques[1-vers].Ici, adresse)
	_, connu := n.casques[vers].Noms[adresse]
	double := n.casqueDouble[adresse]
	n.mu.Unlock()
	if !la || !connu {
		return nil
	}
	liberer := "ecarter"
	if voulu {
		liberer = "lacher"
	}
	if vers == surPC && (ici || double) { // il tient deux connexions : le téléphone garde celle des appels
		liberer += "-musique"
	}
	log.Printf("écouteurs : %s reste sur le %s, l'autre le laisse", adresse, noms[vers])
	if !ici {
		return n.passer(vers, adresse, liberer)
	}
	_, err := n.ordreCasque(1-vers, liberer, adresse)
	if err != nil {
		log.Printf("écouteurs : le %s ne le laisse pas : %v", noms[1-vers], err)
	}
	n.mu.Lock()
	n.casqueRepos = time.Now().Add(5 * time.Second) // s'il y retourne aussitôt, on n'insiste pas
	n.mu.Unlock()
	return err
}

// passerCasque fait venir un casque sur un appareil. La musique y attend en pause : elle ne sort jamais par ses haut-parleurs.
func (n *noyau) passerCasque(vers int, adresse string, voulu bool) error {
	if !n.tourCasque(voulu) {
		return nil
	}
	defer n.casquePasse.Unlock()
	n.mu.Lock()
	liberer := "lacher"
	if n.casqueDouble[adresse] || slices.Contains(n.casques[vers].Ici, adresse) { // il tient deux connexions : inutile de tout couper
		liberer = [2]string{"pause", "lacher-musique"}[1-vers]
	}
	n.mu.Unlock()
	return n.passer(vers, adresse, liberer)
}

// passer : liberer est l'ordre donné à l'autre appareil. À appeler avec casquePasse.
func (n *noyau) passer(vers int, adresse, liberer string) error {
	de, repos := 1-vers, 3*time.Second // le temps que les pauses et les reprises se calment
	arrive := n.enRoute(adresse, vers)
	n.mu.Lock()
	tenait := slices.Contains(n.casques[de].Ici, adresse)
	e := n.chercherCasque(adresse)
	attendre := len(n.casques[vers].Ici) == 0 || e == nil || e.Fixe == "" // glissé dans une bulle où un autre casque joue : la musique continue dans l'autre
	n.mu.Unlock()
	defer func() {
		n.mu.Lock()
		n.casqueRepos = time.Now().Add(repos)
		n.mu.Unlock()
		arrive()
	}()
	if attendre {
		n.ordreCasque(vers, "pause", adresse)
	}
	if _, err := n.ordreCasque(de, liberer, adresse); err != nil {
		log.Printf("écouteurs : le %s ne les laisse pas : %v", noms[de], err)
		n.ordreCasque(vers, "reprendre", adresse)
		return err
	}
	la, err := n.ordreCasque(vers, "prendre", adresse)
	if la {
		log.Print("écouteurs : sur le ", noms[vers])
		if vers == surPC {
			n.mu.Lock()
			a, notifier := avis{Nom: cmp.Or(n.casques[surTel].Noms[adresse], n.casques[surPC].Noms[adresse]), Texte: "Le son sort de ce PC", image: imageCasque, casque: true}, n.notifier
			n.mu.Unlock()
			notifier(a)
		}
		return nil
	}
	// Ils ne sont pas venus : l'autre appareil les reprend, et on n'insiste pas. Appuyer de nouveau sur lecture joue alors sans eux.
	log.Print("écouteurs : ils ne sont pas venus, ", err)
	if tenait {
		n.ordreCasque(de, "prendre", adresse)
	}
	repos = time.Minute
	return errors.New("Tes écouteurs n'ont pas répondu. Sont-ils appairés avec les deux appareils ?")
}

// ordreCasque donne un ordre à un appareil et attend qu'il soit fait. Une erreur veut dire qu'il refuse, false qu'il n'a pas réussi.
func (n *noyau) ordreCasque(qui int, faire, adresse string) (bool, error) {
	if qui == surTel {
		ctx, stop := context.WithTimeout(context.Background(), 20*time.Second)
		defer stop()
		n.mu.Lock()
		nom := n.casques[surTel].Noms[adresse]
		n.mu.Unlock()
		q, _ := json.Marshal(map[string]string{"faire": faire, "adresse": adresse, "nom": nom})
		r, err := n.appeler(ctx, "casque", q)
		return string(r) == "true", err
	}
	n.mu.Lock()
	occupe := n.cote == "pc"
	n.mu.Unlock()
	if (faire == "lacher" || faire == "ecarter") && occupe {
		return false, errOccupe
	}
	select {
	case <-n.casqueFait: // la réponse trop tardive d'un ordre précédent
	default:
	}
	select {
	case n.casqueOrdres <- faire + " " + adresse:
	case <-time.After(time.Second):
		return false, nil // le programme n'est pas là
	}
	delai := 10 * time.Second
	if faire == "prendre" {
		delai = 30 * time.Second
	}
	select {
	case fait := <-n.casqueFait:
		return fait, nil
	case <-time.After(delai):
		log.Printf("écouteurs, PC : pas de réponse à « %s »", faire)
		return false, nil
	}
}

// lireCasque comprend une ligne d'echo-mains-libres.exe qui parle des écouteurs.
func (n *noyau) lireCasque(l string) {
	m := strings.Fields(l)
	switch {
	case m[0] == "casque-muets" && len(m) == 2:
		n.mu.Lock()
		n.casquesMuets = strings.Split(m[1], ",")
		n.mu.Unlock()
		log.Print("écouteurs, PC : ", l)
		go n.direCasques()
	case m[0] == "casque-fait" && len(m) == 2:
		select {
		case n.casqueFait <- m[1] == "1":
		default:
		}
	case m[0] == "casque" && len(m) >= 3:
		c := casque{Joue: m[2] == "1", Noms: map[string]string{}}
		if m[1] != "-" {
			c.Ici = strings.Split(m[1], ",")
		}
		if len(m) > 3 {
			n.mu.Lock()
			for _, a := range strings.Split(m[3], ",") {
				c.Noms[a] = n.casqueNoms[a]
			}
			n.mu.Unlock()
		}
		n.suivreCasque(surPC, c)
	case m[0] == "casque-nom" && len(m) >= 3:
		n.mu.Lock()
		n.casqueNoms[m[1]] = strings.Join(m[2:], " ")
		n.mu.Unlock()
	default: // casque-note, casque-erreur
		log.Print("écouteurs, PC : ", l)
	}
}

type demandeCasque struct{ Adresse, Faire string }

// demanderCasque exécute ce que l'utilisateur a fait dans une fenêtre ou sur le téléphone.
//   - pc, tel : il veut ce casque sur cet appareil maintenant
//   - fixer-pc, fixer-tel : il l'a glissé dans cette bulle ; liberer : il l'en a sorti
//   - ajouter, retirer : il le met dans l'écosystème, ou l'en enlève
func (n *noyau) demanderCasque(adresse, faire string) error {
	l := n.voirCasques()
	i := slices.IndexFunc(l, func(v vueCasque) bool { return v.Adresse == adresse })
	if i < 0 {
		return errors.New("Ce casque n'est appairé avec aucun des deux appareils.")
	}
	vue := l[i]
	fixer := strings.HasPrefix(faire, "fixer-")
	vers := slices.Index(cotes[:], strings.TrimPrefix(faire, "fixer-"))
	if vers < 0 && !slices.Contains([]string{"liberer", "ajouter", "retirer"}, faire) {
		return fmt.Errorf("demande inconnue : %q", faire)
	}
	if vers >= 0 && vue.Manque == cotes[vers] {
		return fmt.Errorf("%s n'est pas encore appairé avec %s.", vue.Nom, [2]string{"ce PC", "le téléphone"}[vers])
	}
	n.mu.Lock()
	_, route := n.casqueRoute[adresse]
	deja, ailleurs := slices.Contains(n.casques[max(vers, 0)].Ici, adresse), slices.Contains(n.casques[1-max(vers, 0)].Ici, adresse)
	n.mu.Unlock()
	if vers >= 0 && ailleurs && !deja { // sa bulle y va sans attendre son tour
		defer n.enRoute(adresse, vers)()
	}
	if vers < 0 || fixer {
		n.mu.Lock()
		e := n.chercherCasque(adresse)
		if e == nil && faire != "retirer" {
			n.cfg.Casques = append(n.cfg.Casques, ajoute{Adresse: adresse, Nom: vue.Nom})
			e = n.chercherCasque(adresse)
		}
		switch {
		case faire == "retirer":
			n.cfg.Casques = slices.DeleteFunc(n.cfg.Casques, func(e ajoute) bool { return e.Adresse == adresse })
		case fixer:
			e.Fixe = cotes[vers]
		case faire == "liberer":
			e.Fixe = ""
		}
		err := n.sauver()
		n.mu.Unlock()
		if err != nil {
			return err
		}
		go n.direCasques()
		if faire == "liberer" && vue.Ou != "" { // le son sort déjà de l'autre appareil : il y va
			n.mu.Lock()
			n.casqueDernier = adresse
			vers := slices.IndexFunc(n.casques[:], func(c casque) bool { return c.Joue })
			suit := vers >= 0 && !n.casques[1-vers].Joue && n.aCeder(vers) == adresse
			n.mu.Unlock()
			if suit {
				return n.passerCasque(vers, adresse, true)
			}
		}
		return n.garderCasque(adresse, true)
	}
	if deja && ailleurs && !route {
		n.donnerSon(vers, adresse)
		n.ordreCasque(vers, "reprendre", adresse)
	}
	if deja && !route {
		return nil
	}
	return n.passerCasque(vers, adresse, true)
}
