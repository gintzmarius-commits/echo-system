package main

import (
	"context"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
)

// transfert : des fichiers et des dossiers qui passent d'un appareil à l'autre. Le noyau les lit d'un côté et les écrit de l'autre, morceau par morceau.
type transfert struct {
	De      string   `json:"de"` // pc ou tel
	Vers    string   `json:"vers"`
	Chemins []string `json:"chemins"`
	Dossier string   `json:"dossier"` // vide : les téléchargements
}

// avance : où en est un transfert, pour les fenêtres et pour le téléphone.
type avance struct {
	ID     string `json:"id"`
	De     string `json:"de"`
	Vers   string `json:"vers"`
	Nom    string `json:"nom"`
	N      int    `json:"n"` // le nombre de fichiers
	Fait   int64  `json:"fait"`
	Total  int64  `json:"total"`
	Fini   bool   `json:"fini"`
	Erreur string `json:"erreur,omitempty"`
	Chemin string `json:"chemin,omitempty"` // le premier arrivé
}

type appareil func(ctx context.Context, m string, g geste) (json.RawMessage, error)

func (n *noyau) appareils(ici rangement) map[string]appareil {
	return map[string]appareil{
		"tel": func(ctx context.Context, m string, g geste) (json.RawMessage, error) {
			return n.fichiers(ctx, "tel", m, g)
		},
		"pc": func(_ context.Context, m string, g geste) (json.RawMessage, error) {
			r, err := ici.faire(m, g)
			if err != nil {
				return nil, err
			}
			return json.Marshal(r)
		},
	}
}

func demanderA[T any](ctx context.Context, a appareil, m string, g geste) (r T, err error) {
	b, err := a(ctx, m, g)
	if err == nil {
		err = json.Unmarshal(b, &r)
	}
	return r, err
}

// grandeur : ce qui passe en une fois. Le Bluetooth va cent fois moins vite que le Wi-Fi.
func (n *noyau) grandeur() int {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.voies[wifi] == nil {
		return 96 << 10
	}
	return 1 << 20
}

func base(chemin string) string { return path.Base(strings.ReplaceAll(chemin, `\`, "/")) }

type aCopier struct {
	element
	dossier string // où le mettre
}

// inventaire liste ce qu'il y a à copier et recrée les dossiers de l'autre côté.
func inventaire(ctx context.Context, de, vers appareil, chemins []string, dossier string, profondeur int) (l []aCopier, err error) {
	if profondeur > 30 {
		return nil, errors.New("Ces dossiers sont trop imbriqués.")
	}
	for _, c := range chemins {
		e, err := demanderA[element](ctx, de, "infos", geste{Chemin: c})
		if err != nil {
			return nil, err
		}
		if !e.Dossier {
			l = append(l, aCopier{e, dossier})
			continue
		}
		dedans, err := demanderA[[]element](ctx, de, "lister", geste{Chemin: c})
		if err != nil {
			return nil, err
		}
		neuf, err := demanderA[element](ctx, vers, "creer", geste{Dossier: dossier, Nom: base(c)})
		if err != nil {
			return nil, err
		}
		var sous []string
		for _, x := range dedans {
			if x.Dossier {
				sous = append(sous, x.Chemin)
			} else {
				l = append(l, aCopier{x, neuf.Chemin})
			}
		}
		plus, err := inventaire(ctx, de, vers, sous, neuf.Chemin, profondeur+1)
		if err != nil {
			return nil, err
		}
		l = append(l, plus...)
	}
	return l, nil
}

func (n *noyau) transferer(ctx context.Context, t transfert, ici rangement) (*avance, error) {
	a := n.appareils(ici)
	de, vers := a[t.De], a[t.Vers]
	if de == nil || vers == nil || t.De == t.Vers || len(t.Chemins) == 0 {
		return nil, errors.New("transfert invalide")
	}
	av := &avance{ID: hex.EncodeToString(alea(6)), De: t.De, Vers: t.Vers, Nom: base(t.Chemins[0]), N: len(t.Chemins)}
	ctx, stop := context.WithCancel(ctx)
	defer stop()
	n.mu.Lock()
	n.transferts[av.ID] = stop
	n.mu.Unlock()
	defer func() {
		n.mu.Lock()
		delete(n.transferts, av.ID)
		n.mu.Unlock()
	}()
	// le téléphone apprend les nouvelles dans l'ordre : la dernière doit rester la dernière
	nouvelles := make(chan json.RawMessage, 8)
	defer close(nouvelles)
	go func() {
		for p := range nouvelles {
			n.appeler(context.Background(), "transfert", p)
		}
	}()
	var dit time.Time
	dire := func(force bool) {
		if !force && time.Since(dit) < 200*time.Millisecond {
			return
		}
		dit = time.Now()
		n.diffuser("transfert", av)
		if p, err := json.Marshal(av); err == nil {
			if av.Fini {
				nouvelles <- p
				return
			}
			select {
			case nouvelles <- p:
			default: // il n'arrive pas à suivre : une prochaine lui dira tout
			}
		}
	}
	err := func() error {
		dire(true)
		if t.Dossier == "" {
			r, err := demanderA[racines](ctx, vers, "racines", geste{})
			if err != nil {
				return err
			}
			for _, l := range r.Lieux {
				if l.Genre == "telechargements" {
					t.Dossier = l.Chemin
				}
			}
		}
		l, err := inventaire(ctx, de, vers, t.Chemins, t.Dossier, 0)
		if err != nil {
			return err
		}
		av.N = len(l)
		for _, x := range l {
			av.Total += x.Taille
		}
		for _, x := range l {
			av.Nom = x.Nom
			dire(true)
			c, err := passer(ctx, de, vers, x, n.grandeur, func(k int64) { av.Fait += k; dire(false) })
			if err != nil {
				return err
			}
			if av.Chemin == "" {
				av.Chemin = c
			}
		}
		return nil
	}()
	av.Fini = true
	if err != nil {
		av.Erreur = err.Error()
		if ctx.Err() != nil {
			av.Erreur = "Annulé"
		}
	}
	dire(true)
	return av, err
}

func passer(ctx context.Context, de, vers appareil, x aCopier, grandeur func() int, avance func(int64)) (string, error) {
	id := hex.EncodeToString(alea(8))
	for pos := int64(0); ; {
		if err := ctx.Err(); err != nil {
			return "", err
		}
		m, err := demanderA[morceau](ctx, de, "lire", geste{Chemin: x.Chemin, De: pos, N: grandeur()})
		if err != nil {
			return "", err
		}
		fin := pos+int64(len(m.B)) >= m.Taille
		if len(m.B) == 0 && !fin {
			return "", errors.New("Ce fichier a changé pendant la copie. Recommence.")
		}
		c, err := demanderA[string](ctx, vers, "ecrire", geste{Dossier: x.dossier, Nom: x.Nom, ID: id, De: pos, B: m.B, Fin: fin, Date: x.Date})
		if err != nil {
			return "", err
		}
		pos += int64(len(m.B))
		avance(int64(len(m.B)))
		if fin {
			return c, nil
		}
	}
}

// distant lit un fichier du téléphone comme s'il était ici : une vidéo se regarde sans être copiée, et on peut y avancer.
type distant struct {
	ctx    context.Context
	de     appareil
	chemin string
	n      int
	taille int64
	pos    int64
	debut  int64 // où commence ce qu'on a déjà
	b      []byte
}

func (d *distant) Read(p []byte) (int, error) {
	if d.pos >= d.taille {
		return 0, io.EOF
	}
	if d.pos < d.debut || d.pos >= d.debut+int64(len(d.b)) {
		m, err := demanderA[morceau](d.ctx, d.de, "lire", geste{Chemin: d.chemin, De: d.pos, N: d.n})
		if err != nil {
			return 0, err
		}
		if len(m.B) == 0 {
			return 0, io.ErrUnexpectedEOF
		}
		d.b, d.debut = m.B, d.pos
	}
	k := copy(p, d.b[d.pos-d.debut:])
	d.pos += int64(k)
	return k, nil
}

func (d *distant) Seek(o int64, w int) (int64, error) {
	switch w {
	case io.SeekCurrent:
		o += d.pos
	case io.SeekEnd:
		o += d.taille
	}
	if o < 0 {
		return 0, errors.New("position invalide")
	}
	d.pos = o
	return o, nil
}

// servirFichier : seuls les images, les sons et les vidéos s'affichent dans nos fenêtres. Le reste ne peut que s'enregistrer : une page web n'y serait pas à sa place.
func (n *noyau) servirFichier(w http.ResponseWriter, r *http.Request) {
	de, chemin := n.appareils(rangement{})[r.PathValue("ou")], r.URL.Query().Get("chemin")
	if de == nil {
		http.Error(w, "requête invalide", http.StatusBadRequest)
		return
	}
	m, err := demanderA[element](r.Context(), de, "infos", geste{Chemin: chemin})
	if err != nil {
		http.Error(w, err.Error(), http.StatusNotFound)
		return
	}
	if typesImage.MatchString(m.Type) || typesMedia.MatchString(m.Type) || m.Type == "image/avif" {
		w.Header().Set("Content-Type", m.Type)
	} else {
		w.Header().Set("Content-Type", "application/octet-stream")
	}
	if !strings.HasPrefix(w.Header().Get("Content-Type"), "image/") && !typesMedia.MatchString(m.Type) || r.URL.Query().Has("enregistrer") {
		w.Header().Set("Content-Disposition", dispositionDe(base(chemin)))
	}
	w.Header().Set("Cache-Control", "private, max-age=600")
	http.ServeContent(w, r, "", time.UnixMilli(m.Date), &distant{ctx: r.Context(), de: de, chemin: chemin, n: n.grandeur(), taille: m.Taille})
}

// deposer reçoit un fichier d'une de nos fenêtres et le range sur l'appareil où on l'a lâché.
func (n *noyau) deposer(r *http.Request) (string, error) {
	vers, q := n.appareils(rangement{})[r.PathValue("ou")], r.URL.Query()
	if vers == nil {
		return "", errors.New("requête invalide")
	}
	date, _ := strconv.ParseInt(q.Get("date"), 10, 64)
	id, b := hex.EncodeToString(alea(8)), make([]byte, n.grandeur())
	for pos := int64(0); ; {
		k, err := io.ReadFull(r.Body, b)
		fin := err == io.EOF || err == io.ErrUnexpectedEOF
		if err != nil && !fin {
			return "", err
		}
		c, err := demanderA[string](r.Context(), vers, "ecrire", geste{Dossier: q.Get("dossier"), Nom: q.Get("nom"), ID: id, De: pos, B: b[:k], Fin: fin, Date: date})
		if err != nil || fin {
			return c, err
		}
		pos += int64(k)
	}
}

func (n *noyau) annuler(id string) {
	n.mu.Lock()
	defer n.mu.Unlock()
	if stop := n.transferts[id]; stop != nil {
		stop()
	}
}

// annoncerArrivee : des fichiers envoyés depuis le téléphone sont là. La goutte de verre ouvre leur dossier.
func (n *noyau) annoncerArrivee(a *avance) {
	n.mu.Lock()
	notifier := n.notifier
	n.mu.Unlock()
	if notifier == nil || a.Chemin == "" {
		return
	}
	m := avis{Nom: a.Nom, Texte: "Arrivé de ton téléphone", appli: "fichiers:" + filepath.Dir(a.Chemin)}
	if a.N > 1 {
		m.Nom = strconv.Itoa(a.N) + " fichiers"
		m.Texte = "Arrivés de ton téléphone"
	}
	m.image, _ = vignettePC(a.Chemin, 256)
	notifier(m)
}

// Ouvrir un programme venu du téléphone d'un double clic, comme un document, serait trop facile à piéger.
var programmes = regexp.MustCompile(`(?i)\.(exe|msi|msix|appx|bat|cmd|com|scr|pif|ps1|psm1|vbs?|vbe|jse?|wsf|wsh|hta|lnk|url|reg|cpl|jar|iso|img|vhdx?)$`)

// apporter copie un fichier du téléphone dans un dossier à nous, le temps de l'ouvrir avec une appli de ce PC.
func (n *noyau) apporter(ctx context.Context, chemin string) (string, error) {
	if programmes.MatchString(chemin) {
		return "", errors.New("Un programme ne s'ouvre pas depuis le téléphone. Copie-le d'abord sur ce PC si tu lui fais confiance.")
	}
	d := filepath.Join(dossier(), "ouverts")
	if l, err := os.ReadDir(d); err == nil {
		for _, x := range l {
			if i, err := x.Info(); err == nil && time.Since(i.ModTime()) > 24*time.Hour {
				os.RemoveAll(filepath.Join(d, x.Name()))
			}
		}
	}
	d = filepath.Join(d, hex.EncodeToString(alea(6)))
	if err := os.MkdirAll(d, 0o700); err != nil {
		return "", err
	}
	a := n.appareils(rangement{})
	return passer(ctx, a["tel"], a["pc"], aCopier{element{Chemin: chemin, Nom: base(chemin)}, d}, n.grandeur, func(int64) {})
}
