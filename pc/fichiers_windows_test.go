package main

import (
	"bytes"
	"image"
	"image/color"
	"image/png"
	"os"
	"path/filepath"
	"testing"
)

// Les vraies fonctions de Windows : ses dossiers, la vignette de l'Explorateur, et la corbeille.
func TestFichiersWindows(t *testing.T) {
	l := append(lieuxPC(), disquesPC()...)
	t.Logf("%+v", l)
	if len(l) < 5 || l[len(l)-1].Genre != "disque" {
		t.Fatal("dossiers introuvables")
	}
	if a, b := placePC(l[0].Chemin); a <= 0 || b <= a {
		t.Fatal(a, b)
	}
	im := image.NewRGBA(image.Rect(0, 0, 400, 200))
	for i := range 400 * 200 {
		c := color.RGBA{230, 40, 20, 255}
		if i/400 >= 100 {
			c = color.RGBA{20, 40, 230, 255}
		}
		im.SetRGBA(i%400, i/400, c)
	}
	var b bytes.Buffer
	png.Encode(&b, im)
	f := filepath.Join(t.TempDir(), "à l'endroit.png")
	os.WriteFile(f, b.Bytes(), 0o644)
	v, err := vignettePC(f, 200)
	if err != nil {
		t.Fatal(err)
	}
	r, _, err := image.Decode(bytes.NewReader(v))
	if err != nil || r.Bounds().Dx() != 200 || r.Bounds().Dy() != 100 {
		t.Fatal(err, r.Bounds())
	}
	if h, _, z, _ := r.At(100, 20).RGBA(); h>>8 < 180 || z>>8 > 80 {
		t.Fatalf("en haut, du rouge : %x %x", h, z)
	}
	if err := jeterPC([]string{f}); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(f); err == nil {
		t.Fatal("toujours là")
	}
}
