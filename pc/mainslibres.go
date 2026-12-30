package main

import (
	"bufio"
	"cmp"
	"fmt"
	"log"
	"os"
	"os/exec"
	"strings"
	"time"
)

// mains : ce que dit echo-mains-libres.exe, le programme qui fait du PC le kit mains libres du téléphone (mainslibres/src/main.rs).
type mains struct {
	Etat  string `json:"etat"`  // pret quand Windows nous a donné le rôle ; vide si le programme n'est pas là
	Relie bool   `json:"relie"` // le téléphone est joignable en mains libres
	Son   string `json:"son"`   // où sort l'appel en cours : pc, tel ou -
}

// conduireMainsLibres lance le programme et le relance s'il s'arrête.
func (n *noyau) conduireMainsLibres(ou func() (chemin, manque string)) {
	for {
		chemin, manque := ou()
		n.dire(mains{Etat: manque})
		if _, err := os.Lstat(chemin); err == nil {
			if err := n.mainsLibresUneFois(chemin, manque); err != nil {
				log.Print("mains libres : ", err)
			}
			n.dire(mains{Etat: manque})
			n.suivreCasque(surPC, casque{})
			n.perdreNotifs()
		}
		time.Sleep(30 * time.Second)
	}
}

func (n *noyau) mainsLibresUneFois(chemin, manque string) error {
	c := exec.Command(chemin)
	entree, err := c.StdinPipe()
	if err != nil {
		return err
	}
	sortie, err := c.StdoutPipe()
	if err != nil {
		return err
	}
	if err := c.Start(); err != nil {
		return err
	}
	fini := make(chan struct{})
	go func() {
		defer entree.Close()
		for {
			fmt.Fprintln(entree, n.ordreMainsLibres())
		attente:
			select {
			case o := <-n.casqueOrdres:
				fmt.Fprintln(entree, "casque", o)
				goto attente
			case o := <-n.notifsOrdres:
				fmt.Fprintln(entree, "notifs", o)
				goto attente
			case <-n.ordres:
			case <-fini:
				return
			}
		}
	}()
	l := bufio.NewScanner(sortie)
	l.Buffer(nil, 4<<20) // une notification porte l'image de son appli
	for l.Scan() {
		if strings.HasPrefix(l.Text(), "casque") {
			n.lireCasque(l.Text())
			continue
		}
		if strings.HasPrefix(l.Text(), "notif") {
			n.lireNotifs(l.Text())
			continue
		}
		if manque != "" {
			continue // sans son paquet, il ne sait rien des appels
		}
		p := append(strings.SplitN(l.Text(), " ", 4), "", "", "", "")
		log.Print("mains libres : ", l.Text())
		n.dire(mains{Etat: p[0], Relie: p[1] == "1", Son: p[2]})
	}
	close(fini)
	return c.Wait()
}

func (n *noyau) dire(m mains) {
	n.mu.Lock()
	change := n.mains != m
	n.mains = m
	n.mu.Unlock()
	if change {
		n.diffuser("mains", m)
	}
}

// ordreMainsLibres : de quel téléphone prendre les appels, et de quel côté doit sortir celui en cours.
func (n *noyau) ordreMainsLibres() string {
	n.mu.Lock()
	defer n.mu.Unlock()
	a := ""
	if n.cfg.Tel != nil {
		a = n.cfg.Tel.BT
	}
	return cmp.Or(a, "-") + " " + cmp.Or(n.cote, "-")
}

// ordonner prévient le programme que quelque chose a changé.
func (n *noyau) ordonner() {
	select {
	case n.ordres <- struct{}{}:
	default: // il a déjà un ordre à relire
	}
}
