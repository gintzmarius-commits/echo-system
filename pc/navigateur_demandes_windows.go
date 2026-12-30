package main

import (
	"cmp"
	"encoding/json"
	"log"
	"math"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"syscall"
	"time"
	"unsafe"

	"golang.org/x/sys/windows"
)

// Tout ce qu'Edge montrerait dans ses propres fenêtres : les questions des pages, les autorisations, les téléchargements, le clic droit, la recherche dans la page.
// Navigateur le montre lui-même. Restent à Edge : l'aperçu avant impression, et « Enregistrer le mot de passe ? », que WebView2 ne laisse pas remplacer.

const (
	idVue4       = "20D02D59-6DF2-42DC-BD06-F98A694B1302"
	idVue10      = "B1690564-6F5A-4983-8E48-31D1143FECDB"
	idVue11      = "0BE78E56-C193-4051-B943-23B460C08BDB"
	idVue16      = "0EB34DC9-9F91-41E1-8639-95CD5943906B"
	idVue18      = "7A626017-28BE-49B2-B865-3BA2B3522D90"
	idVue28      = "62E50381-5BF5-51A8-AAE0-F20A3A9C8A90"
	idEnv15      = "2AC5EBFB-E654-5961-A667-7971885C7B27"
	idProfil2    = "FA740D4B-5EAE-4344-A8AD-74BE31925397"
	idProfil7    = "7B4C7906-A1AA-4CB4-B723-DB09F813D541"
	idAutorise3  = "E61670BC-3DCE-4177-86D2-C629AE3CB6AC"
	idOptions    = "2FDE08A8-1E9A-4766-8C05-95A9CEB9D1C5"
	idOptions6   = "57D29CC3-C84F-42A0-B0E2-EFFBD5E179DE"
	pasInterface = 0x80004002 // E_NOINTERFACE
)

func guid(s string) windows.GUID { g, _ := windows.GUIDFromString("{" + s + "}"); return g }

/* ---- Les réglages du moteur : un objet COM à deux visages, pour autoriser les extensions */

type visage struct{ methodes *[11]uintptr }

var reglagesMoteur struct{ base, extensions visage }

func optionsMoteur() uintptr {
	r := &reglagesMoteur
	memoire := func(s string) uintptr { // WebView2 rendra cette mémoire lui-même
		u, _ := windows.UTF16FromString(s)
		p, _, _ := windows.NewLazySystemDLL("ole32.dll").NewProc("CoTaskMemAlloc").Call(uintptr(len(u) * 2))
		if p != 0 {
			copy(unsafe.Slice(*(**uint16)(unsafe.Pointer(&p)), len(u)), u)
		}
		return p
	}
	base, six, inconnu := guid(idOptions), guid(idOptions6), windows.GUID{Data4: [8]byte{0xc0, 0, 0, 0, 0, 0, 0, 0x46}}
	demander := windows.NewCallback(func(_ uintptr, id *windows.GUID, o *uintptr) uintptr {
		switch *id {
		case base, inconnu:
			*o = uintptr(unsafe.Pointer(&r.base))
		case six:
			*o = uintptr(unsafe.Pointer(&r.extensions))
		default:
			*o = 0
			return pasInterface
		}
		return 0
	})
	tenir := windows.NewCallback(func(uintptr) uintptr { return 1 }) // il vit autant que le programme
	texte := func(s string) uintptr {
		return windows.NewCallback(func(_ uintptr, o *uintptr) uintptr { *o = memoire(s); return 0 })
	}
	nombre := func(v int32) uintptr {
		return windows.NewCallback(func(_ uintptr, o *int32) uintptr { *o = v; return 0 })
	}
	poser := windows.NewCallback(func(_, _ uintptr) uintptr { return 0 })
	r.base.methodes = &[11]uintptr{demander, tenir, tenir, texte(""), poser, texte(""), poser, texte("86.0.616.0"), poser, nombre(0), poser}
	r.extensions.methodes = &[11]uintptr{demander, tenir, tenir, nombre(1), poser}
	return uintptr(unsafe.Pointer(&r.base))
}

/* ---- Les questions */

type reponse struct {
	Oui      bool
	Texte    string
	Secret   string
	Ecartee  bool // on a fermé sans répondre
	onglet   *onglet
	repondre func(reponse)
}

// demander pose une question dans l'interface, et appelle f une seule fois. Une page qu'on ne regarde pas n'a pas à en poser : c'est non.
func (f *fenetreWeb) demander(o *onglet, q map[string]any, g func(reponse)) {
	if f.ui == nil || o != f.ici || f.reduite {
		g(reponse{Ecartee: true})
		return
	}
	f.numero++
	n := f.numero
	f.questions[n] = reponse{onglet: o, repondre: g}
	q["m"], q["n"] = "demande", n
	f.envoyer(q)
}

func (f *fenetreWeb) repondre(n int, r reponse) {
	if q, la := f.questions[n]; la {
		delete(f.questions, n)
		q.repondre(r)
	}
}

// oublierQuestions : la page est partie, ses questions aussi.
func (f *fenetreWeb) oublierQuestions(o *onglet) {
	for n, q := range f.questions {
		if q.onglet == o {
			f.repondre(n, reponse{Ecartee: true})
			f.envoyer(map[string]any{"m": "demande-finie", "n": n})
		}
	}
}

func hoteDe(s string) string {
	u, err := url.Parse(s)
	if err != nil {
		return ""
	}
	return strings.TrimPrefix(u.Host, "www.")
}

// attendre garde l'évènement en suspens jusqu'à ce qu'on appelle la fonction rendue.
func attendreReponse(a *com, i int) (fini func()) {
	d := a.objet(i)
	a.appeler(1)
	return func() {
		if d != nil {
			d.appeler(3)
			d.appeler(2)
		}
		a.appeler(2)
	}
}

var droits = map[int32]string{1: "ton micro", 2: "ta caméra", 3: "ta position", 4: "les notifications", 5: "les capteurs de ce PC", 6: "ce que tu as copié", 7: "télécharger plusieurs fichiers à la suite", 8: "des fichiers de ce PC", 10: "la liste de tes polices", 11: "tes appareils de musique", 12: "la place des fenêtres sur tes écrans"}

// lanceurs : les liens qui ouvrent une appli, et que Navigateur propose lui-même. Pour les autres, c'est Edge qui prévient.
var lanceurs = map[string]string{"mailto": "ton appli de messagerie", "tel": "ton appli d'appel", "roblox": "Roblox", "roblox-player": "Roblox", "roblox-studio": "Roblox Studio", "roblox-studio-auth": "Roblox Studio",
	"discord": "Discord", "spotify": "Spotify", "steam": "Steam", "minecraft": "Minecraft", "com.epicgames.launcher": "Epic Games", "zoommtg": "Zoom", "msteams": "Teams", "whatsapp": "WhatsApp", "tg": "Telegram", "vscode": "Visual Studio Code"}

// nettoyerLien ne garde que les caractères d'une adresse : le programme lancé ne doit rien y lire d'autre.
func nettoyerLien(s string) string {
	var b strings.Builder
	for i := range len(s) {
		if c := s[i]; c < 0x80 && (c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || strings.IndexByte("-_.~!*();:@&=+$,/?#[]%", c) >= 0) {
			b.WriteByte(c)
		} else {
			b.WriteString("%" + strings.ToUpper(string("0123456789abcdef"[c>>4])+string("0123456789abcdef"[c&15])))
		}
	}
	return b.String()
}

func (f *fenetreWeb) demandes(o *onglet) {
	v := o.vue
	if r := v.objet(3); r != nil {
		r.appeler(8, 0) // alert, confirm et prompt : c'est nous
		r.appeler(2)
	}
	v.ecouter(21, func(_, a *com) {
		sorte := map[int32]string{0: "dire", 1: "choix", 2: "saisie", 3: "quitter"}[a.entier(4)]
		fini := attendreReponse(a, 10)
		f.travailler(func() { // jamais dans l'évènement : la page attend
			f.demander(o, map[string]any{"sorte": sorte, "hote": hoteDe(a.texte(3)), "texte": court(a.texte(5), 2000), "champ": a.texte(7)}, func(r reponse) {
				if r.Oui {
					if sorte == "saisie" {
						a.direTexte(9, r.Texte)
					}
					a.appeler(6)
				}
				fini()
			})
		})
	})
	v.ecouter(23, func(_, a *com) {
		quoi, la := droits[a.entier(4)]
		if !la { // la lecture automatique, et ce qu'on ne connaît pas encore
			return
		}
		fini := attendreReponse(a, 8)
		f.travailler(func() {
			f.demander(o, map[string]any{"sorte": "droit", "hote": hoteDe(a.texte(3)), "quoi": quoi}, func(r reponse) {
				a.appeler(7, map[bool]uintptr{true: 1, false: 2}[r.Oui])
				if a3 := a.comme(idAutorise3); a3 != nil && r.Ecartee { // fermée sans répondre : le site pourra redemander
					a3.appeler(12, 0)
					a3.appeler(2)
				}
				fini()
			})
		})
	})
	if v10 := v.comme(idVue10); v10 != nil {
		v10.ecouter(97, func(_, a *com) {
			fini := attendreReponse(a, 8)
			f.travailler(func() {
				f.demander(o, map[string]any{"sorte": "compte", "hote": hoteDe(a.texte(3))}, func(r reponse) {
					if q := a.objet(5); r.Oui && q != nil {
						q.direTexte(4, r.Texte)
						q.direTexte(6, r.Secret)
						q.appeler(2)
					} else {
						a.appeler(7, 1)
					}
					fini()
				})
			})
		})
	}
	if v18 := v.comme(idVue18); v18 != nil {
		v18.ecouter(117, func(_, a *com) {
			lien := a.texte(3)
			sorte, _, _ := strings.Cut(strings.ToLower(lien), ":")
			appli := lanceurs[sorte]
			if appli == "" {
				return
			}
			a.appeler(7, 1)
			qui := cmp.Or(hoteDe(a.texte(4)), hoteDe(v.texte(4)))
			f.travailler(func() {
				f.demander(o, map[string]any{"sorte": "appli", "hote": qui, "quoi": appli}, func(r reponse) {
					if r.Oui {
						if err := windows.ShellExecute(0, nil, u16(nettoyerLien(lien)), nil, nil, windows.SW_SHOWNORMAL); err != nil {
							f.envoyer(map[string]any{"m": "dire", "texte": "Aucune appli de ce PC ne sait ouvrir ce lien."})
						}
					}
				})
			})
		})
	}
	if v4 := v.comme(idVue4); v4 != nil {
		v4.ecouter(75, func(_, a *com) { f.recevoirFichier(o, a) })
	}
	if v11 := v.comme(idVue11); v11 != nil {
		v11.ecouter(100, func(_, a *com) { f.clicDroit(o, a) })
	}
	o.ctl.ecouter(9, func(_, _ *com) { f.direOnglets() })
}

/* ---- Les téléchargements */

type telechargement struct {
	ID     int    `json:"id"`
	Nom    string `json:"nom"`
	Hote   string `json:"hote"`
	Recu   int64  `json:"recu"`
	Total  int64  `json:"total"` // -1 : le site ne l'a pas dit
	Etat   string `json:"etat"`  // cours, pause, fini, rate
	Raison string `json:"raison"`
	Lieu   string `json:"lieu"` // son dossier
	chemin string
	op     *com
	onglet *onglet
}

func (f *fenetreWeb) recevoirFichier(o *onglet, a *com) {
	op := a.objet(3)
	if op == nil {
		return
	}
	a.appeler(9, 1) // sans la fenêtre d'Edge
	f.numero++
	t := &telechargement{ID: f.numero, Hote: hoteDe(op.texte(9)), Etat: "cours", chemin: a.texte(6), op: op, onglet: o}
	t.Lieu, t.Nom = filepath.Split(t.chemin)
	if t.Hote == "" { // fabriqué par la page elle-même
		t.Hote = hoteDe(o.vue.texte(4))
	}
	f.telechargements = append([]*telechargement{t}, f.telechargements...)
	suivre := func(_, _ *com) { f.direTelechargements() }
	op.ecouter(3, suivre)
	op.ecouter(7, suivre)
	f.direTelechargements()
	if u := o.vue.texte(4); u == "" || u == "about:blank" { // l'onglet n'était là que pour ça
		f.travailler(func() {
			if len(f.onglets) > 1 {
				f.fermer(o)
				return
			}
			o.adresse, o.charge = "", false
			f.placer()
			f.direOnglets()
		})
	}
}

var ratages = map[int32]string{2: "Windows ne laisse pas écrire dans ce dossier", 3: "Il n'y a plus de place sur ce PC", 6: "Windows l'a reconnu comme dangereux, et l'a arrêté", 8: "Un réglage de ce PC l'interdit", 9: "Windows n'a pas pu vérifier qu'il est sûr", 26: "Annulé"}

// direTelechargements : l'avancée change cent fois par seconde ; l'interface la reçoit quatre fois.
func (f *fenetreWeb) direTelechargements() {
	if f.fichiersADire {
		return
	}
	f.fichiersADire = true
	time.AfterFunc(250*time.Millisecond, func() {
		f.travailler(func() {
			f.fichiersADire = false
			for _, t := range f.telechargements {
				if t.op == nil {
					continue
				}
				t.op.appeler(13, uintptr(unsafe.Pointer(&t.Recu)))
				t.op.appeler(12, uintptr(unsafe.Pointer(&t.Total)))
				switch t.op.entier(16) {
				case 1:
					r := t.op.entier(17)
					t.Raison = cmp.Or(ratages[r], "La connexion a été coupée")
					t.Etat = "rate"
					if r == 28 || t.op.entier(21) != 0 && r != 26 {
						t.Etat = "pause"
						continue
					}
					f.finir(t)
				case 2:
					t.Etat, t.Raison = "fini", ""
					f.finir(t)
				default:
					t.Etat, t.Raison = "cours", ""
				}
			}
			l := f.telechargements
			if l == nil {
				l = []*telechargement{}
			}
			f.envoyer(map[string]any{"m": "telechargements", "l": l})
		})
	})
}

// telecharge : un téléchargement vient de cet onglet, ou d'un seul s'il est nil. Il s'arrêterait avec sa page.
func (f *fenetreWeb) telecharge(o *onglet) bool {
	return slices.ContainsFunc(f.telechargements, func(t *telechargement) bool { return t.op != nil && (o == nil || t.onglet == o) })
}

func (f *fenetreWeb) finir(t *telechargement) {
	t.op.appeler(2)
	t.op = nil
	if o := t.onglet; o.ferme && !f.telecharge(o) { // sa page n'attendait plus que lui
		o.detruire()
	}
}

func (f *fenetreWeb) agirFichier(id int, quoi string) {
	i := slices.IndexFunc(f.telechargements, func(t *telechargement) bool { return t.ID == id })
	if i < 0 {
		return
	}
	t := f.telechargements[i]
	switch quoi {
	case "pause", "reprendre", "annuler":
		if t.op != nil {
			t.op.appeler(map[string]int{"annuler": 18, "pause": 19, "reprendre": 20}[quoi])
		}
	case "ouvrir":
		if _, err := os.Stat(t.chemin); err != nil {
			t.Etat, t.Raison = "rate", "Il n'est plus là"
		} else if err := ouvrirFichierPC(t.chemin); err != nil {
			f.envoyer(map[string]any{"m": "dire", "texte": err.Error()})
		}
	case "retirer":
		if t.op != nil {
			t.op.appeler(18)
			f.finir(t)
		}
		f.telechargements = slices.Delete(f.telechargements, i, i+1)
	}
	f.direTelechargements()
}

/* ---- Chercher dans la page */

func (f *fenetreWeb) chercherDans(o *onglet, mot, sens string) {
	v, e := o.vue.comme(idVue28), f.web.comme(idEnv15)
	if v == nil || e == nil { // WebView2 d'avant 2025 : il cherche, sans compter
		m, _ := json.Marshal(mot)
		o.vue.appeler(29, uintptr(unsafe.Pointer(u16("window.find("+string(m)+",false,"+map[bool]string{true: "true", false: "false"}[sens == "avant"]+",true)"))), 0)
		return
	}
	defer v.appeler(2)
	defer e.appeler(2)
	r := v.objet(135)
	if r == nil {
		return
	}
	dire := func(_, _ *com) {
		if o == f.ici {
			f.envoyer(map[string]any{"m": "trouve", "i": r.entier(3), "n": r.entier(4)})
		}
	}
	switch {
	case mot == "":
		r.appeler(12)
		o.cherche = ""
	case mot == o.cherche && sens == "avant":
		r.appeler(11)
	case mot == o.cherche:
		r.appeler(10)
	default:
		if !o.trouve {
			o.trouve = true
			r.ecouter(5, dire)
			r.ecouter(7, dire)
		}
		p := e.objet(29)
		if p == nil {
			return
		}
		p.direTexte(4, mot)
		p.appeler(8, 1)
		p.appeler(12, 1)
		o.cherche = mot
		r.appeler(9, uintptr(unsafe.Pointer(p)), quand(func(_, _ uintptr) { dire(nil, nil) }))
		p.appeler(2)
	}
}

/* ---- Les extensions */

func (f *fenetreWeb) profil(id string) *com {
	for _, o := range f.onglets {
		if o.vue == nil {
			continue
		}
		if v := o.vue.comme(idVue13); v != nil {
			defer v.appeler(2)
			if p := v.objet(105); p != nil {
				defer p.appeler(2)
				return p.comme(id)
			}
		}
		return nil
	}
	return nil
}

// extensions : WebView2 doit avoir toutes celles du dossier, et seulement elles.
func (f *fenetreWeb) extensions() {
	p := f.profil(idProfil7)
	if p == nil {
		f.envoyer(map[string]any{"m": "extensions", "l": nil})
		return
	}
	p.appeler(23, quand(func(erreur, liste uintptr) {
		defer p.appeler(2)
		l := enCom(liste)
		if int32(erreur) < 0 || l == nil {
			log.Printf("extensions : %x", uint32(erreur))
			return
		}
		la, dire := map[string]bool{}, []map[string]any{}
		for i := range l.entier(3) {
			var x *com
			if l.appeler(4, uintptr(i), uintptr(unsafe.Pointer(&x))); x == nil {
				continue
			}
			id := x.texte(3)
			if _, err := os.Stat(filepath.Join(dossierExtensions(false), id)); err != nil {
				if idExtension.MatchString(id) && f.miennes[id] {
					x.appeler(5, quand(func(_, _ uintptr) {}))
				}
				continue
			}
			la[id], f.miennes[id] = true, true
			dire = append(dire, map[string]any{"id": id, "active": x.entier(6) != 0})
		}
		d, _ := os.ReadDir(dossierExtensions(false))
		for _, x := range d {
			if id := x.Name(); idExtension.MatchString(id) && !la[id] && !f.essayees[id] {
				f.essayees[id] = true
				p7 := f.profil(idProfil7)
				p7.appeler(22, uintptr(unsafe.Pointer(u16(filepath.Join(dossierExtensions(false), id)))), quand(func(erreur, _ uintptr) {
					p7.appeler(2)
					if int32(erreur) < 0 {
						log.Printf("extension %s : %x", id, uint32(erreur))
						f.envoyer(map[string]any{"m": "dire", "texte": "Cette extension demande quelque chose que le moteur de Windows ne sait pas faire."})
					}
					f.extensions()
				}))
			}
		}
		f.envoyer(map[string]any{"m": "extensions", "l": dire})
	}))
}

func (f *fenetreWeb) agirExtension(id, quoi string) {
	switch quoi {
	case "installer":
		delete(f.essayees, id)
		f.extensions()
	case "page":
		if u := pageExtension(id); u != "" {
			f.ouvrir(u, true, nil)
		}
	case "active", "coupee", "retirer":
		p := f.profil(idProfil7)
		if p == nil {
			return
		}
		p.appeler(23, quand(func(erreur, liste uintptr) {
			defer p.appeler(2)
			l := enCom(liste)
			if int32(erreur) < 0 || l == nil {
				return
			}
			for i := range l.entier(3) {
				var x *com
				if l.appeler(4, uintptr(i), uintptr(unsafe.Pointer(&x))); x == nil || x.texte(3) != id {
					continue
				}
				fait := quand(func(_, _ uintptr) { f.extensions() })
				if quoi == "retirer" {
					delete(f.essayees, id)
					x.appeler(5, fait)
				} else {
					x.appeler(7, map[bool]uintptr{true: 1}[quoi == "active"], fait)
				}
			}
		}))
	}
}

/* ---- Le menu : une petite fenêtre à la place de la souris. Elle est prête d'avance, donc elle s'ouvre tout de suite. */

type ligneMenu struct {
	Ic     string `json:"ic"`
	Texte  string `json:"texte"`
	Eteint bool   `json:"eteint"`
	Rouge  bool   `json:"rouge"`
	Trait  bool   `json:"trait"` // une séparation au-dessus
	faire  func()
}

type petitMenu struct {
	hwnd     uintptr
	ctl, vue *com
	n        int
	lignes   []ligneMenu
	ferme    func() // ce qu'il faut faire si on ne choisit rien
	x, y     int32
}

func (f *fenetreWeb) menu(l []ligneMenu, ferme func()) bool {
	m := &f.petit
	if m.vue == nil {
		return false
	}
	f.fermerMenu(-1)
	m.n++
	m.lignes, m.ferme = l, ferme
	var p struct{ x, y int32 }
	pCurseur.Call(uintptr(unsafe.Pointer(&p)))
	m.x, m.y = p.x, p.y
	b, _ := json.Marshal(map[string]any{"n": m.n, "l": l})
	m.vue.direTexte(32, string(b))
	return true
}

// montrerMenu : la page du menu a rangé ses lignes et dit la place qu'elle prend.
func (f *fenetreWeb) montrerMenu(l, h float64) {
	m, e := &f.petit, f.echelle()
	L, H := int32(l*e+.5), int32(h*e+.5)
	ecran, _, _ := pMonitor.Call(f.hwnd, 2)
	i := struct {
		taille         uint32
		ecran, travail rect
		drapeaux       uint32
	}{taille: 40}
	pMonitorInfo.Call(ecran, uintptr(unsafe.Pointer(&i)))
	x, y := min(m.x, i.travail.d-L-6), m.y
	if y+H > i.travail.b-6 {
		y = max(i.travail.h+6, m.y-H)
	}
	b := rect{0, 0, L, H}
	m.ctl.appeler(6, uintptr(unsafe.Pointer(&b)))
	m.ctl.appeler(4, 1)
	pSetPos.Call(m.hwnd, 0, uintptr(x), uintptr(y), uintptr(L), uintptr(H), montrer)
	pDevant.Call(m.hwnd)
	m.ctl.appeler(12, 0)
}

func (f *fenetreWeb) fermerMenu(choix int) {
	m := &f.petit
	if m.lignes == nil {
		return
	}
	l, ferme := m.lignes, m.ferme
	m.lignes, m.ferme = nil, nil
	pShowWindow.Call(m.hwnd, 0)
	m.ctl.appeler(4, 0)
	if choix >= 0 && choix < len(l) && !l[choix].Eteint {
		pDevant.Call(f.hwnd)
		l[choix].faire()
	} else if ferme != nil {
		ferme()
	}
}

var (
	pCurseur = user32.NewProc("GetCursorPos")
	pDevant  = user32.NewProc("SetForegroundWindow")
)

// preparerMenu crée la petite fenêtre, cachée.
func (f *fenetreWeb) preparerMenu() {
	proc := windows.NewCallback(func(h, msg, wp, lp uintptr) uintptr {
		if msg == 0x6 && wp&0xffff == 0 { // on a cliqué ailleurs
			f.travailler(func() { f.fermerMenu(-1) })
			return 0
		}
		r, _, _ := pDefWindowProc.Call(h, msg, wp, lp)
		return r
	})
	c := classeFenetre{style: 0x20000, proc: proc, instance: f.inst, nom: u16("EchoMenu")} // CS_DROPSHADOW
	c.taille = uint32(unsafe.Sizeof(c))
	pRegisterClass.Call(uintptr(unsafe.Pointer(&c)))
	m := &f.petit
	m.hwnd, _, _ = pCreateWindow.Call(0x80, uintptr(unsafe.Pointer(c.nom)), 0, 0x80000000, 0, 0, 300, 300, f.hwnd, 0, f.inst, 0) // WS_POPUP, sans bouton dans la barre des tâches
	rond := int32(2)
	pDwmAttribut.Call(m.hwnd, 33, uintptr(unsafe.Pointer(&rond)), 4)
	suite := quand(func(erreur, ctl uintptr) {
		if int32(erreur) < 0 || ctl == 0 {
			log.Printf("menu : %x", uint32(erreur))
			return
		}
		m.ctl = enCom(ctl)
		m.ctl.appeler(1)
		m.ctl.appeler(4, 0)
		vue := m.ctl.objet(25)
		if r := vue.objet(3); r != nil {
			r.appeler(14, 0)
			r.appeler(12, 0)
			r.appeler(10, 0)
			r.appeler(2)
		}
		if c2 := m.ctl.comme(idCtl2); c2 != nil {
			c2.appeler(27, map[bool]uintptr{true: 0x2a231eff, false: 0xffffffff}[modeSombre()])
			c2.appeler(2)
		}
		vue.ecouter(34, func(_, a *com) {
			var p struct {
				M    string
				N, I int
				L, H float64
			}
			if !strings.HasPrefix(a.texte(3), "http://127.0.0.1:"+portLocal+"/") || json.Unmarshal([]byte(a.texte(4)), &p) != nil {
				return
			}
			switch {
			case p.M == "pret":
				m.vue = vue
			case p.N == m.n && m.lignes != nil && p.M == "taille":
				f.montrerMenu(p.L, p.H)
			case p.N == m.n && p.M == "choisi":
				f.fermerMenu(p.I)
			}
		})
		vue.ecouter(7, func(_, a *com) {
			if !strings.HasPrefix(a.texte(3), "http://127.0.0.1:"+portLocal+"/") {
				a.appeler(8, 1)
			}
		})
		vue.direTexte(5, "http://127.0.0.1:"+portLocal+"/petit-menu.html")
	})
	f.creerDansNotreProfil(m.hwnd, suite)
}

// Ce que le menu d'Edge propose et que le nôtre garde : l'icône, et le texte s'il ne dépend pas de la page. Le reste (capture, partage, code QR…) n'y est pas.
var gardees = map[string][2]string{
	"back": {"Retour", "Page précédente"}, "forward": {"Suivant", "Page suivante"}, "reload": {"RondPoint", "Actualiser"}, "saveAs": {"Enregistrer", "Enregistrer la page"}, "print": {"Imprimer", "Imprimer"},
	"cut": {"Couper", "Couper"}, "copy": {"Copier", "Copier"}, "paste": {"Papier", "Coller"}, "pasteAndMatchStyle": {"Papier", "Coller le texte seul"}, "selectAll": {"Choisi", "Tout choisir"},
	"undo": {"DemiTour", "Annuler"}, "redo": {"RondPoint", "Rétablir"}, "copyLinkLocation": {"Copier", "Copier le lien"}, "saveLinkAs": {"Enregistrer", "Enregistrer ce qu'il ouvre"},
	"saveImageAs": {"Enregistrer", "Enregistrer l'image"}, "copyImage": {"Image", "Copier l'image"}, "copyImageLocation": {"Lien", "Copier l'adresse de l'image"}, "saveMediaAs": {"Enregistrer", "Enregistrer"},
	"pictureInPicture": {"Deux", "Garder la vidéo par-dessus"}, "inspectElement": {"Texte", "Inspecter"}, "spellCheckSuggestion": {"Crayon", ""}, "addToDictionary": {"Crayon", "Ajouter au dictionnaire"},
}

func (f *fenetreWeb) clicDroit(o *onglet, a *com) {
	if f.petit.vue == nil || o != f.ici {
		return // celui d'Edge, le temps que le nôtre soit prêt
	}
	l := []ligneMenu{}
	cible, lignes := a.objet(4), a.objet(3)
	if cible == nil || lignes == nil {
		return
	}
	defer cible.appeler(2)
	defer lignes.appeler(2)
	if u := cible.texte(9); cible.entier(8) != 0 && pageSure(u) {
		l = append(l, ligneMenu{Ic: "Plus", Texte: "Ouvrir dans un nouvel onglet", faire: func() { f.ouvrir(u, false, nil) }},
			ligneMenu{Ic: "Telephone", Texte: "Envoyer sur le téléphone", faire: func() { f.envoyer(map[string]any{"m": "au-telephone", "url": u}) }})
	}
	if s := strings.TrimSpace(cible.texte(15)); cible.entier(14) != 0 && s != "" {
		l = append(l, ligneMenu{Ic: "Chercher", Texte: "Chercher « " + court(strings.Join(strings.Fields(s), " "), 26) + " »", faire: func() { f.envoyer(map[string]any{"m": "chercher", "texte": court(s, 500)}) }})
	}
	fini := func() {}
	trait := len(l) > 0
	for i := range lignes.entier(3) {
		var x *com
		if lignes.appeler(4, uintptr(i), uintptr(unsafe.Pointer(&x))); x == nil {
			continue
		}
		g, garde := gardees[x.texte(3)]
		if x.entier(8) == 3 { // une séparation
			trait = len(l) > 0
		} else if n := x.entier(5); garde && x.entier(8) == 0 {
			l = append(l, ligneMenu{Ic: g[0], Texte: cmp.Or(g[1], strings.ReplaceAll(x.texte(4), "&", "")), Eteint: x.entier(10) == 0, Trait: trait, faire: func() { a.appeler(6, uintptr(n)); fini() }})
			trait = false
		}
		x.appeler(2)
	}
	if len(l) == 0 {
		return
	}
	a.appeler(8, 1)
	fini = sync.OnceFunc(attendreReponse(a, 10))
	for i, x := range l { // nos lignes à nous rendent aussi la main à la page
		if g := x.faire; x.Ic == "Plus" || x.Ic == "Telephone" || x.Ic == "Chercher" {
			l[i].faire = func() { fini(); g() }
		}
	}
	f.travailler(func() {
		if !f.menu(l, fini) {
			fini()
		}
	})
}

// zoomer : 1 pour 100 %.
func (o *onglet) zoomer(v float64) {
	syscall.SyscallN(o.ctl.methodes[8], uintptr(unsafe.Pointer(o.ctl)), uintptr(math.Float64bits(min(max(v, .25), 5))))
}
func (o *onglet) zoom() (v float64) {
	o.ctl.appeler(7, uintptr(unsafe.Pointer(&v)))
	return
}
