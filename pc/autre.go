//go:build !windows

package main

import "fmt"

// Hors Windows, seul le noyau tourne : il sert aux tests automatiques.
func zoneNotification(n *noyau) {
	n.notifier = func(m avis) { fmt.Println("notification", m.Nom, m.Fil, len(m.image), m.appel) }
	select {}
}
func remettreDevant(string) bool { return false }
func alerte(s string)            { fmt.Println(s) }
func fenetre(_, url string)      { fmt.Println(url) }
func ouvrirLien(s string) error  { fmt.Println("lien", s); return nil }
