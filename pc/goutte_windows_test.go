package main

import (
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
	v, err := nouvelleVitrine(inst, func(fil int64) { ouvert <- fil })
	if err != nil {
		t.Fatal(err)
	}
	var bureau [4]int32
	pParametres.Call(0x30, 0, uintptr(unsafe.Pointer(&bureau)), 0)
	l, h := int(largeurFenetre()), int(hauteurFenetre())
	photographier := func(nom string) *toile {
		e, err := nouvelleToile(l, h)
		if err != nil {
			t.Fatal(err)
		}
		ecran, _, _ := pGetDC.Call(0)
		// CAPTUREBLT : avec les fenêtres transparentes, donc la goutte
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
		return e
	}
	photographier("0-avant")
	v.arrivee <- avis{Fil: 7, Nom: "Maman", Texte: "Tu passes prendre le pain ? 🥖😄"}
	for _, n := range []string{"1", "2", "3", "4", "5", "6"} {
		time.Sleep(70 * time.Millisecond)
		photographier(n)
	}
	time.Sleep(900 * time.Millisecond)
	photographier("7-ouverte")
	v.arrivee <- avis{Fil: 9, Nom: "Hugo, Léa, Sam", Texte: "On se retrouve devant le cinéma à 20 h 15, et pensez à prendre les billets avant de partir"}
	time.Sleep(150 * time.Millisecond)
	photographier("8-pousse")
	time.Sleep(900 * time.Millisecond)
	photographier("9-deux-lignes")

	fen, _, _ := pFindWindow.Call(uintptr(unsafe.Pointer(u16("EchoGoutte"))), 0)
	if fen == 0 {
		t.Fatal("la goutte n'a pas de fenêtre")
	}
	envoyer := user32.NewProc("PostMessageW")
	envoyer.Call(fen, 0x201, 1, uintptr(80<<16|200))
	time.Sleep(80 * time.Millisecond)
	envoyer.Call(fen, 0x202, 0, uintptr(80<<16|200))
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
	if fen, _, _ = pFindWindow.Call(uintptr(unsafe.Pointer(u16("EchoGoutte"))), 0); fen != 0 {
		t.Fatal("la fenêtre de la goutte est restée")
	}
}
