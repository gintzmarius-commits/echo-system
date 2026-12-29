package main

import (
	"maps"
	"slices"
	"testing"
)

type fauxReglages map[string]int

func (f fauxReglages) applis() []string { return slices.Sorted(maps.Keys(f)) }
func (f fauxReglages) lire(a string) int {
	if v, ok := f[a]; ok {
		return v
	}
	return sansReglage
}
func (f fauxReglages) ecrire(a string, v int) error { f[a] = v; return nil }

func TestNotifsEnVerre(t *testing.T) {
	t.Setenv("ECHO_DIR", t.TempDir())
	n, err := nouveauNoyau()
	if err != nil {
		t.Fatal(err)
	}
	var vues []avis
	n.notifier = func(a avis) { vues = append(vues, a) }
	depart := fauxReglages{"Discord": sansReglage, "Chrome": 1, "Bruyante": 0, "MSTeams_8wekyb3d8bbwe!MSTeams": sansReglage}
	w := maps.Clone(depart)
	n.brancherNotifs(w)
	n.lireNotifs("notifs 0")
	if n.etat().Verre != "non" || !maps.Equal(w, depart) {
		t.Fatal("rien ne doit changer sans demande", n.etat().Verre, w)
	}
	if err := n.mettreEnVerre(true); err != nil {
		t.Fatal(err)
	}
	if n.etat().Verre != "accord" || !maps.Equal(w, depart) {
		t.Fatal("ni sans l'accord de l'utilisateur", n.etat().Verre, w)
	}
	n.lireNotifs("notifs 1")
	if voulu := (fauxReglages{"Discord": 0, "Chrome": 0, "Bruyante": 0, "MSTeams_8wekyb3d8bbwe!MSTeams": sansReglage}); !maps.Equal(w, voulu) {
		t.Fatal(w)
	}
	n.lireNotifs("notif\tDiscord\tDiscord\tZoé\tTu joues ?\t")
	n.lireNotifs("notif\tBruyante\tBruyante\tPub\tEncore\t")               // l'utilisateur l'avait fait taire
	n.lireNotifs("notif\tMSTeams_8wekyb3d8bbwe!MSTeams\tTeams\tAppel\t\t") // Windows la montre
	n.lireNotifs("notif\tNouvelle\tNouvelle\tUn\t1\t")                     // Windows l'a déjà montrée, la suivante sera pour nous
	n.lireNotifs("notif\tNouvelle\tNouvelle\tDeux\t2\t")
	if len(vues) != 2 || vues[0].Nom != "Zoé" || vues[0].Texte != "Discord : Tu joues ?" || vues[0].appli != "Discord" || vues[1].Nom != "Deux" {
		t.Fatalf("%+v", vues)
	}
	w["Chrome"] = 1 // remise par l'utilisateur dans les réglages de Windows
	n.lireNotifs("notif\tChrome\tChrome\tSite\tBonjour\t")
	n.lireNotifs("notif\tChrome\tChrome\tSite\tBonsoir\t")
	if len(vues) != 2 || w["Chrome"] != 1 {
		t.Fatal("c'est l'utilisateur qui décide", w, vues)
	}
	n.perdreNotifs()
	depart["Nouvelle"] = sansReglage
	if !maps.Equal(w, depart) || n.etat().Verre != "" {
		t.Fatal("tout doit revenir quand on s'arrête", w)
	}
	n.lireNotifs("notifs 1")
	if w["Discord"] != 0 || w["Chrome"] != 1 {
		t.Fatal("et repartir comme avant", w)
	}
	if err := n.mettreEnVerre(false); err != nil || !maps.Equal(w, depart) || n.etat().Verre != "non" {
		t.Fatal(err, w)
	}
}
