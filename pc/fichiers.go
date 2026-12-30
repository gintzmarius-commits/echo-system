package main

import (
	"bytes"
	"cmp"
	"context"
	"encoding/json"
	"errors"
	"image"
	"image/jpeg"
	"io"
	"io/fs"
	"log"
	"mime"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode"

	_ "image/gif"
	_ "image/png"
)

// Fichiers et Galerie. Chaque appareil sait faire les mêmes gestes sur ses propres fichiers : ici pour le PC, Fichiers.kt pour le téléphone.
// Une fenêtre du PC s'adresse aux deux de la même façon ; le téléphone passe par nous pour voir ce PC, si on le lui a permis.

type element struct {
	Chemin  string `json:"chemin"`
	Nom     string `json:"nom"`
	Dossier bool   `json:"dossier,omitempty"`
	Taille  int64  `json:"taille"`
	Date    int64  `json:"date"`
	Type    string `json:"type"`
	Album   string `json:"album,omitempty"` // dans la Galerie : son dossier
	Duree   int64  `json:"duree,omitempty"` // celle d'une vidéo du téléphone, en ms
}

type lieu struct {
	Nom    string `json:"nom"`
	Chemin string `json:"chemin"`
	Genre  string `json:"genre"` // bureau, documents, images, videos, musique, telechargements, disque
}

type racines struct {
	Nom   string `json:"nom"`
	Lieux []lieu `json:"lieux"`
	Libre int64  `json:"libre"`
	Total int64  `json:"total"`
}

// geste : tout ce qu'on peut demander à un appareil. Chacun n'en lit que ce qui le concerne.
type geste struct {
	Chemin  string   `json:"chemin,omitempty"`
	Chemins []string `json:"chemins,omitempty"`
	Dossier string   `json:"dossier,omitempty"`
	Nom     string   `json:"nom,omitempty"`
	Q       string   `json:"q,omitempty"`
	Garder  bool     `json:"garder,omitempty"` // copier au lieu de déplacer
	Cote    int      `json:"cote,omitempty"`
	De      int64    `json:"de,omitempty"`
	N       int      `json:"n,omitempty"`
	B       []byte   `json:"b,omitempty"`
	ID      string   `json:"id,omitempty"`   // celui d'un fichier en train d'arriver
	Fin     bool     `json:"fin,omitempty"`  // c'était son dernier morceau
	Date    int64    `json:"date,omitempty"` // celle à lui donner alors
}

type morceau struct {
	B      []byte `json:"b"`
	Taille int64  `json:"taille"`
	Date   int64  `json:"date"`
	Type   string `json:"type"`
}

// Go suit les types déclarés dans Windows, qui ne les connaît pas tous.
var typesConnus = map[string]string{".heic": "image/heic", ".heif": "image/heif", ".webp": "image/webp", ".avif": "image/avif", ".mkv": "video/x-matroska", ".mp4": "video/mp4", ".mov": "video/quicktime", ".webm": "video/webm", ".3gp": "video/3gpp", ".avi": "video/x-msvideo",
	".opus": "audio/ogg", ".m4a": "audio/mp4", ".flac": "audio/flac", ".mp3": "audio/mpeg", ".wav": "audio/wav", ".ogg": "audio/ogg", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".gif": "image/gif", ".bmp": "image/bmp", ".pdf": "application/pdf", ".txt": "text/plain", ".md": "text/plain"}

func typeDe(nom string) string {
	ext := strings.ToLower(filepath.Ext(nom))
	t, _, _ := strings.Cut(cmp.Or(typesConnus[ext], mime.TypeByExtension(ext), "application/octet-stream"), ";")
	return t
}

func decrire(chemin string, i fs.FileInfo) element {
	e := element{Chemin: chemin, Nom: i.Name(), Dossier: i.IsDir(), Date: i.ModTime().UnixMilli()}
	if !e.Dossier {
		e.Taille, e.Type = i.Size(), typeDe(e.Nom)
	}
	return e
}

var nomInterdit = regexp.MustCompile(`(?i)^(con|prn|aux|nul|com\d|lpt\d)(\..*)?$`)

// nomSur : un nom venu d'une fenêtre ou du téléphone ne doit pas pouvoir désigner un autre dossier.
func nomSur(nom string) (string, error) {
	nom = strings.TrimRight(strings.Map(func(r rune) rune {
		if unicode.IsControl(r) || strings.ContainsRune(`<>:"/\|?*`, r) {
			return '_'
		}
		return r
	}, strings.TrimSpace(nom)), " .")
	if nom == "" || len(nom) > 240 || nomInterdit.MatchString(nom) {
		return "", errors.New("Ce nom n'est pas possible. Choisis-en un autre.")
	}
	return nom, nil
}

// libre : « photo (2).jpg » si « photo.jpg » est déjà pris.
func libre(dossier, nom string) string {
	ext := filepath.Ext(nom)
	base := strings.TrimSuffix(nom, ext)
	for i := 2; ; i++ {
		c := filepath.Join(dossier, nom)
		if _, err := os.Lstat(c); err != nil {
			return c
		}
		nom = base + " (" + strconv.Itoa(i) + ")" + ext
	}
}

// rangement : les fichiers de ce PC. borne : les seuls dossiers où ces gestes ont le droit d'aller, ou vide pour tout.
type rangement struct{ borne []lieu }

func (d rangement) permis(chemin string) error {
	if !filepath.IsAbs(chemin) {
		return errors.New("chemin invalide")
	}
	if d.borne == nil {
		return nil
	}
	// un raccourci ne doit pas faire sortir de ces dossiers ; un fichier pas encore créé se juge à son dossier
	vrai, err := filepath.EvalSymlinks(chemin)
	if err != nil {
		if vrai, err = filepath.EvalSymlinks(filepath.Dir(chemin)); err != nil {
			return errors.New("Ce dossier n'existe plus.")
		}
	}
	for _, l := range d.borne {
		if racine, err := filepath.EvalSymlinks(l.Chemin); err == nil {
			if r, err := filepath.Rel(racine, vrai); err == nil && filepath.IsLocal(r) {
				return nil
			}
		}
	}
	return errors.New("Ce dossier n'est pas ouvert au téléphone.")
}

func (d rangement) faire(m string, g geste) (any, error) {
	for _, c := range append([]string{g.Chemin, g.Dossier}, g.Chemins...) {
		if c == "" {
			continue
		}
		if err := d.permis(c); err != nil {
			return nil, err
		}
	}
	if m == "renommer" || m == "supprimer" || m == "deplacer" && !g.Garder {
		for _, c := range append([]string{g.Chemin}, g.Chemins...) {
			if c = filepath.Clean(c); filepath.Dir(c) == c && c != "." || slices.ContainsFunc(lieuxPC(), func(l lieu) bool { return strings.EqualFold(filepath.Clean(l.Chemin), c) }) {
				return nil, errors.New("Ce dossier fait partie de Windows : il doit rester à sa place.")
			}
		}
	}
	r, err := d.executer(m, g)
	if err != nil {
		log.Printf("fichiers, %s : %v", m, err)
		switch {
		case errors.Is(err, fs.ErrNotExist):
			err = errors.New("Il n'existe plus à cet endroit.")
		case errors.Is(err, fs.ErrPermission):
			err = errors.New("Windows refuse l'accès, ou une appli s'en sert encore.")
		}
	}
	return r, err
}

func (d rangement) executer(m string, g geste) (any, error) {
	switch m {
	case "racines":
		r := racines{Nom: nomPC(), Lieux: d.borne}
		if r.Lieux == nil {
			r.Lieux = append(lieuxPC(), disquesPC()...)
		}
		if len(r.Lieux) > 0 {
			r.Libre, r.Total = placePC(r.Lieux[0].Chemin)
		}
		return r, nil
	case "infos":
		i, err := os.Stat(g.Chemin)
		if err != nil {
			return nil, err
		}
		return decrire(g.Chemin, i), nil
	case "lister":
		return listerDossier(g.Chemin)
	case "chercher":
		return chercherFichiers(g.Chemin, g.Q)
	case "galerie":
		l := photosPC()
		de := min(max(int(g.De), 0), len(l))
		return l[de:min(de+max(g.N, 1), len(l))], nil
	case "vignette":
		b, err := vignettePC(g.Chemin, min(max(g.Cote, 32), 1024))
		return morceau{B: b, Type: "image/jpeg"}, err
	case "lire":
		f, err := os.Open(g.Chemin)
		if err != nil {
			return nil, err
		}
		defer f.Close()
		i, err := f.Stat()
		if err != nil || i.IsDir() {
			return nil, cmp.Or(err, errors.New("C'est un dossier."))
		}
		b := make([]byte, min(max(g.N, 0), 4<<20))
		n, err := f.ReadAt(b, max(g.De, 0))
		if err == io.EOF {
			err = nil
		}
		return morceau{b[:n], i.Size(), i.ModTime().UnixMilli(), typeDe(g.Chemin)}, err
	case "ecrire":
		return ecrireMorceau(g)
	case "creer":
		nom, err := nomSur(g.Nom)
		if err != nil {
			return nil, err
		}
		c := libre(g.Dossier, nom)
		return element{Chemin: c, Nom: filepath.Base(c), Dossier: true, Date: time.Now().UnixMilli()}, os.Mkdir(c, 0o755)
	case "renommer":
		nom, err := nomSur(g.Nom)
		if err != nil {
			return nil, err
		}
		c := filepath.Join(filepath.Dir(g.Chemin), nom)
		if _, err := os.Lstat(c); err == nil && !strings.EqualFold(c, g.Chemin) {
			return nil, errors.New("Ce nom est déjà pris dans ce dossier.")
		}
		return c, os.Rename(g.Chemin, c)
	case "deplacer":
		for _, c := range g.Chemins {
			if r, err := filepath.Rel(c, g.Dossier); err == nil && filepath.IsLocal(r) {
				return nil, errors.New("Un dossier ne peut pas aller dans lui-même.")
			}
			if !g.Garder && filepath.Dir(c) == filepath.Clean(g.Dossier) {
				continue
			}
			vers := libre(g.Dossier, filepath.Base(c))
			if !g.Garder && os.Rename(c, vers) == nil {
				continue
			}
			if err := copierTout(c, vers); err != nil { // vers un autre disque, déplacer c'est copier puis supprimer
				return nil, err
			}
			if !g.Garder {
				if err := os.RemoveAll(c); err != nil {
					return nil, err
				}
			}
		}
		return true, nil
	case "supprimer":
		return true, jeterPC(g.Chemins)
	}
	return nil, errors.New("geste inconnu")
}

func listerDossier(chemin string) ([]element, error) {
	l, err := os.ReadDir(chemin)
	r := make([]element, 0, len(l))
	for _, x := range l {
		c := filepath.Join(chemin, x.Name())
		i, err := x.Info()
		if err != nil || cachePC(x) || strings.HasPrefix(x.Name(), ".") {
			continue
		}
		if i.Mode()&fs.ModeSymlink != 0 {
			if i, err = os.Stat(c); err != nil {
				continue
			}
		}
		e := decrire(c, i)
		e.Nom = x.Name()
		r = append(r, e)
	}
	if len(r) > 0 {
		err = nil // quelques fichiers illisibles n'empêchent pas de voir les autres
	}
	return r, err
}

// chercherFichiers parcourt ce dossier et ceux qu'il contient, trois secondes au plus.
func chercherFichiers(racine, q string) ([]element, error) {
	q = sansAccent(strings.TrimSpace(q))
	r, fin := []element{}, time.Now().Add(3*time.Second)
	if q == "" {
		return r, nil
	}
	filepath.WalkDir(racine, func(c string, x fs.DirEntry, err error) error {
		if time.Now().After(fin) || len(r) >= 300 {
			return filepath.SkipAll
		}
		if err != nil || c == racine {
			return nil
		}
		if strings.HasPrefix(x.Name(), ".") || cachePC(x) || x.IsDir() && (x.Name() == "AppData" || x.Name() == "node_modules") {
			if x.IsDir() {
				return filepath.SkipDir
			}
			return nil
		}
		if strings.Contains(sansAccent(x.Name()), q) {
			if i, err := x.Info(); err == nil {
				r = append(r, decrire(c, i))
			}
		}
		return nil
	})
	return r, nil
}

var accents = strings.NewReplacer("à", "a", "â", "a", "ä", "a", "ç", "c", "é", "e", "è", "e", "ê", "e", "ë", "e", "î", "i", "ï", "i", "ô", "o", "ö", "o", "ù", "u", "û", "u", "ü", "u", "ÿ", "y", "œ", "oe")

func sansAccent(s string) string { return accents.Replace(strings.ToLower(s)) }

var photos struct {
	sync.Mutex
	l  []element
	vu time.Time
}

// photosPC : les photos et les vidéos des dossiers Images et Vidéos, de la plus récente à la plus ancienne.
func photosPC() []element {
	photos.Lock()
	defer photos.Unlock()
	if time.Since(photos.vu) < 20*time.Second {
		return photos.l
	}
	l := []element{}
	for _, r := range lieuxPC() {
		if r.Genre != "images" && r.Genre != "videos" {
			continue
		}
		filepath.WalkDir(r.Chemin, func(c string, x fs.DirEntry, err error) error {
			if err != nil {
				return nil
			}
			if strings.HasPrefix(x.Name(), ".") || cachePC(x) {
				if x.IsDir() && c != r.Chemin {
					return filepath.SkipDir
				}
				return nil
			}
			t := typeDe(x.Name())
			if x.IsDir() || !strings.HasPrefix(t, "image/") && !strings.HasPrefix(t, "video/") || t == "image/svg+xml" || t == "image/x-icon" {
				return nil
			}
			if i, err := x.Info(); err == nil {
				e := decrire(c, i)
				e.Album = filepath.Base(filepath.Dir(c))
				l = append(l, e)
			}
			return nil
		})
	}
	slices.SortFunc(l, func(a, b element) int {
		return cmp.Or(cmp.Compare(b.Date, a.Date), strings.Compare(a.Chemin, b.Chemin))
	})
	photos.l, photos.vu = l, time.Now()
	return l
}

func oublierPhotos() {
	photos.Lock()
	photos.vu = time.Time{}
	photos.Unlock()
}

var idArrivee = regexp.MustCompile(`^[0-9a-f]{8,32}$`)

// ecrireMorceau : un fichier arrive en plusieurs fois, sous un nom provisoire. Il ne prend le sien qu'une fois entier.
func ecrireMorceau(g geste) (any, error) {
	nom, err := nomSur(g.Nom)
	if err != nil || !idArrivee.MatchString(g.ID) || g.De < 0 {
		return nil, cmp.Or(err, errors.New("morceau invalide"))
	}
	provisoire := filepath.Join(g.Dossier, "."+g.ID+".echo")
	drapeaux := os.O_WRONLY
	if g.De == 0 {
		drapeaux |= os.O_CREATE | os.O_TRUNC
	}
	f, err := os.OpenFile(provisoire, drapeaux, 0o644)
	if err != nil {
		return nil, err
	}
	_, err = f.WriteAt(g.B, g.De)
	if e := f.Close(); err == nil {
		err = e
	}
	if err != nil {
		os.Remove(provisoire)
		return nil, err
	}
	if !g.Fin {
		return "", nil
	}
	c := libre(g.Dossier, nom)
	if err := os.Rename(provisoire, c); err != nil {
		return nil, err
	}
	if g.Date > 0 {
		os.Chtimes(c, time.Time{}, time.UnixMilli(g.Date))
	}
	oublierPhotos()
	return c, nil
}

func copierTout(de, vers string) error {
	i, err := os.Stat(de)
	if err != nil {
		return err
	}
	if i.IsDir() {
		l, err := os.ReadDir(de)
		if err == nil {
			err = os.MkdirAll(vers, 0o755)
		}
		for _, x := range l {
			if err == nil {
				err = copierTout(filepath.Join(de, x.Name()), filepath.Join(vers, x.Name()))
			}
		}
		return err
	}
	a, err := os.Open(de)
	if err != nil {
		return err
	}
	defer a.Close()
	b, err := os.Create(vers)
	if err != nil {
		return err
	}
	_, err = io.Copy(b, a)
	if e := b.Close(); err == nil {
		err = e
	}
	if err != nil {
		os.Remove(vers)
		return err
	}
	return os.Chtimes(vers, time.Time{}, i.ModTime())
}

// reduireImage : une vignette quand Windows n'en donne pas.
func reduireImage(chemin string, cote int) ([]byte, error) {
	f, err := os.Open(chemin)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	im, _, err := image.Decode(f)
	if err != nil {
		return nil, err
	}
	b := im.Bounds()
	k := max(1, float64(max(b.Dx(), b.Dy()))/float64(cote))
	r := image.NewRGBA(image.Rect(0, 0, max(1, int(float64(b.Dx())/k)), max(1, int(float64(b.Dy())/k))))
	for y := range r.Rect.Dy() {
		for x := range r.Rect.Dx() {
			r.Set(x, y, im.At(b.Min.X+int(float64(x)*k), b.Min.Y+int(float64(y)*k)))
		}
	}
	return enJpeg(r)
}

func enJpeg(im image.Image) ([]byte, error) {
	var b bytes.Buffer
	err := jpeg.Encode(&b, im, &jpeg.Options{Quality: 84})
	return b.Bytes(), err
}

// fichiers fait un geste sur l'un des deux appareils, à la demande d'une de nos fenêtres.
func (n *noyau) fichiers(ctx context.Context, ou, m string, g geste) (json.RawMessage, error) {
	if ou == "tel" {
		p, err := json.Marshal(g)
		if err != nil {
			return nil, err
		}
		return n.appeler(ctx, "fichiers."+m, p)
	}
	r, err := rangement{}.faire(m, g)
	if err != nil {
		return nil, err
	}
	return json.Marshal(r)
}

// demandeDuTelephone : le téléphone veut voir ou changer quelque chose sur ce PC. Il n'a accès qu'aux dossiers de l'utilisateur, et seulement si celui-ci l'a permis dans Fichiers, sur ce PC.
func (n *noyau) demandeDuTelephone(ctx context.Context, b json.RawMessage) {
	var d struct {
		N int64
		M string
		P json.RawMessage
	}
	if json.Unmarshal(b, &d) != nil {
		return
	}
	n.mu.Lock()
	ouvert := n.cfg.Ouvert
	n.mu.Unlock()
	rep := map[string]any{"n": d.N}
	var r any
	err := errors.New("Sur ton PC, ouvre Fichiers et active « Ouvrir ce PC au téléphone ».")
	var t transfert
	switch {
	case d.M == "annuler":
		var a struct{ ID string }
		if err = json.Unmarshal(d.P, &a); err == nil {
			n.annuler(a.ID)
			r = true
		}
	case d.M == "transferer":
		// envoyer un fichier dans les téléchargements ne montre rien de ce PC : c'est toujours permis
		if json.Unmarshal(d.P, &t) == nil && (ouvert || t.De == "tel" && t.Dossier == "") {
			var a *avance
			a, err = n.transferer(ctx, t, rangement{lieuxPC()})
			if r = a; err == nil && t.De == "tel" {
				n.annoncerArrivee(a)
			}
		}
	case ouvert:
		var g geste
		if err = json.Unmarshal(d.P, &g); err == nil {
			r, err = rangement{lieuxPC()}.faire(d.M, g)
		}
	}
	if err != nil {
		rep["e"] = err.Error()
	} else {
		rep["r"] = r
	}
	p, err := json.Marshal(rep)
	if err != nil {
		return
	}
	if _, err := n.appeler(ctx, "reponse", p); err != nil {
		log.Print("réponse au téléphone : ", err)
	}
}
