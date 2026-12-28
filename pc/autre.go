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
	select {}
}
func remettreDevant(string) bool          { return false }
func alerte(s string)                     { fmt.Println(s) }
func fenetre(_, url string)               { fmt.Println(url) }
func ouvrirLien(s string) error           { fmt.Println("lien", s); return nil }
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
