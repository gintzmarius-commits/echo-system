//go:build !windows

package main

import (
	"io/fs"
	"os"
	"path/filepath"
	"strings"
)

// Hors Windows, un dossier d'essai joue le rôle du PC.
func lieuxPC() (l []lieu) {
	d := os.Getenv("ECHO_FICHIERS")
	for _, x := range [][3]string{{"Bureau", "Bureau", "bureau"}, {"Documents", "Documents", "documents"}, {"Images", "Images", "images"}, {"Téléchargements", "Téléchargements", "telechargements"}, {"Musique", "Musique", "musique"}, {"Vidéos", "Vidéos", "videos"}} {
		if d != "" {
			l = append(l, lieu{x[0], filepath.Join(d, x[1]), x[2]})
		}
	}
	return
}
func disquesPC() []lieu              { return []lieu{{"Disque local (C:)", "/", "disque"}} }
func placePC(string) (int64, int64)  { return 118 << 30, 238 << 30 }
func cachePC(fs.DirEntry) bool       { return false }
func ouvrirFichierPC(c string) error { println("ouvrir", c); return nil }
func vignettePC(c string, cote int) ([]byte, error) {
	if !strings.HasPrefix(typeDe(c), "image/") {
		return nil, os.ErrInvalid
	}
	return reduireImage(c, cote)
}
func jeterPC(l []string) error {
	d := filepath.Join(dossier(), "corbeille")
	os.MkdirAll(d, 0o700)
	for _, c := range l {
		if err := os.Rename(c, libre(d, filepath.Base(c))); err != nil {
			return err
		}
	}
	return nil
}
