package main

import (
	"log"

	"echo-maps/commun"
	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/registry"
)

// reglagesWindows : la page Notifications des réglages de Windows, appli par appli.
type reglagesWindows struct{}

const cleNotifs = `Software\Microsoft\Windows\CurrentVersion\Notifications\Settings`

// applis : celles qui ont déjà envoyé une notification. L'identifiant d'une appli peut contenir des « \ » : ce sont alors des clés imbriquées.
func (reglagesWindows) applis() (l []string) {
	var descendre func(chemin string)
	descendre = func(chemin string) {
		k, err := registry.OpenKey(registry.CURRENT_USER, cleNotifs+chemin, registry.READ)
		if err != nil {
			return
		}
		defer k.Close()
		sous, _ := k.ReadSubKeyNames(-1)
		valeurs, _ := k.ReadValueNames(-1)
		if chemin != "" && (len(sous) == 0 || len(valeurs) > 0) {
			l = append(l, chemin[1:])
		}
		for _, s := range sous {
			descendre(chemin + `\` + s)
		}
	}
	descendre("")
	return
}

func (reglagesWindows) lire(appli string) int {
	k, err := registry.OpenKey(registry.CURRENT_USER, cleNotifs+`\`+appli, registry.QUERY_VALUE)
	if err != nil {
		return sansReglage
	}
	defer k.Close()
	v, _, err := k.GetIntegerValue("ShowBanner")
	if err != nil {
		return sansReglage
	}
	return int(v)
}

func (reglagesWindows) ecrire(appli string, v int) error {
	k, _, err := registry.CreateKey(registry.CURRENT_USER, cleNotifs+`\`+appli, registry.SET_VALUE)
	if err != nil {
		return err
	}
	defer k.Close()
	if v == sansReglage {
		return k.DeleteValue("ShowBanner")
	}
	return k.SetDWordValue("ShowBanner", uint32(v))
}

// ouvrirAppli lance l'appli d'une notification. Windows ne dit pas ce que ses boutons ouvriraient : ils restent dans son centre de notifications,
// qu'on ouvre quand l'appli n'a pas de fenêtre à elle.
func ouvrirAppli(appli string) {
	if err := windows.ShellExecute(0, u16("open"), u16(`shell:AppsFolder\`+appli), nil, nil, windows.SW_SHOWNORMAL); err != nil {
		log.Printf("ouvrir %s : %v", appli, err)
		if err := commun.OuvrirLien("ms-actioncenter:"); err != nil {
			log.Print(err)
		}
	}
}
