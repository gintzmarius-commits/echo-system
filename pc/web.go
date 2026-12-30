package main

import (
	"bytes"
	"context"
	"embed"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"mime"
	"net/http"
	"net/url"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"

	"echo-maps/commun"
	qrcode "github.com/skip2/go-qrcode"
)

//go:embed ui
var ui embed.FS

const lienAPK = "https://github.com/gintzmarius-commits/echo-system/releases/latest/download/Echo-system.apk"

var (
	typesImage = regexp.MustCompile(`^image/(jpeg|jpg|png|gif|webp|bmp)$`)
	typesMedia = regexp.MustCompile(`^((audio|video)/[a-z0-9.+-]+|application/ogg)$`)
	lienSur    = regexp.MustCompile(`^(https?://|mailto:)[^\s"<>]+$`)
	numeroSur  = regexp.MustCompile(`^[+\d\s().*#-]{0,40}$`)
)

var repondreJSON = commun.RepondreJSON

type media struct {
	id, typ string
	b       []byte
}

func imageQR(texte string) (string, error) {
	b, err := qrcode.Encode(texte, qrcode.Medium, 640)
	return "data:image/png;base64," + base64.StdEncoding.EncodeToString(b), err
}

func (n *noyau) web() http.Handler {
	mux := http.NewServeMux()
	mux.Handle("GET /", http.FileServerFS(commun.Pages(ui)))

	mux.HandleFunc("GET /api/etat", func(w http.ResponseWriter, r *http.Request) { repondreJSON(w, n.etat(), nil) })

	mux.HandleFunc("GET /api/evenements", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/event-stream")
		ch := make(chan []byte, 32)
		n.mu.Lock()
		n.abonnes[ch] = true
		if r.URL.Query().Get("app") == "navigateur" {
			n.fenetresNav++
		}
		n.mu.Unlock()
		defer func() {
			n.mu.Lock()
			delete(n.abonnes, ch)
			if r.URL.Query().Get("app") == "navigateur" {
				n.fenetresNav--
			}
			if r.URL.Query().Get("app") == "messages" {
				n.lecture = false
			}
			n.mu.Unlock()
		}()
		e, _ := json.Marshal(map[string]any{"ev": "etat", "p": n.etat()})
		fmt.Fprintf(w, "data: %s\n\n", e)
		w.(http.Flusher).Flush()
		for {
			select {
			case <-r.Context().Done():
				return
			case b := <-ch:
				fmt.Fprintf(w, "data: %s\n\n", b)
			case <-time.After(20 * time.Second):
				fmt.Fprint(w, ":\n\n")
			}
			w.(http.Flusher).Flush()
		}
	})

	mux.HandleFunc("POST /api/associer", func(w http.ResponseWriter, r *http.Request) {
		io.Copy(io.Discard, r.Body) // sinon Windows coupe parfois la réponse d'une connexion qui se ferme
		code, err := n.associer()
		if err != nil {
			repondreJSON(w, nil, err)
			return
		}
		img, err := imageQR(code)
		apk, err2 := imageQR(lienAPK)
		if err == nil {
			err = err2
		}
		repondreJSON(w, map[string]any{"code": code, "qr": img, "apk": apk, "secondes": int(dureeQR.Seconds())}, err)
	})

	mux.HandleFunc("POST /api/oublier", func(w http.ResponseWriter, r *http.Request) { repondreJSON(w, true, n.oublier()) })

	mux.HandleFunc("POST /api/lecture", func(w http.ResponseWriter, r *http.Request) {
		var actif bool
		err := json.NewDecoder(r.Body).Decode(&actif)
		n.mu.Lock()
		n.lecture = actif
		n.mu.Unlock()
		repondreJSON(w, true, err)
	})

	// Ouvre une autre fenêtre de la suite, ou la remet devant. num : à qui écrire.
	mux.HandleFunc("POST /api/ouvrir", func(w http.ResponseWriter, r *http.Request) {
		var p struct{ App, Num, Chemin string }
		err := json.NewDecoder(r.Body).Decode(&p)
		if err == nil && p.App == "maps" {
			repondreJSON(w, true, ouvrirMaps())
			return
		}
		if err != nil || titres[p.App] == "" || !numeroSur.MatchString(p.Num) {
			http.Error(w, "requête invalide", http.StatusBadRequest)
			return
		}
		if p.Num != "" {
			n.diffuser("ecrire", p.Num) // si Messages est déjà ouvert
		}
		if p.Chemin != "" && p.App == "fichiers" {
			n.diffuser("montrer", p.Chemin)
			err = lancer(p.App, "--chemin", p.Chemin)
		} else {
			err = lancer(p.App, "--num", p.Num)
		}
		if err != nil {
			log.Print("ouverture : ", err)
			err = fmt.Errorf("%s ne s'ouvre pas. Réinstalle Echo-system.", titres[p.App])
		}
		repondreJSON(w, true, err)
	})

	mux.HandleFunc("POST /api/casque", func(w http.ResponseWriter, r *http.Request) {
		var d demandeCasque
		err := json.NewDecoder(r.Body).Decode(&d)
		if err == nil {
			err = n.demanderCasque(d.Adresse, d.Faire)
		}
		repondreJSON(w, true, err)
	})

	mux.HandleFunc("POST /api/notifs", func(w http.ResponseWriter, r *http.Request) {
		var oui bool
		err := json.NewDecoder(r.Body).Decode(&oui)
		if err == nil {
			err = n.mettreEnVerre(oui)
		}
		repondreJSON(w, true, err)
	})

	n.routesNavigation(mux)
	// Fichiers et Galerie : le même geste pour les deux appareils (fichiers.go).
	mux.HandleFunc("POST /api/fichiers/{ou}/{m}", func(w http.ResponseWriter, r *http.Request) {
		var g geste
		if json.NewDecoder(http.MaxBytesReader(w, r.Body, 4<<20)).Decode(&g) != nil {
			http.Error(w, "requête invalide", http.StatusBadRequest)
			return
		}
		res, err := n.fichiers(r.Context(), r.PathValue("ou"), r.PathValue("m"), g)
		repondreJSON(w, res, err)
	})
	mux.HandleFunc("GET /api/fichier/{ou}", n.servirFichier)
	mux.HandleFunc("GET /api/vignette/{ou}", func(w http.ResponseWriter, r *http.Request) {
		cote, _ := strconv.Atoi(r.URL.Query().Get("cote"))
		de := n.appareils(rangement{})[r.PathValue("ou")]
		if de == nil {
			http.Error(w, "requête invalide", http.StatusBadRequest)
			return
		}
		m, err := demanderA[morceau](r.Context(), de, "vignette", geste{Chemin: r.URL.Query().Get("chemin"), Cote: cote})
		if err != nil || len(m.B) == 0 {
			http.Error(w, "pas de vignette", http.StatusNotFound)
			return
		}
		w.Header().Set("Content-Type", "image/jpeg")
		w.Header().Set("Cache-Control", "private, max-age=3600")
		w.Write(m.B)
	})
	mux.HandleFunc("POST /api/transferer", func(w http.ResponseWriter, r *http.Request) {
		var t transfert
		err := json.NewDecoder(r.Body).Decode(&t)
		var a *avance
		if err == nil {
			a, err = n.transferer(context.WithoutCancel(r.Context()), t, rangement{}) // il continue si on ferme la fenêtre
		}
		repondreJSON(w, a, err)
	})
	mux.HandleFunc("POST /api/annuler", func(w http.ResponseWriter, r *http.Request) {
		var id string
		err := json.NewDecoder(r.Body).Decode(&id)
		n.annuler(id)
		repondreJSON(w, true, err)
	})
	// Un fichier lâché dans la fenêtre depuis le bureau de Windows.
	mux.HandleFunc("POST /api/deposer/{ou}", func(w http.ResponseWriter, r *http.Request) {
		c, err := n.deposer(r)
		repondreJSON(w, c, err)
	})
	mux.HandleFunc("POST /api/ouvrir-fichier", func(w http.ResponseWriter, r *http.Request) {
		var p struct{ Ou, Chemin string }
		err := json.NewDecoder(r.Body).Decode(&p)
		if err == nil && p.Ou == "tel" {
			p.Chemin, err = n.apporter(r.Context(), p.Chemin)
		}
		if err == nil && !filepath.IsAbs(p.Chemin) {
			err = errors.New("chemin invalide")
		}
		if err == nil {
			err = ouvrirFichierPC(p.Chemin)
		}
		repondreJSON(w, true, err)
	})
	mux.HandleFunc("POST /api/ouvert", func(w http.ResponseWriter, r *http.Request) {
		var oui bool
		err := json.NewDecoder(r.Body).Decode(&oui)
		if err == nil {
			n.mu.Lock()
			n.cfg.Ouvert = oui
			err = n.sauver()
			n.mu.Unlock()
			n.diffuser("etat", n.etat())
		}
		repondreJSON(w, true, err)
	})

	mux.HandleFunc("POST /api/bluetooth", func(w http.ResponseWriter, r *http.Request) {
		repondreJSON(w, true, commun.OuvrirLien("ms-settings:bluetooth"))
	})

	// Un lien reçu dans un message s'ouvre dans le navigateur, jamais dans nos fenêtres.
	mux.HandleFunc("POST /api/naviguer", func(w http.ResponseWriter, r *http.Request) {
		var lien string
		if json.NewDecoder(r.Body).Decode(&lien) != nil || !lienSur.MatchString(lien) {
			http.Error(w, "lien refusé", http.StatusBadRequest)
			return
		}
		repondreJSON(w, true, commun.OuvrirLien(lien))
	})

	// Les fenêtres parlent directement au téléphone, le noyau ne garde aucun message.
	mux.HandleFunc("POST /api/tel/{m}", func(w http.ResponseWriter, r *http.Request) {
		p, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 30<<20)) // les pièces jointes : 20 Mo au plus, un tiers de plus en base64
		if err != nil || !json.Valid(p) {
			http.Error(w, "requête invalide", http.StatusBadRequest)
			return
		}
		res, err := n.appeler(r.Context(), r.PathValue("m"), p)
		repondreJSON(w, res, err)
	})

	piece := func(w http.ResponseWriter, r *http.Request) (typ string, b []byte, ok bool) {
		p, _ := json.Marshal(map[string]any{"id": r.PathValue("id"), "entier": strings.HasPrefix(r.URL.Path, "/api/piece/")})
		res, err := n.appeler(r.Context(), "image", p)
		var x struct {
			Type string `json:"type"`
			B    []byte `json:"b"`
		}
		if err != nil || json.Unmarshal(res, &x) != nil {
			http.Error(w, "pièce jointe indisponible", http.StatusBadGateway)
			return "", nil, false
		}
		return x.Type, x.B, true
	}
	mux.HandleFunc("GET /api/image/{id}", func(w http.ResponseWriter, r *http.Request) {
		typ, b, ok := piece(w, r)
		if !ok {
			return
		}
		if !typesImage.MatchString(typ) {
			http.Error(w, "ce n'est pas une image", http.StatusUnsupportedMediaType)
			return
		}
		w.Header().Set("Content-Type", typ)
		w.Header().Set("Cache-Control", "private, max-age=600")
		w.Write(b)
	})
	// Un son ou une vidéo se lit dans la fenêtre. Le lecteur les demande par petits bouts : on garde les derniers.
	var garde struct {
		sync.Mutex
		l []media
	}
	mux.HandleFunc("GET /api/media/{id}", func(w http.ResponseWriter, r *http.Request) {
		id := r.PathValue("id")
		garde.Lock()
		i := slices.IndexFunc(garde.l, func(m media) bool { return m.id == id })
		var m media
		if i >= 0 {
			m = garde.l[i]
		}
		garde.Unlock()
		if i < 0 {
			typ, b, ok := piece(w, r)
			if !ok {
				return
			}
			if !typesMedia.MatchString(typ) {
				http.Error(w, "ce n'est ni un son ni une vidéo", http.StatusUnsupportedMediaType)
				return
			}
			m = media{id, typ, b}
			garde.Lock()
			garde.l = append(garde.l, m)
			if len(garde.l) > 6 {
				garde.l = garde.l[1:]
			}
			garde.Unlock()
		}
		w.Header().Set("Content-Type", m.typ)
		w.Header().Set("Cache-Control", "private, max-age=600")
		http.ServeContent(w, r, "", time.Time{}, bytes.NewReader(m.b))
	})
	// Toute autre pièce s'enregistre, elle ne s'affiche jamais telle quelle dans nos fenêtres.
	mux.HandleFunc("GET /api/piece/{id}", func(w http.ResponseWriter, r *http.Request) {
		if _, b, ok := piece(w, r); ok {
			w.Header().Set("Content-Type", "application/octet-stream")
			w.Header().Set("Content-Disposition", dispositionDe(path.Base(r.URL.Query().Get("nom"))))
			w.Write(b)
		}
	})

	return commun.Proteger("127.0.0.1:"+portLocal, n.cfg.Jeton, "", premierePage, mux)
}

func dispositionDe(nom string) string {
	return mime.FormatMediaType("attachment", map[string]string{"filename": nom})
}

func (n *noyau) appeler(ctx context.Context, m string, p json.RawMessage) (json.RawMessage, error) {
	n.mu.Lock()
	s := n.session(m == "image" || len(p) > 20_000 || m == "fichiers.lire" || m == "fichiers.galerie" || m == "fichiers.vignette")
	n.mu.Unlock()
	if s == nil {
		return nil, errHorsLigne
	}
	ctx, stop := context.WithTimeout(ctx, 6*time.Minute) // un MMS peut prendre 5 minutes
	defer stop()
	return s.appeler(ctx, m, p)
}

// premierePage : celle de l'appli qui ouvre sa fenêtre.
func premierePage(q url.Values) string {
	if app := q.Get("app"); app != "echo-system" && titres[app] != "" {
		return "/" + app + ".html?" + url.Values{"fil": q["fil"], "num": q["num"], "chemin": q["chemin"]}.Encode()
	}
	return "/"
}
