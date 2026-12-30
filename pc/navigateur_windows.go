package main

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	"log"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"sync/atomic"
	"unsafe"

	"echo-maps/commun"

	"github.com/jchv/go-webview2/webviewloader"
	"golang.org/x/sys/windows"
)

// Navigateur for Windows : une fenêtre et deux moteurs WebView2. Le premier montre notre interface, servie par le noyau ; il occupe toute la fenêtre.
// Le deuxième montre les pages du web, une vue par onglet, posées par-dessus. Il a son propre dossier : aucun site ne peut approcher le jeton du noyau.
// L'interface décide de tout (ui/navigateur.js) et envoie ses ordres ici ; voir recevoir.

var (
	gdi32Region   = gdi32.NewProc("CreateRoundRectRgn")
	pSetRegion    = user32.NewProc("SetWindowRgn")
	pSetPos       = user32.NewProc("SetWindowPos")
	pClientRect   = user32.NewProc("GetClientRect")
	pWindowRect   = user32.NewProc("GetWindowRect")
	pSetLong      = user32.NewProc("SetWindowLongPtrW")
	pGetKey       = user32.NewProc("GetKeyState")
	pTranslate    = user32.NewProc("TranslateMessage")
	pPostMessage  = user32.NewProc("PostMessageW")
	pMonitor      = user32.NewProc("MonitorFromWindow")
	pMonitorInfo  = user32.NewProc("GetMonitorInfoW")
	pSetFocus     = user32.NewProc("SetFocus")
	pDpiFenetre   = user32.NewProc("GetDpiForWindow")
	pMetrique     = user32.NewProc("GetSystemMetrics")
	pDwmAttribut  = dwmapi.NewProc("DwmSetWindowAttribute")
	pStreamMem    = windows.NewLazySystemDLL("ole32.dll").NewProc("CreateStreamOnHGlobal")
	pCreateBrosse = gdi32.NewProc("CreateSolidBrush")
)

/* ---- WebView2 : ses objets sont des tables de fonctions, dans l'ordre de son fichier WebView2.idl ; une version plus récente suit celles d'avant */

func (c *com) texte(i int) string {
	var p *uint16
	if c.appeler(i, uintptr(unsafe.Pointer(&p))) != 0 || p == nil {
		return ""
	}
	defer windows.CoTaskMemFree(unsafe.Pointer(p))
	return windows.UTF16PtrToString(p)
}
func (c *com) entier(i int) (n int32) {
	c.appeler(i, uintptr(unsafe.Pointer(&n)))
	return
}
func (c *com) objet(i int) (o *com) {
	c.appeler(i, uintptr(unsafe.Pointer(&o)))
	return
}
func (c *com) direTexte(i int, s string) { c.appeler(i, uintptr(unsafe.Pointer(u16(s)))) }

// comme donne une version plus récente du même objet, ou nil si ce Windows ne l'a pas encore.
func (c *com) comme(id string) (o *com) {
	g, err := windows.GUIDFromString("{" + id + "}")
	if err != nil || int32(c.appeler(0, uintptr(unsafe.Pointer(&g)), uintptr(unsafe.Pointer(&o)))) < 0 {
		return nil
	}
	return o
}

const (
	idVue15    = "517B2D1D-7DAE-4A66-A4F4-10352FFB9518"
	idVue8     = "E9632730-6E1E-43AB-B7B8-7B2C9E62E094"
	idCtl2     = "c979903e-d4ca-4228-92eb-47ee3fa96eab"
	idReglage4 = "cb56846c-4168-4d53-b04f-03b6d6796ff2"
)

// rappel : un objet COM réduit à une fonction. WebView2 l'appelle pour chaque évènement, ou quand une demande est finie.
type rappel struct {
	methodes *[4]uintptr
	n        atomic.Int32 // combien de fois WebView2 le tient
	f        func(a, b uintptr)
}

var (
	tableRappel = sync.OnceValue(func() *[4]uintptr {
		return &[4]uintptr{
			windows.NewCallback(func(ceci *rappel, id *windows.GUID, o *uintptr) uintptr {
				if *id == (windows.GUID{Data4: [8]byte{0xc0, 0, 0, 0, 0, 0, 0, 0x46}}) { // IUnknown
					ceci.n.Add(1)
					*o = uintptr(unsafe.Pointer(ceci))
					return 0
				}
				*o = 0
				return 0x80004002 // E_NOINTERFACE
			}),
			windows.NewCallback(func(ceci *rappel) uintptr { return uintptr(ceci.n.Add(1)) }),
			windows.NewCallback(func(ceci *rappel) uintptr {
				n := ceci.n.Add(-1)
				if n == 0 {
					rappels.Delete(ceci)
				}
				return uintptr(n)
			}),
			windows.NewCallback(func(ceci *rappel, a, b uintptr) uintptr { ceci.f(a, b); return 0 }),
		}
	})
	rappels sync.Map // Windows garde leur adresse : le ramasse-miettes ne doit pas les prendre tant qu'il les tient
)

func quand(f func(a, b uintptr)) uintptr {
	r := &rappel{methodes: tableRappel(), f: f}
	rappels.Store(r, true)
	return uintptr(unsafe.Pointer(r))
}
func (c *com) ecouter(i int, f func(source, args *com)) {
	var jeton int64
	c.appeler(i, quand(func(a, b uintptr) { f(enCom(a), enCom(b)) }), uintptr(unsafe.Pointer(&jeton)))
}
func enCom(p uintptr) *com { return *(**com)(unsafe.Pointer(&p)) }

/* ---- La fenêtre */

type rect struct{ g, h, d, b int32 }

type onglet struct {
	id       int
	ctl, vue *com
	attente  []func() // ce qu'on lui a demandé avant qu'il soit prêt
	ferme    bool
	charge   bool
	icone    string
	adresse  string // à défaut de celle de la vue, pas encore prête
	erreur   int32
}

type fenetreWeb struct {
	hwnd, cadre  uintptr
	ui, uiCtl    *com
	web          *com // l'environnement des sites
	onglets      []*onglet
	ici          *onglet
	suivant      int
	place        rect // où va la page, en pixels
	rayon        int32
	montree      bool // la page est visible ; sinon, notre interface en montre une image, sous son verre
	plein        bool
	avant        rect
	style        uintptr
	aOuvrir      string
	travaux      chan func()
	jeton, debut string
}

const (
	styleFenetre = 0xCF0000 | 0x2000000 // WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN
	msgTravail   = 0x8002
)

func (f *fenetreWeb) envoyer(v map[string]any) {
	b, err := json.Marshal(v)
	if err == nil && f.ui != nil {
		f.ui.direTexte(32, string(b)) // PostWebMessageAsJson
	}
}

// direOnglets : l'interface redessine sa liste à chaque changement.
func (f *fenetreWeb) direOnglets() {
	l := []map[string]any{}
	for _, o := range f.onglets {
		x := map[string]any{"id": o.id, "url": o.adresse, "titre": "", "charge": o.charge, "icone": o.icone, "erreur": o.erreur}
		if o.vue != nil {
			if u := o.vue.texte(4); u != "" && u != "about:blank" {
				x["url"] = u
			}
			x["titre"], x["recule"], x["avance"] = o.vue.texte(48), o.vue.entier(38) != 0, o.vue.entier(39) != 0
			if v := o.vue.comme(idVue8); v != nil {
				x["son"] = v.entier(87) != 0
				v.appeler(2)
			}
		}
		l = append(l, x)
	}
	ici := 0
	if f.ici != nil {
		ici = f.ici.id
	}
	f.envoyer(map[string]any{"m": "onglets", "l": l, "ici": ici})
}

func (f *fenetreWeb) placer() {
	r := f.place
	if f.plein {
		pClientRect.Call(f.hwnd, uintptr(unsafe.Pointer(&r)))
	}
	l, h := r.d-r.g, r.b-r.h
	const devant, sansActiver, cacher, montrer = 0, 0x10, 0x80, 0x40
	visible := uintptr(cacher)
	if (f.montree || f.plein) && f.ici != nil && l > 0 && h > 0 {
		visible = montrer
	}
	pSetPos.Call(f.cadre, devant, uintptr(r.g), uintptr(r.h), uintptr(l), uintptr(h), sansActiver|visible)
	var region uintptr
	if !f.plein {
		region, _, _ = gdi32Region.Call(0, 0, uintptr(l+1), uintptr(h+1), uintptr(f.rayon*2), uintptr(f.rayon*2))
	}
	pSetRegion.Call(f.cadre, region, 1)
	for _, o := range f.onglets {
		if o.ctl == nil {
			continue
		}
		o.ctl.appeler(4, map[bool]uintptr{true: 1}[o == f.ici && visible == montrer])
		if o == f.ici {
			b := rect{0, 0, l, h}
			o.ctl.appeler(6, uintptr(unsafe.Pointer(&b)))
		}
	}
}

func (f *fenetreWeb) onglet(id int) *onglet {
	for _, o := range f.onglets {
		if o.id == id {
			return o
		}
	}
	return nil
}

func (o *onglet) faire(g func()) {
	if o.vue == nil {
		o.attente = append(o.attente, g)
		return
	}
	g()
}

// ouvrir ajoute un onglet. pour : une page a demandé cette fenêtre, et attend de pouvoir lui parler (une connexion à un compte, par exemple).
func (f *fenetreWeb) ouvrir(adresse string, devant bool, pour func(*com)) *onglet {
	f.suivant++
	o := &onglet{id: f.suivant, adresse: adresse, charge: true}
	i := len(f.onglets)
	for j, x := range f.onglets {
		if x == f.ici && pour != nil {
			i = j + 1 // à côté de la page qui l'a ouvert
		}
	}
	f.onglets = append(f.onglets[:i:i], append([]*onglet{o}, f.onglets[i:]...)...)
	if devant {
		f.ici, f.montree = o, true
	}
	f.web.appeler(3, f.cadre, quand(func(erreur, ctl uintptr) {
		c := enCom(ctl)
		if int32(erreur) < 0 || c == nil || o.ferme {
			if c != nil {
				c.appeler(24)
			}
			return
		}
		c.appeler(1)
		o.ctl = c
		o.vue = c.objet(25)
		f.preparer(o)
		f.placer()
		if pour != nil {
			pour(o.vue)
		} else if pageSure(adresse) {
			o.vue.direTexte(5, adresse)
		}
		for _, g := range o.attente {
			g()
		}
		o.attente = nil
	}))
	f.placer()
	f.direOnglets()
	return o
}

func (f *fenetreWeb) fermer(o *onglet) {
	for i, x := range f.onglets {
		if x != o {
			continue
		}
		f.onglets = append(f.onglets[:i:i], f.onglets[i+1:]...)
		if f.ici == o {
			f.ici = nil
			if len(f.onglets) > 0 {
				f.ici = f.onglets[min(i, len(f.onglets)-1)]
			}
		}
	}
	o.ferme = true
	if o.ctl != nil {
		o.ctl.appeler(24)
	}
	if f.plein {
		f.pleinEcran(false)
	}
	f.placer()
	f.direOnglets()
}

func (f *fenetreWeb) preparer(o *onglet) {
	v := o.vue
	if r := v.objet(3); r != nil {
		r.appeler(6, 0)  // pas de messages vers nous
		r.appeler(16, 0) // ni d'objets
		if r4 := r.comme(idReglage4); r4 != nil {
			r4.appeler(26, 1) // il propose de retenir les mots de passe, comme tout navigateur
			r4.appeler(28, 1)
		}
	}
	if c := o.ctl.comme(idCtl2); c != nil {
		c.appeler(27, 0xffffffff) // blanc tant qu'une page n'a pas dit sa couleur
	}
	v.ecouter(7, func(_, a *com) { // une navigation commence
		o.charge, o.erreur = true, 0
		f.direOnglets()
	})
	v.ecouter(11, func(_, _ *com) { f.direOnglets() })
	v.ecouter(13, func(_, _ *com) { f.direOnglets() })
	v.ecouter(46, func(_, _ *com) { f.direOnglets() })
	v.ecouter(15, func(_, a *com) { // elle est finie
		o.charge = false
		if a.entier(3) == 0 {
			o.erreur = a.entier(4)
		}
		f.direOnglets()
		if o.erreur == 0 {
			f.envoyer(map[string]any{"m": "visite", "id": o.id, "url": v.texte(4), "titre": v.texte(48)})
		}
	})
	v.ecouter(44, func(_, a *com) { // la page ouvre une autre fenêtre : ce sera un onglet
		attente := a.objet(9)
		a.appeler(6, 1)
		a.appeler(1)
		f.ouvrir(a.texte(3), pressee(0x11) == pressee(0x10), func(vue *com) { // Ctrl + clic l'ouvre derrière
			a.appeler(4, uintptr(unsafe.Pointer(vue)))
			attente.appeler(3)
			attente.appeler(2)
			a.appeler(2)
		})
	})
	v.ecouter(59, func(_, _ *com) { f.travailler(func() { f.fermer(o) }) })
	v.ecouter(52, func(_, _ *com) { f.pleinEcran(v.entier(54) != 0) })
	v.ecouter(25, func(_, a *com) {
		log.Print("page arrêtée : ", a.entier(3))
		if a.entier(3) == 1 { // la page seule s'est arrêtée
			o.erreur = -1
			f.direOnglets()
		}
	})
	if v8 := v.comme(idVue8); v8 != nil {
		v8.ecouter(85, func(_, _ *com) { f.direOnglets() })
	}
	if v15 := v.comme(idVue15); v15 != nil {
		v15.ecouter(109, func(_, _ *com) {
			v15.appeler(112, 0, quand(func(_, flux uintptr) {
				o.icone = ""
				if b := lireFlux(enCom(flux), 200_000); len(b) > 0 {
					o.icone = "data:image/png;base64," + base64.StdEncoding.EncodeToString(b)
				}
				f.direOnglets()
			}))
		})
	}
	o.ctl.ecouter(19, func(_, a *com) { // une touche : la page n'a que celles que nous ne prenons pas
		if k := a.entier(3); k != 0 && k != 2 { // enfoncée seulement
			return
		}
		if t := raccourci(a.entier(4)); t != "" {
			a.appeler(8, 1)
			f.envoyer(map[string]any{"m": "touche", "t": t})
		}
	})
}

func pressee(touche uintptr) bool {
	r, _, _ := pGetKey.Call(touche)
	return r&0x8000 != 0
}

// raccourci : les touches du navigateur, qui marchent aussi quand la page a le clavier.
func raccourci(v int32) string {
	ctrl, maj, alt := pressee(0x11), pressee(0x10), pressee(0x12)
	if v == 0x7a {
		return "plein" // F11
	}
	if !ctrl || alt {
		return ""
	}
	switch {
	case v == 9 && maj:
		return "precedent"
	case v == 9:
		return "suivant"
	case v == 'T' && maj:
		return "rouvrir"
	case v >= '1' && v <= '9' && !maj:
		return string(rune(v))
	case maj:
		return ""
	}
	return map[int32]string{'T': "nouveau", 'W': "fermer", 'L': "adresse", 'K': "adresse", 'D': "favori", 'B': "liste", 'H': "historique"}[v]
}

func (f *fenetreWeb) pleinEcran(oui bool) {
	if f.plein == oui {
		return
	}
	f.plein = oui
	const styleIndice = ^uintptr(15) // GWL_STYLE
	if oui {
		pWindowRect.Call(f.hwnd, uintptr(unsafe.Pointer(&f.avant)))
		m, _, _ := pMonitor.Call(f.hwnd, 2)
		i := struct {
			taille         uint32
			ecran, travail rect
			drapeaux       uint32
		}{taille: 40}
		pMonitorInfo.Call(m, uintptr(unsafe.Pointer(&i)))
		f.style, _, _ = pSetLong.Call(f.hwnd, styleIndice, 0x90000000|0x2000000) // sans bordure
		pSetPos.Call(f.hwnd, 0, uintptr(i.ecran.g), uintptr(i.ecran.h), uintptr(i.ecran.d-i.ecran.g), uintptr(i.ecran.b-i.ecran.h), 0x20|0x40)
	} else {
		pSetLong.Call(f.hwnd, styleIndice, f.style)
		pSetPos.Call(f.hwnd, 0, uintptr(f.avant.g), uintptr(f.avant.h), uintptr(f.avant.d-f.avant.g), uintptr(f.avant.b-f.avant.h), 0x20|0x40)
	}
	f.placer()
	f.envoyer(map[string]any{"m": "plein", "oui": oui})
}

func lireFlux(s *com, limite int) (l []byte) {
	if s == nil {
		return nil
	}
	b := make([]byte, 32<<10)
	for len(l) <= limite {
		var n uint32
		if r := int32(s.appeler(3, uintptr(unsafe.Pointer(&b[0])), uintptr(len(b)), uintptr(unsafe.Pointer(&n)))); r < 0 || n == 0 {
			return l
		}
		l = append(l, b[:n]...)
	}
	return nil
}

// photographier envoie à l'interface une image de la page. petite : elle n'y cherche que sa couleur.
func (f *fenetreWeb) photographier(o *onglet, quoi string) {
	fini := func(image string) { f.envoyer(map[string]any{"m": quoi, "id": o.id, "image": image}) }
	if o.vue == nil {
		fini("")
		return
	}
	var s *com
	if r, _, _ := pStreamMem.Call(0, 1, uintptr(unsafe.Pointer(&s))); r != 0 {
		fini("")
		return
	}
	if err := o.vue.essayer("CapturePreview", 30, 1, uintptr(unsafe.Pointer(s)), quand(func(erreur, _ uintptr) {
		s.appeler(5, 0, 0, 0) // au début
		b := lireFlux(s, 24<<20)
		s.appeler(2)
		if int32(erreur) < 0 || len(b) == 0 {
			fini("")
			return
		}
		fini("data:image/jpeg;base64," + base64.StdEncoding.EncodeToString(b))
	})); err != nil {
		log.Print(err)
		s.appeler(2)
		fini("")
	}
}

// travailler fait g une fois l'évènement en cours terminé, sur le fil de la fenêtre.
func (f *fenetreWeb) travailler(g func()) {
	f.travaux <- g
	pPostMessage.Call(f.hwnd, msgTravail, 0, 0)
}

// recevoir : un ordre de notre interface.
func (f *fenetreWeb) recevoir(b string) {
	var p struct {
		M, URL     string
		ID         int
		X, Y, L, H float64
		R          float64
		Oui        bool
		Ici        int
	}
	if json.Unmarshal([]byte(b), &p) != nil {
		return
	}
	o := f.onglet(p.ID)
	if o == nil {
		o = f.ici
	}
	if p.M != "montrer" && p.M != "cadre" {
		log.Print("ordre : ", p.M)
	}
	switch p.M {
	case "pret":
		f.envoyer(map[string]any{"m": "bonjour", "url": f.aOuvrir})
		f.aOuvrir = ""
		f.direOnglets()
	case "cadre": // la place de la page, en points de l'interface
		e := f.echelle()
		f.place = rect{int32(p.X*e + .5), int32(p.Y*e + .5), int32((p.X+p.L)*e + .5), int32((p.Y+p.H)*e + .5)}
		f.rayon = int32(p.R*e + .5)
		f.placer()
	case "nouveau":
		if p.URL == "" || pageSure(p.URL) {
			f.ouvrir(p.URL, p.Oui, nil)
		}
	case "montrer":
		f.montree = p.Oui
		f.placer()
		if p.Oui && f.ici != nil && f.ici.ctl != nil {
			f.ici.ctl.appeler(12, 0) // le clavier va à la page
		} else if !p.Oui {
			f.uiCtl.appeler(12, 0)
		}
	}
	if o == nil {
		return
	}
	switch p.M {
	case "aller":
		if pageSure(p.URL) {
			o.adresse, o.charge, o.erreur = p.URL, true, 0
			o.faire(func() { o.vue.direTexte(5, p.URL) })
			f.direOnglets()
		}
	case "choisir":
		f.ici = o
		f.placer()
		f.direOnglets()
	case "fermer":
		f.fermer(o)
	case "reculer":
		o.faire(func() { o.vue.appeler(40) })
	case "avancer":
		o.faire(func() { o.vue.appeler(41) })
	case "recharger":
		o.faire(func() { o.vue.appeler(31) })
	case "arreter":
		o.faire(func() { o.vue.appeler(43) })
	case "muet":
		o.faire(func() {
			if v := o.vue.comme(idVue8); v != nil {
				v.appeler(84, map[bool]uintptr{true: 1}[p.Oui])
				v.appeler(2)
			}
		})
	case "plein":
		f.pleinEcran(!f.plein)
	case "figer", "couleur":
		f.photographier(o, p.M)
	}
}

func (f *fenetreWeb) echelle() float64 {
	d, _, _ := pDpiFenetre.Call(f.hwnd)
	return float64(max(d, 96)) / 96
}

// naviguer ouvre la fenêtre du navigateur, et attend qu'on la ferme.
func naviguer(jeton, adresse string) {
	runtime.LockOSThread()
	// son propre journal : une fenêtre qui s'arrête d'un coup y laisse la raison
	if j, err := os.Create(filepath.Join(dossier(), "navigateur.txt")); err == nil {
		log.SetOutput(j)
		debug.SetCrashOutput(j, debug.CrashOptions{})
	}
	windows.CoInitializeEx(0, windows.COINIT_APARTMENTTHREADED)
	f := &fenetreWeb{jeton: jeton, travaux: make(chan func(), 64), montree: true, aOuvrir: adresse}
	inst, _, _ := pGetModule.Call(0)
	icone, _, _ := pLoadImage.Call(inst, 1, 1, 0, 0, 0x40)
	fleche, _, _ := pLoadCursor.Call(0, 32512)
	fond := uintptr(0xffffff)
	if modeSombre() {
		fond = 0x191310
	}
	brosse, _, _ := pCreateBrosse.Call(fond)
	proc := windows.NewCallback(func(h, msg, wp, lp uintptr) uintptr {
		switch msg {
		case 0x5: // WM_SIZE
			if f.uiCtl != nil && wp != 1 {
				var r rect
				pClientRect.Call(f.hwnd, uintptr(unsafe.Pointer(&r)))
				f.uiCtl.appeler(6, uintptr(unsafe.Pointer(&r)))
				if f.plein {
					f.placer()
				}
			}
			return 0
		case 0x3: // WM_MOVE
			for _, o := range f.onglets {
				if o.ctl != nil {
					o.ctl.appeler(23)
				}
			}
			if f.uiCtl != nil {
				f.uiCtl.appeler(23)
			}
			return 0
		case 0x6: // WM_ACTIVATE
			if wp&0xffff != 0 && f.uiCtl != nil {
				if f.montree && f.ici != nil && f.ici.ctl != nil {
					f.ici.ctl.appeler(12, 0)
				} else {
					f.uiCtl.appeler(12, 0)
				}
			}
			return 0
		case 0x2e0: // WM_DPICHANGED : l'écran où on vient d'arriver n'a pas la même finesse
			r := *(**rect)(unsafe.Pointer(&lp))
			pSetPos.Call(h, 0, uintptr(r.g), uintptr(r.h), uintptr(r.d-r.g), uintptr(r.b-r.h), 0x14)
			return 0
		case msgTravail:
			for len(f.travaux) > 0 {
				(<-f.travaux)()
			}
			return 0
		case msgDetruire:
			pPostQuit.Call(0)
			return 0
		}
		r, _, _ := pDefWindowProc.Call(h, msg, wp, lp)
		return r
	})
	// la même classe que nos autres fenêtres : relancer l'appli la retrouve et la remet devant
	c := classeFenetre{proc: proc, instance: inst, icone: icone, petite: icone, curseur: fleche, fond: brosse, nom: u16("webview")}
	c.taille = uint32(unsafe.Sizeof(c))
	if r, _, err := pRegisterClass.Call(uintptr(unsafe.Pointer(&c))); r == 0 {
		log.Print("classe : ", err)
	}
	cadre := classeFenetre{proc: windows.NewCallback(func(h, msg, wp, lp uintptr) uintptr { r, _, _ := pDefWindowProc.Call(h, msg, wp, lp); return r }), instance: inst, curseur: fleche, fond: brosse, nom: u16("EchoPage")}
	cadre.taille = uint32(unsafe.Sizeof(cadre))
	pRegisterClass.Call(uintptr(unsafe.Pointer(&cadre)))

	dpi, _, _ := pGetDpiForSystem.Call()
	ecranL, _, _ := pMetrique.Call(0)
	ecranH, _, _ := pMetrique.Call(1)
	l, h := min(1240*dpi/96, ecranL*94/100), min(800*dpi/96, ecranH*90/100)
	var err error
	f.hwnd, _, err = pCreateWindow.Call(0, uintptr(unsafe.Pointer(c.nom)), uintptr(unsafe.Pointer(u16(titres["navigateur"]))), styleFenetre, (ecranL-l)/2, (ecranH-h)/2, l, h, 0, 0, inst, 0)
	if f.hwnd == 0 {
		log.Print("fenêtre : ", err)
	}
	if modeSombre() {
		oui := int32(1)
		pDwmAttribut.Call(f.hwnd, 20, uintptr(unsafe.Pointer(&oui)), 4) // la barre de titre aussi
	}
	f.cadre, _, _ = pCreateWindow.Call(0, uintptr(unsafe.Pointer(cadre.nom)), 0, 0x40000000|0x4000000|0x2000000, 0, 0, 10, 10, f.hwnd, 0, inst, 0)
	pShowWindow.Call(f.hwnd, 5)

	rater := func(quoi string, r uintptr) {
		log.Printf("navigateur, %s : %x", quoi, uint32(r))
		commun.Alerte(titres["navigateur"], "Il manque un composant de Windows : installe « Microsoft Edge WebView2 Runtime » depuis le site de Microsoft, puis relance l'application.")
		pPostQuit.Call(1)
	}
	environnement := func(dossierDonnees string, suite func(*com)) {
		r, err := webviewloader.CreateCoreWebView2EnvironmentWithOptions(nil, u16(filepath.Join(dossier(), dossierDonnees)), 0, quand(func(erreur, e uintptr) {
			if int32(erreur) < 0 || e == 0 {
				rater(dossierDonnees, erreur)
				return
			}
			log.Print("moteur prêt : ", dossierDonnees)
			enCom(e).appeler(1)
			suite(enCom(e))
		}))
		if err != nil || int32(r) < 0 {
			rater(fmt.Sprint(dossierDonnees, " ", err), r)
		}
	}
	environnement("sites", func(e *com) {
		f.web = e
		environnement("fenetre-navigateur", func(e *com) {
			e.appeler(3, f.hwnd, quand(func(erreur, ctl uintptr) {
				if int32(erreur) < 0 || ctl == 0 {
					rater("interface", erreur)
					return
				}
				log.Print("interface prête")
				f.uiCtl = enCom(ctl)
				f.uiCtl.appeler(1)
				f.ui = f.uiCtl.objet(25)
				if r := f.ui.objet(3); r != nil {
					r.appeler(14, 0) // pas de menu ni d'outils : c'est une appli, pas une page
					r.appeler(12, 0)
					r.appeler(10, 0)
				}
				f.ui.ecouter(34, func(_, a *com) {
					if strings.HasPrefix(a.texte(3), "http://127.0.0.1:"+portLocal+"/") {
						f.recevoir(a.texte(4))
					}
				})
				// notre interface ne quitte jamais le noyau, même si un lien l'y invite
				f.ui.ecouter(7, func(_, a *com) {
					if !strings.HasPrefix(a.texte(3), "http://127.0.0.1:"+portLocal+"/") {
						a.appeler(8, 1)
					}
				})
				f.ui.ecouter(44, func(_, a *com) { a.appeler(6, 1) })
				var r rect
				pClientRect.Call(f.hwnd, uintptr(unsafe.Pointer(&r)))
				f.uiCtl.appeler(6, uintptr(unsafe.Pointer(&r)))
				f.uiCtl.appeler(4, 1)
				f.ui.direTexte(5, "http://127.0.0.1:"+portLocal+"/entrer?"+url.Values{"jeton": {jeton}, "app": {"navigateur"}}.Encode())
				f.uiCtl.appeler(12, 0)
				log.Print("interface demandée")
			}))
		})
	})

	var m message
	for {
		r, _, _ := pGetMessage.Call(uintptr(unsafe.Pointer(&m)), 0, 0, 0)
		if int32(r) <= 0 {
			log.Print("fin : ", int32(r), " ", m.wp)
			return
		}
		pTranslate.Call(uintptr(unsafe.Pointer(&m)))
		pDispatch.Call(uintptr(unsafe.Pointer(&m)))
	}
}
