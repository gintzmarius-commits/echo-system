package main

import (
	"bytes"
	"image"
	"image/color"
	"image/png"
	"os"
	"path/filepath"
	"testing"
	"time"
	"unsafe"
)

// Montre une vraie notification sur le bureau, la photographie pendant qu'elle vit, puis clique dessus.
// Les images vont dans le dossier ECHO_IMAGES s'il est donné.
func TestGoutte(t *testing.T) {
	ouvert := make(chan int64, 1)
	inst, _, _ := pGetModule.Call(0)
	ordre := make(chan string, 1)
	v, err := nouvelleVitrine(inst, func(fil int64, _ string) { ouvert <- fil }, func(o string) { ordre <- o })
	if err != nil {
		t.Fatal(err)
	}
	var bureau [4]int32
	pParametres.Call(0x30, 0, uintptr(unsafe.Pointer(&bureau)), 0)
	l, h := int(largeurFenetre()), int(hauteurFenetre())
	photographier := func(nom string) []byte {
		e, err := nouvelleToile(l, h)
		if err != nil {
			t.Fatal(err)
		}
		defer e.liberer()
		ecran, _, _ := pGetDC.Call(0)
		pBitBlt.Call(e.dc, 0, 0, uintptr(l), uintptr(h), ecran, uintptr(bureau[2])-uintptr(l), uintptr(bureau[3])-uintptr(h), 0x40000000|0x00cc0020)
		pReleaseDC.Call(0, ecran)
		if d := os.Getenv("ECHO_IMAGES"); d != "" {
			im := image.NewRGBA(image.Rect(0, 0, l, h))
			for i := 0; i < len(e.px); i += 4 {
				im.Set(i/4%l, i/4/l, color.RGBA{e.px[i+2], e.px[i+1], e.px[i], 255})
			}
			f, _ := os.Create(filepath.Join(d, "goutte-"+nom+".png"))
			png.Encode(f, im)
			f.Close()
		}
		return bytes.Clone(e.px)
	}
	fenetre := func() uintptr {
		f, _, _ := user32.NewProc("FindWindowW").Call(uintptr(unsafe.Pointer(u16("EchoGoutte"))), 0)
		return f
	}

	// La goutte ne se voit pas elle-même : une photo de l'écran montre le bureau comme si elle n'était pas là.
	avant := photographier("0-avant")
	v.arrivee <- avis{Fil: 5, Nom: "Zoé", Texte: "Coucou"}
	time.Sleep(1500 * time.Millisecond)
	if fenetre() == 0 {
		t.Fatal("la goutte n'a pas de fenêtre")
	}
	if n := differences(avant, photographier("0-invisible")); n > l*h/20 {
		t.Errorf("la goutte est dans la photo de l'écran : %d points sur %d ont changé", n, l*h)
	}
	envoyer := user32.NewProc("PostMessageW")
	envoyer.Call(fenetre(), 0x205, 0, 0)
	time.Sleep(1500 * time.Millisecond)
	if fenetre() != 0 {
		t.Fatal("la fenêtre de la goutte est restée après sa fermeture")
	}

	v.immobile = true
	v.arrivee <- avis{Fil: 7, Nom: "Maman", Texte: "Tu passes prendre le pain ? 🥖😄"}
	for _, n := range []string{"1", "2", "3", "4", "5", "6"} {
		time.Sleep(60 * time.Millisecond)
		photographier(n)
	}
	time.Sleep(900 * time.Millisecond)
	if n := differences(avant, photographier("7-ouverte")); n < l*h/8 {
		t.Errorf("la goutte n'est pas à l'écran : %d points sur %d ont changé", n, l*h)
	}
	v.arrivee <- avis{Fil: 9, Nom: "Hugo, Léa, Sam", Texte: "On se retrouve devant le cinéma à 20 h 15, et pensez à prendre les billets avant de partir"}
	time.Sleep(150 * time.Millisecond)
	photographier("8-pousse")
	time.Sleep(900 * time.Millisecond)
	photographier("9-deux-lignes")
	envoyer.Call(fenetre(), 0x201, 1, uintptr(80<<16|200))
	time.Sleep(80 * time.Millisecond)
	envoyer.Call(fenetre(), 0x202, 0, uintptr(80<<16|200))
	select {
	case f := <-ouvert:
		if f != 9 {
			t.Fatalf("le clic a ouvert %d", f)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("le clic n'a rien ouvert")
	}
	time.Sleep(120 * time.Millisecond)
	photographier("10-repart")
	time.Sleep(1500 * time.Millisecond)
	photographier("11-apres")
	if fenetre() != 0 {
		t.Fatal("la fenêtre de la goutte est restée")
	}

	// Un appel reste tant qu'il sonne, fait attendre les messages, et ses boutons répondent.
	v.arrivee <- avis{Nom: "Maman", Texte: "Appel entrant", appel: true}
	time.Sleep(7500 * time.Millisecond)
	v.arrivee <- avis{Fil: 7, Nom: "Zoé", Texte: "Tu es là ?"}
	photographier("12-appel")
	x := uintptr(largeurFenetre() - margeGoutte - largeurGoutte + placeBoutons[1])
	envoyer.Call(fenetre(), 0x201, 1, 80<<16|x)
	envoyer.Call(fenetre(), 0x202, 0, 80<<16|x)
	select {
	case o := <-ordre:
		if o != "repondre" {
			t.Fatalf("le bouton vert a fait « %s »", o)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("le bouton vert n'a rien fait")
	}
	v.arrivee <- avis{appel: true}
	time.Sleep(2500 * time.Millisecond)
	photographier("13-message-apres")
	if fenetre() == 0 {
		t.Fatal("le message arrivé pendant l'appel n'est pas montré ensuite")
	}
}

func differences(a, b []byte) (n int) {
	for i := 0; i < len(a); i += 4 {
		if max(a[i], b[i])-min(a[i], b[i]) > 24 || max(a[i+1], b[i+1])-min(a[i+1], b[i+1]) > 24 {
			n++
		}
	}
	return
}
