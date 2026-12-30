package main

import (
	"encoding/hex"
	"errors"
	"log"
	"strconv"
	"strings"

	"echo-maps/commun"
)

// Les notifications des autres applis de Windows, montrées en goutte de verre. echo-mains-libres.exe les lit (mainslibres/src/notifs.rs),
// ici on décide. Windows continue de les ranger dans son centre de notifications, avec leurs boutons : on lui demande seulement,
// appli par appli, de ne plus montrer sa bannière, comme le ferait sa page de réglages. Ce qu'on change est noté, pour tout remettre.

// bannieres : les réglages de Windows. 1 montre la bannière, 0 la coupe, sansReglage : Windows décide, et il la montre.
type bannieres interface {
	applis() []string
	lire(appli string) int
	ecrire(appli string, v int) error
}

const (
	sansReglage = -1
	laissee     = 2 // dans config.Bannieres : l'utilisateur a remis cette bannière lui-même, on n'y touche plus
)

// sonnent : ces applis annoncent des appels et des réveils. Leur bannière reste jusqu'à la réponse, avec ses boutons : Windows la garde.
var sonnent = []string{"windowsalarms", "teams", "yourphone", "whatsapp", "skype", "zoom"}

func contient(appli string, l ...string) bool {
	a := strings.ToLower(appli)
	for _, s := range l {
		if strings.Contains(a, s) {
			return true
		}
	}
	return false
}

// brancherNotifs : Windows sait montrer la goutte, on peut lui prendre ses bannières.
func (n *noyau) brancherNotifs(b bannieres) {
	n.mu.Lock()
	n.bannieres = b
	n.mu.Unlock()
	n.reglerNotifs()
}

// reglerNotifs demande au programme ce qu'il faut, selon le choix et l'accord de l'utilisateur.
func (n *noyau) reglerNotifs() {
	n.mu.Lock()
	b, oui := n.bannieres, n.cfg.Verre && n.accord == 1
	n.mu.Unlock()
	if b == nil {
		return
	}
	if oui {
		for _, a := range b.applis() {
			n.couperBanniere(b, a)
		}
	} else { // sans nous pour les montrer, les bannières de Windows reviennent
		n.rendreBannieres(b)
	}
	n.ordonnerNotifs(map[bool]string{true: "suivre", false: "arreter"}[oui])
	n.diffuser("etat", n.etat())
}

// perdreNotifs : le programme ou le noyau s'arrête.
func (n *noyau) perdreNotifs() {
	n.mu.Lock()
	n.accord = -1
	n.mu.Unlock()
	n.reglerNotifs()
}

func (n *noyau) ordonnerNotifs(o string) {
	select {
	case n.notifsOrdres <- o:
	default: // le programme n'est pas là ; il redemandera en arrivant
	}
}

// mettreEnVerre : toutes les notifications en goutte de verre, ou les bannières de Windows comme avant.
func (n *noyau) mettreEnVerre(oui bool) error {
	n.mu.Lock()
	b, accord := n.bannieres, n.accord
	if b == nil || accord < 0 {
		n.mu.Unlock()
		return errors.New("Ce Windows ne laisse pas lire ses notifications.")
	}
	n.cfg.Verre = oui
	err := n.sauver()
	n.mu.Unlock()
	n.reglerNotifs()
	if oui && accord == 2 { // déjà refusé : Windows ne repose pas la question, il faut passer par ses réglages
		return errors.Join(err, commun.OuvrirLien("ms-settings:privacy-notifications"))
	} else if oui && accord != 1 {
		n.ordonnerNotifs("demander") // il pose la question lui-même
	}
	return err
}

// couperBanniere dit si la bannière de cette appli était déjà coupée par nous : c'est alors à la goutte de montrer sa notification.
func (n *noyau) couperBanniere(b bannieres, appli string) bool {
	if appli == "" || contient(appli, "echo-system", "echosystem") || contient(appli, sonnent...) {
		return false
	}
	n.mu.Lock()
	defer n.mu.Unlock()
	avant, connue := n.cfg.Bannieres[appli]
	v := b.lire(appli)
	switch {
	case connue && avant == laissee, !connue && v == 0: // l'utilisateur a choisi
		return false
	case connue && v == 0:
		return true
	case connue:
		avant = laissee
	default:
		if err := b.ecrire(appli, 0); err != nil {
			log.Printf("bannière de %s : %v", appli, err)
			return false
		}
		avant = v
	}
	if n.cfg.Bannieres == nil {
		n.cfg.Bannieres = map[string]int{}
	}
	n.cfg.Bannieres[appli] = avant
	if err := n.sauver(); err != nil {
		log.Print("bannières : ", err)
	}
	return false
}

// rendreBannieres remet les réglages de Windows comme on les a trouvés.
func (n *noyau) rendreBannieres(b bannieres) {
	n.mu.Lock()
	defer n.mu.Unlock()
	if len(n.cfg.Bannieres) == 0 {
		return
	}
	for a, avant := range n.cfg.Bannieres {
		if avant == laissee {
			continue
		}
		if b.lire(a) == 0 {
			if err := b.ecrire(a, avant); err != nil {
				log.Printf("bannière de %s : %v", a, err)
				continue
			}
		}
		delete(n.cfg.Bannieres, a)
	}
	if err := n.sauver(); err != nil {
		log.Print("bannières : ", err)
	}
}

// lireNotifs suit ce que dit le programme : l'accord de l'utilisateur, puis chaque notification.
func (n *noyau) lireNotifs(l string) {
	if c := strings.Split(l, "\t"); c[0] == "notif" && len(c) == 6 {
		n.mu.Lock()
		b, oui, montrer := n.bannieres, n.cfg.Verre, n.notifier
		n.mu.Unlock()
		if !oui || b == nil || !n.couperBanniere(b, c[1]) {
			return
		}
		a := avis{Nom: c[3], Texte: c[4], appli: c[1]}
		if a.Nom == "" {
			a.Nom = c[2]
		} else if c[2] != "" && c[2] != a.Nom {
			a.Texte = strings.TrimSpace(c[2] + " : " + a.Texte)
		}
		a.image, _ = hex.DecodeString(c[5])
		montrer(a)
		return
	}
	mot, reste, _ := strings.Cut(l, " ")
	if v, err := strconv.Atoi(reste); mot == "notifs" && err == nil {
		n.mu.Lock()
		n.accord = v
		n.mu.Unlock()
		n.reglerNotifs()
		return
	}
	log.Print(l)
}
