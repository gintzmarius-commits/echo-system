// Echo-system : une suite, un noyau commun.
//
//	echo-system.exe          fenêtre principale
//	messages.exe             Messages for Windows (même code, compilé avec -X main.app=messages)
//	contacts.exe             Contacts for Windows
//	telephone.exe            Téléphone for Windows
//	fichiers.exe             Fichiers for Windows
//	galerie.exe              Galerie for Windows
//	navigateur.exe <adresse> Navigateur for Windows, qui a sa propre fenêtre (navigateur_windows.go)
//	echo-system.exe --noyau  programme de fond, lancé avec Windows
package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"flag"
	"log"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"time"

	"echo-maps/commun"
)

var app = "echo-system"

var titres = map[string]string{"echo-system": "Echo-system", "messages": "Messages for Windows", "contacts": "Contacts for Windows", "telephone": "Téléphone for Windows", "fichiers": "Fichiers for Windows", "galerie": "Galerie for Windows", "navigateur": "Navigateur for Windows"}

// lancer démarre un autre programme de la suite, installé dans le même dossier.
func lancer(nom string, args ...string) error {
	moi, err := os.Executable()
	if err != nil {
		return err
	}
	if runtime.GOOS == "windows" {
		nom += ".exe"
	}
	c := exec.Command(filepath.Join(filepath.Dir(moi), nom), args...)
	if err := c.Start(); err != nil {
		return err
	}
	return c.Process.Release()
}

const installeurMaps = "https://github.com/gintzmarius-commits/echo-system/releases/latest/download/Echo-maps-Installation.exe"

// ouvrirMaps : Echo-maps est une appli à part, libre et gratuite (dossier maps/). Si elle n'est pas là, on la télécharge.
func ouvrirMaps() error {
	exe := filepath.Join(os.Getenv("ProgramFiles"), "Echo-maps", "echo-maps.exe")
	if _, err := os.Stat(exe); err != nil {
		return commun.OuvrirLien(installeurMaps)
	}
	return exec.Command(exe).Start()
}

func noyauPret(jeton string) bool {
	r, err := http.NewRequest("GET", "http://127.0.0.1:"+portLocal+"/api/etat", nil)
	if err != nil {
		return false
	}
	r.AddCookie(&http.Cookie{Name: "echo", Value: jeton})
	c := http.Client{Timeout: 2 * time.Second}
	rep, err := c.Do(r)
	if err != nil {
		return false
	}
	rep.Body.Close()
	return rep.StatusCode == 200
}

// joindreNoyau démarre le noyau s'il ne tourne pas et renvoie le jeton d'accès.
func joindreNoyau() (string, error) {
	for i := range 60 {
		if c, err := lireConfig(); err == nil && noyauPret(c.Jeton) {
			return c.Jeton, nil
		}
		if i == 0 {
			if err := lancer("echo-system", "--noyau"); err != nil {
				return "", err
			}
		}
		time.Sleep(250 * time.Millisecond)
	}
	return "", errors.New("Echo-system ne démarre pas. Redémarre le PC puis réessaie.")
}

func main() {
	fond := flag.Bool("noyau", false, "programme de fond")
	fil := flag.Int64("fil", 0, "conversation à ouvrir")
	num := flag.String("num", "", "numéro à qui écrire")
	chemin := flag.String("chemin", "", "dossier à montrer dans Fichiers")
	rendre := flag.Bool("rendre-bannieres", false, "remet les bannières de Windows, avant la désinstallation")
	flag.Parse()

	if *rendre {
		if n, err := nouveauNoyau(); err == nil {
			n.rendreBannieres(reglagesWindows{})
		}
		return
	}

	if *fond {
		if f, err := os.Create(filepath.Join(dossier(), "journal.txt")); err == nil && runtime.GOOS == "windows" {
			log.SetOutput(f)
		}
		n, err := nouveauNoyau()
		if err != nil {
			log.Fatal(err)
		}
		if !n.demarrer() {
			return
		}
		zoneNotification(n) // bloque
		return
	}

	if commun.RemettreDevant(titres[app]) {
		if app == "navigateur" && flag.Arg(0) != "" {
			passerAuNavigateur(flag.Arg(0))
		}
		return
	}
	jeton, err := joindreNoyau()
	if err != nil {
		commun.Alerte(titres[app], err.Error())
		return
	}
	if app == "navigateur" {
		naviguer(jeton, flag.Arg(0))
		return
	}
	q := url.Values{"jeton": {jeton}, "app": {app}, "num": {*num}, "chemin": {*chemin}}
	if *fil != 0 {
		q.Set("fil", strconv.FormatInt(*fil, 10))
	}
	commun.Fenetre(titres[app], filepath.Join(dossier(), "fenetre-"+app), "http://127.0.0.1:"+portLocal+"/entrer?"+q.Encode())
}

// passerAuNavigateur donne ce lien à la fenêtre déjà ouverte.
func passerAuNavigateur(adresse string) {
	c, err := lireConfig()
	b, _ := json.Marshal(pageOuverte{URL: adresse})
	if err != nil {
		return
	}
	r, err := http.NewRequest("POST", "http://127.0.0.1:"+portLocal+"/api/nav/ouvrir", bytes.NewReader(b))
	if err != nil {
		return
	}
	r.AddCookie(&http.Cookie{Name: "echo", Value: c.Jeton})
	if rep, err := http.DefaultClient.Do(r); err == nil {
		rep.Body.Close()
	}
}
