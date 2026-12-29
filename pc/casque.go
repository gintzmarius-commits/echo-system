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
	"strings"
	"time"
)

// Les écouteurs suivent la musique : quand elle démarre sur un appareil, ils quittent l'autre pour lui.
// Des Galaxy Buds ne tiennent qu'une connexion à la fois, alors l'un doit lâcher avant que l'autre prenne. D'autres casques en tiennent deux :
// là, le PC n'a qu'à se mettre en pause, et le téléphone ne lâche que la musique. Le noyau voit les deux, c'est lui qui décide.

const (
	surPC = iota
	surTel
)

var (
	cotes = [2]string{"pc", "tel"}
	tenue = 8 * time.Second
)

//go:embed casque.png
var imageCasque []byte

// casque : ce que dit un appareil. echo-mains-libres.exe pour le PC (mainslibres/src/casque.rs), Casque.kt pour le téléphone.
type casque struct {
	Ici  string            `json:"ici"`  // l'adresse des écouteurs connectés à cet appareil
	Joue bool              `json:"joue"` // de la musique ou une vidéo y joue
	Noms map[string]string `json:"noms"` // tous ceux qu'il connaît
}

// vueCasque : ce que montrent les fenêtres et le téléphone. Vide si aucun casque n'est connecté.
type vueCasque struct {
	Adresse string `json:"adresse"`
	Nom     string `json:"nom"`
	Ou      string `json:"ou"`     // pc, tel, deux s'ils sont connectés aux deux et que rien n'a encore joué, ou entre pendant qu'ils changent d'appareil
	Manque  string `json:"manque"` // pc ou tel : l'appareil avec lequel il faut encore les appairer
}

var errOccupe = errors.New("Tes écouteurs servent à un appel en cours.")

// aCeder renvoie les écouteurs que cet appareil peut prendre à l'autre. À appeler avec mu.
func (n *noyau) aCeder(vers int) string {
	la, ici := n.casques[1-vers].Ici, n.casques[vers]
	if _, connu := ici.Noms[la]; !connu || ici.Ici != "" {
		return ""
	}
	return la
}

func (n *noyau) voirCasque() vueCasque {
	n.mu.Lock()
	defer n.mu.Unlock()
	pc, tel := n.casques[surPC], n.casques[surTel]
	vue := func(a, ou string) vueCasque {
		v := vueCasque{Adresse: a, Nom: cmp.Or(tel.Noms[a], pc.Noms[a], "Écouteurs"), Ou: ou}
		if _, connu := tel.Noms[a]; !connu {
			v.Manque = "tel"
		} else if _, connu := pc.Noms[a]; !connu {
			v.Manque = "pc"
		}
		return v
	}
	switch {
	case n.casqueEntre != "":
		return vue(n.casqueEntre, "entre")
	case pc.Ici != "" && pc.Ici == tel.Ici:
		return vue(pc.Ici, cmp.Or(n.casqueSon, "deux"))
	case pc.Ici != "":
		return vue(pc.Ici, "pc")
	case tel.Ici != "":
		return vue(tel.Ici, "tel")
	}
	return vueCasque{}
}

// direCasque montre partout où sont les écouteurs, si ça a changé.
func (n *noyau) direCasque() {
	n.casqueDire.Lock()
	defer n.casqueDire.Unlock()
	vue := n.voirCasque()
	if vue.Ou == "" { // l'autre appareil les prend peut-être
		time.Sleep(1500 * time.Millisecond)
		vue = n.voirCasque()
	}
	n.mu.Lock()
	pareil := vue == n.casqueVue
	n.casqueVue = vue
	n.mu.Unlock()
	if pareil {
		return
	}
	log.Printf("écouteurs : %+v", vue)
	n.diffuser("casque", vue)
	q, _ := json.Marshal(map[string]string{"faire": "voir", "nom": vue.Nom, "ou": vue.Ou, "manque": vue.Manque})
	ctx, stop := context.WithTimeout(context.Background(), 5*time.Second)
	defer stop()
	n.appeler(ctx, "casque", q)
}

// suivreCasque reçoit l'état d'un appareil. Une musique qui démarre fait venir les écouteurs ; une musique qui continue, non.
func (n *noyau) suivreCasque(qui int, c casque) {
	n.mu.Lock()
	avant, autre := n.casques[qui], n.casques[1-qui]
	demarre, son := c.Joue && !avant.Joue, n.casqueSon
	if demarre {
		n.casqueSon = cotes[qui]
	} else if !c.Joue && autre.Joue {
		n.casqueSon = cotes[1-qui]
	}
	demarre = demarre && time.Now().After(n.casqueRepos)
	n.casques[qui] = c
	adresse, deux := n.aCeder(qui), c.Ici != "" && c.Ici == autre.Ici
	n.mu.Unlock()
	if deux { // un passage les montre un instant aux deux : ça ne compte que si ça dure
		time.AfterFunc(tenue, func() {
			n.mu.Lock()
			defer n.mu.Unlock()
			if n.casqueEntre == "" && n.casques[surPC].Ici == c.Ici && n.casques[surTel].Ici == c.Ici {
				n.casqueDouble[c.Ici] = true
			}
		})
	}
	if avant.Ici != c.Ici || !maps.Equal(avant.Noms, c.Noms) {
		log.Printf("écouteurs, %s : connectés %q, connus %v", [2]string{"PC", "téléphone"}[qui], c.Ici, c.Noms)
	}
	go n.direCasque()
	if demarre {
		log.Print("écouteurs : une lecture démarre sur le ", [2]string{"PC", "téléphone"}[qui])
	}
	if demarre && adresse != "" {
		go n.passerCasque(qui, adresse)
	} else if demarre && deux && (autre.Joue || qui == surPC && son == "tel") {
		go n.donnerSon(qui)
	}
}

// donnerSon : le casque est connecté aux deux et joue le premier qui a commencé. On met l'autre en pause pour entendre celui-ci.
func (n *noyau) donnerSon(vers int) {
	n.mu.Lock()
	adresse := n.casques[vers].Ici
	n.mu.Unlock()
	if vers == surPC { // un ACCENTUM reste accroché au téléphone même quand plus rien n'y joue : il faut que le téléphone lâche la musique
		n.passerCasque(surPC, adresse)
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
	log.Print("écouteurs : connectés aux deux, le son passe sur le ", [2]string{"PC", "téléphone"}[vers])
	n.direCasque()
}

// passerCasque fait venir les écouteurs sur un appareil. La musique y attend en pause : elle ne sort jamais par ses haut-parleurs.
func (n *noyau) passerCasque(vers int, adresse string) error {
	if adresse == "" || !n.casquePasse.TryLock() {
		return nil
	}
	defer n.casquePasse.Unlock()
	de, repos := 1-vers, 3*time.Second // le temps que les pauses et les reprises se calment
	n.mu.Lock()
	n.casqueEntre = adresse
	liberer := "lacher"
	if n.casqueDouble[adresse] || n.casques[vers].Ici == adresse { // il tient deux connexions : inutile de tout couper
		liberer = [2]string{"pause", "lacher-musique"}[de]
	}
	n.mu.Unlock()
	go n.direCasque()
	defer func() {
		n.mu.Lock()
		n.casqueEntre, n.casqueRepos = "", time.Now().Add(repos)
		n.mu.Unlock()
		go n.direCasque()
	}()
	n.ordreCasque(vers, "pause", adresse)
	if _, err := n.ordreCasque(de, liberer, adresse); err != nil {
		n.ordreCasque(vers, "reprendre", adresse)
		return err
	}
	la, err := n.ordreCasque(vers, "prendre", adresse)
	if la {
		log.Print("écouteurs : ", [2]string{"sur le PC", "sur le téléphone"}[vers])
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
	n.ordreCasque(de, "prendre", adresse)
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
	if faire == "lacher" && occupe {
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
	select {
	case fait := <-n.casqueFait:
		return fait, nil
	case <-time.After(30 * time.Second):
		return false, nil
	}
}

// lireCasque comprend une ligne d'echo-mains-libres.exe qui parle des écouteurs.
func (n *noyau) lireCasque(l string) {
	m := strings.Fields(l)
	switch {
	case m[0] == "casque-fait" && len(m) == 2:
		select {
		case n.casqueFait <- m[1] == "1":
		default:
		}
	case m[0] == "casque" && len(m) >= 3:
		c := casque{Joue: m[2] == "1", Noms: map[string]string{}}
		if m[1] != "-" {
			c.Ici = m[1]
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

// demanderCasque : l'utilisateur les veut sur cet appareil, qu'il y ait de la musique ou non.
func (n *noyau) demanderCasque(ou string) error {
	vers, connu := map[string]int{"pc": surPC, "tel": surTel}[ou]
	if !connu {
		return fmt.Errorf("appareil inconnu : %q", ou)
	}
	vue := n.voirCasque()
	if vue.Manque == ou {
		return fmt.Errorf("Ces écouteurs ne sont pas encore appairés avec %s.", [2]string{"ce PC", "le téléphone"}[vers])
	}
	n.mu.Lock()
	deja, ailleurs := n.casques[vers].Ici != "", n.casques[1-vers].Ici != ""
	n.mu.Unlock()
	if deja && ailleurs {
		n.donnerSon(vers)
		n.ordreCasque(vers, "reprendre", vue.Adresse)
	}
	if deja {
		return nil
	}
	return n.passerCasque(vers, vue.Adresse)
}
