//go:build !windows

package commun

import "fmt"

// Hors Windows, la fenêtre est un navigateur piloté par les essais automatiques : on lui donne l'adresse et on attend.
func Fenetre(_, _, url string) {
	fmt.Println(url)
	select {}
}

func RemettreDevant(string) bool { return false }
func Alerte(_, s string)         { fmt.Println(s) }
func OuvrirLien(s string) error  { fmt.Println("lien", s); return nil }
