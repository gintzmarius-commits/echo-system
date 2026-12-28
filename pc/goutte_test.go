package main

import "testing"

// Une notification sort de la barre des tâches, s'ouvre, reste six secondes et repart, sans rien laisser à l'écran.
func TestVieDeLaGoutte(t *testing.T) {
	g := nouvelleGoutte(1.5, false)
	l, h := int(largeurFenetre()*g.ech), int(hauteurFenetre()*g.ech)
	fond, dst := make([]byte, l*h*4), make([]byte, l*h*4)
	peints := func() (n int) {
		g.dessiner(dst, fond, l, h)
		for i := 3; i < len(dst); i += 4 {
			if dst[i] == 255 {
				n++
			}
		}
		return
	}
	if n := peints(); n > 0 {
		t.Errorf("elle est déjà à l'écran avant d'arriver : %d points", n)
	}
	g.ajouter(&page{fil: 1})
	vivre := func(s float64) {
		for range int(s * 60) {
			g.avancer(1.0 / 60)
		}
	}
	vivre(1.5)
	if n, plein := peints(), int(largeurGoutte*hauteurGoutte*g.ech*g.ech); n < plein*8/10 || n > plein {
		t.Errorf("ouverte, elle couvre %d points au lieu d'un peu moins de %d", n, plein)
	}
	if bouge := g.avancer(1.0 / 60); bouge {
		t.Error("posée, elle devrait laisser l'ordinateur tranquille")
	}
	g.ajouter(&page{fil: 2})
	vivre(1)
	if len(g.pages) != 1 || g.pages[0].fil != 2 {
		t.Error("le nouveau message n'a pas remplacé l'ancien")
	}
	g.survol = true
	vivre(10)
	if g.sortie != 0 {
		t.Error("elle est partie alors que la souris était dessus")
	}
	g.survol = false
	vivre(8)
	if !g.finie {
		t.Error("elle n'est pas repartie")
	}
	if n := peints(); n > l*2 {
		t.Errorf("elle laisse %d points à l'écran", n)
	}
}
