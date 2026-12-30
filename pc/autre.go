//go:build !windows

package main

import (
	"fmt"
	"net"
	"os"
)

// Hors Windows, seul le noyau tourne : il sert aux tests automatiques.
func zoneNotification(n *noyau) {
	n.notifier = func(m avis) { fmt.Println("notification", m.Nom, m.Fil, len(m.image), m.appel) }
	n.brancherNotifs(reglagesWindows{})
	select {}
}

type reglagesWindows struct{}

func (reglagesWindows) applis() []string         { return nil }
func (reglagesWindows) lire(string) int          { return sansReglage }
func (reglagesWindows) ecrire(string, int) error { return nil }

func cheminMainsLibres() (string, string) { return os.Getenv("ECHO_MAINS"), "" }

// Le Bluetooth des essais : un port réseau, où tout ce qui suit la connexion est le vrai code.
func servirBluetooth(vers attente, radio func(string)) {
	a := os.Getenv("ECHO_BT")
	if a == "" {
		return
	}
	l, err := net.Listen("tcp4", a)
	if err != nil {
		panic(err)
	}
	radio("001122334455")
	for {
		if c, err := l.Accept(); err == nil {
			vers <- brancher(c, "AABBCCDDEEFF")
		}
	}
}

// Hors Windows, l'interface du navigateur s'essaie dans un navigateur ordinaire, avec un faux moteur.
func naviguer(jeton, adresse string) { fmt.Println(jeton, adresse) }
