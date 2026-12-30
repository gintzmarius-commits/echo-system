package main

import (
	"archive/zip"
	"bytes"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/binary"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// fabriquerCRX fait un vrai paquet signé, comme ceux des magasins.
func fabriquerCRX(t *testing.T, fichiers map[string]string) ([]byte, string) {
	k, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	cle, _ := x509.MarshalPKIXPublicKey(&k.PublicKey)
	var a bytes.Buffer
	z := zip.NewWriter(&a)
	for nom, c := range fichiers {
		w, _ := z.Create(nom)
		w.Write([]byte(c))
	}
	z.Close()
	champ := func(n uint64, b []byte) []byte {
		return append(binary.AppendUvarint(binary.AppendUvarint(nil, n<<3|2), uint64(len(b))), b...)
	}
	h := sha256.Sum256(cle)
	signe := champ(1, h[:16])
	d := sha256.New()
	d.Write([]byte("CRX3 SignedData\x00"))
	binary.Write(d, binary.LittleEndian, uint32(len(signe)))
	d.Write(signe)
	d.Write(a.Bytes())
	s, _ := rsa.SignPKCS1v15(rand.Reader, k, crypto.SHA256, d.Sum(nil))
	tete := append(champ(2, append(champ(1, cle), champ(2, s)...)), champ(10000, signe)...)
	b := binary.LittleEndian.AppendUint32([]byte("Cr24\x03\x00\x00\x00"), uint32(len(tete)))
	return append(append(b, tete...), a.Bytes()...), nomDeCle(cle)
}

func TestExtensions(t *testing.T) {
	t.Setenv("ECHO_DIR", t.TempDir())
	manifeste := `{"manifest_version":3,"name":"__MSG_Nom__","version":"1.2","default_locale":"en","permissions":["history","storage"],"host_permissions":["<all_urls>"],"options_page":"reglages.html"}`
	b, id := fabriquerCRX(t, map[string]string{"manifest.json": manifeste, "_locales/fr/messages.json": `{"nom":{"message":"Bloqueur"}}`, "_metadata/verified_contents.json": "x", "reglages.html": "ok"})
	e, err := preparerExtension(b, id)
	if err != nil || e.Nom != "Bloqueur" || !e.Partout || len(e.Pouvoirs) != 1 || e.Page != "reglages.html" {
		t.Fatal(e, err)
	}
	d := filepath.Join(dossierExtensions(true), id)
	if m, _ := os.ReadFile(filepath.Join(d, "manifest.json")); !strings.Contains(string(m), `"key":"`) {
		t.Fatal("la clé manque : l'extension changerait de nom")
	}
	if _, err := os.Stat(filepath.Join(d, "_metadata")); err == nil {
		t.Fatal("_metadata ne doit pas être déplié")
	}
	if pageExtension(id) != "" {
		t.Fatal("pas encore installée")
	}
	os.MkdirAll(dossierExtensions(false), 0o700)
	os.Rename(d, filepath.Join(dossierExtensions(false), id))
	if p := pageExtension(id); p != "chrome-extension://"+id+"/reglages.html" {
		t.Fatal(p)
	}

	// un octet changé, une autre extension que celle demandée, un fichier qui sort de son dossier
	faux := bytes.Clone(b)
	faux[len(faux)-40] ^= 1
	if _, err := preparerExtension(faux, id); err == nil {
		t.Fatal("paquet modifié accepté")
	}
	if _, err := preparerExtension(b, strings.Repeat("a", 32)); err == nil {
		t.Fatal("nom d'une autre accepté")
	}
	b, id = fabriquerCRX(t, map[string]string{"manifest.json": manifeste, "../dehors.txt": "x"})
	if _, err := preparerExtension(b, id); err == nil {
		t.Fatal("fichier hors du dossier accepté")
	}
	if _, err := os.Stat(filepath.Join(dossierExtensions(true), id)); err == nil {
		t.Fatal("un paquet refusé ne reste pas sur le disque")
	}
}
