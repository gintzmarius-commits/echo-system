package main

import (
	"archive/zip"
	"bytes"
	"cmp"
	"context"
	"crypto"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"time"
)

// Les extensions de Navigateur viennent du magasin d'Edge ou de celui de Chrome. On vérifie que le paquet est bien signé par l'extension demandée, on le
// déplie dans « extensions-attente », et on le range dans « extensions » quand on a dit oui. Navigateur donne à WebView2 tout ce qui est dans « extensions ».

var (
	idExtension  = regexp.MustCompile(`^[a-p]{32}$`)
	versionSaine = regexp.MustCompile(`^\d+(\.\d+){0,3}$`)
	magasins     = map[string]string{
		"edge":   "https://edge.microsoft.com/extensionwebstorebase/v1/crx?response=redirect&prod=chromiumcrx&prodchannel=&x=",
		"chrome": "https://clients2.google.com/service/update2/crx?response=redirect&acceptformat=crx2,crx3&prodversion=",
	}
)

const poidsExtension = 80 << 20

type infosExtension struct {
	ID       string   `json:"id"`
	Nom      string   `json:"nom"`
	Detail   string   `json:"detail"`
	Version  string   `json:"version"`
	Icone    string   `json:"icone"`
	Page     string   `json:"page"`     // ses réglages, ou à défaut sa petite fenêtre
	Partout  bool     `json:"partout"`  // elle voit toutes les pages
	Pouvoirs []string `json:"pouvoirs"` // ce qu'elle demande d'autre, en français
}

func dossierExtensions(attente bool) string {
	return filepath.Join(dossier(), map[bool]string{false: "extensions", true: "extensions-attente"}[attente])
}

// champs lit un message protobuf : ses champs de type octets, par numéro.
func champs(b []byte) (map[uint64][][]byte, error) {
	r := map[uint64][][]byte{}
	for len(b) > 0 {
		cle, n := binary.Uvarint(b)
		if n <= 0 || cle&7 != 2 {
			return nil, errors.New("en-tête illisible")
		}
		b = b[n:]
		l, n := binary.Uvarint(b)
		if n <= 0 || l > uint64(len(b)-n) {
			return nil, errors.New("en-tête coupé")
		}
		r[cle>>3] = append(r[cle>>3], b[n:n+int(l)])
		b = b[n+int(l):]
	}
	return r, nil
}

// lireCRX vérifie qu'un paquet CRX3 est signé par la clé dont l'extension id tire son nom. Renvoie son archive et cette clé.
func lireCRX(b []byte, id string) (archive, cle []byte, err error) {
	if len(b) < 12 || string(b[:4]) != "Cr24" || binary.LittleEndian.Uint32(b[4:]) != 3 {
		return nil, nil, errors.New("ce n'est pas une extension")
	}
	n := uint64(binary.LittleEndian.Uint32(b[8:]))
	if n > uint64(len(b)-12) {
		return nil, nil, errors.New("paquet coupé")
	}
	archive = b[12+n:]
	tete, err := champs(b[12 : 12+n])
	if err != nil || len(tete[10000]) != 1 {
		return nil, nil, errors.New("en-tête illisible")
	}
	signe := tete[10000][0]
	h := sha256.New()
	h.Write([]byte("CRX3 SignedData\x00"))
	binary.Write(h, binary.LittleEndian, uint32(len(signe)))
	h.Write(signe)
	h.Write(archive)
	for _, p := range tete[2] { // les signatures RSA : celle du magasin, et celle de l'extension
		preuve, err := champs(p)
		if err != nil || len(preuve[1]) != 1 || len(preuve[2]) != 1 || nomDeCle(preuve[1][0]) != id {
			continue
		}
		c, err := x509.ParsePKIXPublicKey(preuve[1][0])
		if k, ok := c.(*rsa.PublicKey); err == nil && ok && rsa.VerifyPKCS1v15(k, crypto.SHA256, h.Sum(nil), preuve[2][0]) == nil {
			return archive, preuve[1][0], nil
		}
	}
	return nil, nil, errors.New("signature refusée")
}

// nomDeCle : le nom d'une extension est le début de l'empreinte de sa clé, écrit de a à p.
func nomDeCle(cle []byte) string {
	h := sha256.Sum256(cle)
	s := make([]byte, 0, 32)
	for _, x := range h[:16] {
		s = append(s, 'a'+x>>4, 'a'+x&15)
	}
	return string(s)
}

// deplier range l'archive dans d. La clé rejoint le manifeste : dépliée, l'extension garde ainsi son nom.
func deplier(archive, cle []byte, d string) error {
	z, err := zip.NewReader(bytes.NewReader(archive), int64(len(archive)))
	if err != nil {
		return err
	}
	if len(z.File) > 20000 {
		return errors.New("trop de fichiers")
	}
	reste := int64(400 << 20)
	for _, f := range z.File {
		nom := filepath.FromSlash(f.Name)
		if strings.HasSuffix(f.Name, "/") || strings.HasPrefix(f.Name, "_metadata/") { // Chrome refuse ce dossier dans une extension dépliée
			continue
		}
		if !filepath.IsLocal(nom) {
			return fmt.Errorf("fichier mal placé : %q", f.Name)
		}
		r, err := f.Open()
		if err != nil {
			return err
		}
		b, err := io.ReadAll(io.LimitReader(r, reste+1))
		r.Close()
		if reste -= int64(len(b)); err != nil || reste < 0 {
			return cmp.Or(err, errors.New("extension trop lourde"))
		}
		if f.Name == "manifest.json" {
			m := map[string]any{}
			if err := json.Unmarshal(bytes.TrimPrefix(b, []byte("\ufeff")), &m); err != nil {
				return err
			}
			m["key"] = base64.StdEncoding.EncodeToString(cle)
			if b, err = json.Marshal(m); err != nil {
				return err
			}
		}
		if err := os.MkdirAll(filepath.Dir(filepath.Join(d, nom)), 0o700); err != nil {
			return err
		}
		if err := os.WriteFile(filepath.Join(d, nom), b, 0o600); err != nil {
			return err
		}
	}
	return nil
}

var pouvoirs = []struct{ cle, dit string }{
	{"history", "lire ton historique"}, {"bookmarks", "lire tes favoris"}, {"downloads", "gérer tes téléchargements"}, {"cookies", "lire les cookies des sites"}, {"tabs", "voir tes onglets"},
	{"clipboardRead", "lire ce que tu copies"}, {"nativeMessaging", "parler à d'autres programmes du PC"}, {"geolocation", "connaître ta position"}, {"proxy", "changer le chemin de ta connexion"}, {"management", "gérer les autres extensions"},
}

func lireExtension(d string) (e infosExtension, err error) {
	b, err := os.ReadFile(filepath.Join(d, "manifest.json"))
	if err != nil {
		return e, err
	}
	type bouton struct {
		Popup string `json:"default_popup"`
	}
	var m struct {
		Name, Description, Version string
		DefaultLocale              string `json:"default_locale"`
		Icons                      map[string]string
		OptionsPage                string                `json:"options_page"`
		OptionsUI                  struct{ Page string } `json:"options_ui"`
		Action                     bouton
		BrowserAction              bouton `json:"browser_action"`
		Permissions                []any
		Hotes                      []string                     `json:"host_permissions"`
		ContentScripts             []struct{ Matches []string } `json:"content_scripts"`
	}
	if err = json.Unmarshal(bytes.TrimPrefix(b, []byte("\ufeff")), &m); err != nil {
		return e, err
	}
	// __MSG_nom__ : le texte est dans le dossier de la langue
	textes := func() map[string]struct{ Message string } {
		for _, l := range []string{"fr", "fr_FR", m.DefaultLocale, "en"} {
			r := map[string]struct{ Message string }{}
			if b, err := os.ReadFile(filepath.Join(d, "_locales", filepath.Base(l), "messages.json")); err == nil && json.Unmarshal(bytes.TrimPrefix(b, []byte("\ufeff")), &r) == nil {
				bas := map[string]struct{ Message string }{}
				for k, v := range r {
					bas[strings.ToLower(k)] = v
				}
				return bas
			}
		}
		return nil
	}()
	dire := func(s string) string {
		if k, ok := strings.CutPrefix(s, "__MSG_"); ok {
			s = textes[strings.ToLower(strings.TrimSuffix(k, "__"))].Message
		}
		return s
	}
	e = infosExtension{ID: filepath.Base(d), Nom: court(cmp.Or(dire(m.Name), "Extension"), 80), Detail: court(dire(m.Description), 200), Version: court(m.Version, 30), Pouvoirs: []string{}}
	e.Page = cmp.Or(m.OptionsUI.Page, m.OptionsPage, m.Action.Popup, m.BrowserAction.Popup)
	sites := m.Hotes
	for _, c := range m.ContentScripts {
		sites = append(sites, c.Matches...)
	}
	for _, p := range m.Permissions {
		s, _ := p.(string)
		sites = append(sites, s)
		for _, x := range pouvoirs {
			if x.cle == s {
				e.Pouvoirs = append(e.Pouvoirs, x.dit)
			}
		}
	}
	e.Partout = slices.ContainsFunc(sites, func(s string) bool { return s == "<all_urls>" || strings.Contains(s, "://*/") })
	taille := 0
	for t, f := range m.Icons {
		var n int
		fmt.Sscan(t, &n)
		if nom := filepath.FromSlash(strings.TrimPrefix(f, "/")); n > taille && n <= 128 && strings.HasSuffix(f, ".png") && filepath.IsLocal(nom) {
			if b, err := os.ReadFile(filepath.Join(d, nom)); err == nil && len(b) < 200_000 {
				taille, e.Icone = n, "data:image/png;base64,"+base64.StdEncoding.EncodeToString(b)
			}
		}
	}
	return e, nil
}

// chercherExtension la prend au magasin, la vérifie et la déplie, sans encore l'installer.
func chercherExtension(ctx context.Context, id, magasin, version string) (e infosExtension, err error) {
	if !idExtension.MatchString(id) || magasins[magasin] == "" || !versionSaine.MatchString(version) {
		return e, errors.New("Cette page n'est pas celle d'une extension.")
	}
	x := url.QueryEscape("id=" + id + "&installsource=ondemand&uc")
	adresse := magasins[magasin] + x
	if magasin == "chrome" {
		adresse = magasins[magasin] + version + "&x=" + x
	}
	ctx, fin := context.WithTimeout(ctx, 90*time.Second)
	defer fin()
	r, err := http.NewRequestWithContext(ctx, "GET", adresse, nil)
	if err != nil {
		return e, err
	}
	rep, err := http.DefaultClient.Do(r)
	if err != nil {
		return e, errors.New("Le magasin ne répond pas. Vérifie ta connexion.")
	}
	defer rep.Body.Close()
	b, err := io.ReadAll(io.LimitReader(rep.Body, poidsExtension+1))
	if err != nil || rep.StatusCode != 200 || len(b) > poidsExtension {
		return e, errors.New("Le magasin n'a pas donné cette extension.")
	}
	return preparerExtension(b, id)
}

func preparerExtension(b []byte, id string) (e infosExtension, err error) {
	archive, cle, err := lireCRX(b, id)
	if err == nil {
		d := filepath.Join(dossierExtensions(true), id)
		os.RemoveAll(d)
		if err = deplier(archive, cle, d); err == nil {
			if e, err = lireExtension(d); err == nil {
				return e, nil
			}
		}
		os.RemoveAll(d)
	}
	log.Print("extension ", id, " : ", err)
	return e, errors.New("Ce paquet n'est pas celui que l'extension a signé, ou il est abîmé. Il n'a pas été gardé.")
}

func (n *noyau) routesExtensions(route func(string, func(pageOuverte, json.RawMessage) (any, error))) {
	type demande struct{ ID, Magasin, V string }
	lire := func(b json.RawMessage) (d demande, err error) {
		json.Unmarshal(b, &d)
		if !idExtension.MatchString(d.ID) {
			err = errors.New("Extension inconnue.")
		}
		return
	}
	route("extension", func(_ pageOuverte, b json.RawMessage) (any, error) {
		d, err := lire(b)
		if err != nil {
			return nil, err
		}
		return chercherExtension(context.Background(), d.ID, d.Magasin, d.V)
	})
	route("extension-oui", func(_ pageOuverte, b json.RawMessage) (any, error) {
		d, err := lire(b)
		if err != nil {
			return nil, err
		}
		if err := os.MkdirAll(dossierExtensions(false), 0o700); err != nil {
			return nil, err
		}
		va := filepath.Join(dossierExtensions(false), d.ID)
		os.RemoveAll(va)
		return true, os.Rename(filepath.Join(dossierExtensions(true), d.ID), va)
	})
	route("extension-ote", func(_ pageOuverte, b json.RawMessage) (any, error) {
		d, err := lire(b)
		if err != nil {
			return nil, err
		}
		return true, os.RemoveAll(filepath.Join(dossierExtensions(false), d.ID))
	})
	route("extensions", func(pageOuverte, json.RawMessage) (any, error) {
		l := []infosExtension{}
		d, _ := os.ReadDir(dossierExtensions(false))
		for _, x := range d {
			if idExtension.MatchString(x.Name()) {
				if e, err := lireExtension(filepath.Join(dossierExtensions(false), x.Name())); err == nil {
					l = append(l, e)
				}
			}
		}
		return l, nil
	})
}

// pageExtension : l'adresse d'une page d'une extension installée, seulement si elle y est vraiment.
func pageExtension(id string) string {
	if !idExtension.MatchString(id) {
		return ""
	}
	e, err := lireExtension(filepath.Join(dossierExtensions(false), id))
	p, _, _ := strings.Cut(strings.TrimPrefix(e.Page, "/"), "?")
	if p, _, _ = strings.Cut(p, "#"); err != nil || p == "" || !filepath.IsLocal(filepath.FromSlash(p)) {
		return ""
	}
	return "chrome-extension://" + id + "/" + path.Clean(p)
}
