package main

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	"log"
	"math"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"sync/atomic"
	"time"
	"unsafe"

	"echo-maps/commun"

	"github.com/jchv/go-webview2/webviewloader"
	"golang.org/x/sys/windows"
)

// Navigateur for Windows : une fenêtre, et un seul moteur WebView2 pour tout. Une vue montre notre interface, servie par le noyau ; elle occupe toute la
// fenêtre. Les autres montrent les pages du web, une par onglet, posées dessus, sous la rangée des onglets. L'interface a son propre profil :
// aucun site ne peut approcher le jeton du noyau. Rien d'elle ne peut passer devant une page : pour montrer quelque chose, c'est la page qui descend, comme un store.

var (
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
	pDwmImage     = dwmapi.NewProc("DwmFlush")
	pSetTimer     = user32.NewProc("SetTimer")
	pDestroy      = user32.NewProc("DestroyWindow")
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
	idVue3     = "A0D6DF20-3B92-416D-AA0C-437A9C727857"
	idVue13    = "F75F09A8-667E-4983-88D6-C8773F315E84"
	idEnv10    = "EE0EB9DF-6F12-46CE-B53F-3F47B9C928E0"
	idProfil3  = "B188E659-5685-4E05-BDBA-FC640E0F1992"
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
	cadre    uintptr // la fenêtre où vit sa page
	ctl, vue *com
	attente  []func() // ce qu'on lui a demandé avant qu'il soit prêt
	pret     bool
	ferme    bool
	charge   bool
	montre   bool
	dort     bool
	quitte   time.Time // depuis quand on ne le regarde plus
	icone    string
	adresse  string // à défaut de celle de la vue, pas encore prête
	erreur   int32
	cherche  string // le mot cherché dans la page
	trouve   bool
}

type fenetreWeb struct {
	hwnd      uintptr
	ui, uiCtl *com
	web       *com
	onglets   []*onglet
	ici       *onglet // celui qu'on a choisi
	devant    *onglet // celui dont la page est devant : l'ancien, le temps que le nouveau se dessine
	suivant   int
	store     float64      // de combien la page est descendue, en points de l'interface
	ouvert    bool         // l'interface montre quelque chose dessous, et a le clavier
	course    atomic.Int32 // la dernière descente demandée
	enRoute   atomic.Bool
	reduite   bool
	plein     bool
	avant     rect
	style     uintptr
	aOuvrir   string
	aDire     bool
	traqueurs bool
	equipe    bool // les extensions ont été données au moteur

	numero          int
	questions       map[int]reponse
	telechargements []*telechargement
	fichiersADire   bool
	miennes         map[string]bool // les extensions que nous avons installées
	essayees        map[string]bool
	petit           petitMenu
	inst            uintptr
	travaux         chan func()
}

const (
	styleFenetre = 0xCF0000 | 0x2000000 // WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN
	msgTravail   = 0x8002
	dureeStore   = .6
	hautRangee   = 56 // la rangée des onglets, en points ; la même que dans navigateur.css

	sansTaille, sansPlace, sansOrdre, sansActiver, montrer, cacher = 1, 2, 4, 0x10, 0x40, 0x80
)

func (f *fenetreWeb) envoyer(v map[string]any) {
	b, err := json.Marshal(v)
	if err == nil && f.ui != nil {
		f.ui.direTexte(32, string(b)) // PostWebMessageAsJson
	}
}

// direOnglets : une page qui arrive change dix fois en un instant ; l'interface ne reçoit que le résultat.
func (f *fenetreWeb) direOnglets() {
	if f.aDire || f.ui == nil {
		return
	}
	f.aDire = true
	f.travailler(func() {
		f.aDire = false
		l := []map[string]any{}
		for _, o := range f.onglets {
			x := map[string]any{"id": o.id, "url": o.adresse, "titre": "", "charge": o.charge, "erreur": o.erreur}
			if o.vue != nil {
				if u := o.vue.texte(4); u != "" && u != "about:blank" {
					o.adresse = u
					x["url"] = u
				}
				x["titre"], x["recule"], x["avance"] = o.vue.texte(48), o.vue.entier(38) != 0, o.vue.entier(39) != 0
				x["son"] = o.joue()
				if o == f.ici {
					x["zoom"] = o.zoom()
				}
			}
			l = append(l, x)
		}
		ici := 0
		if f.ici != nil {
			ici = f.ici.id
		}
		f.envoyer(map[string]any{"m": "onglets", "l": l, "ici": ici})
	})
}

func (o *onglet) joue() bool {
	v := o.vue.comme(idVue8)
	if v == nil {
		return false
	}
	defer v.appeler(2)
	return v.entier(87) != 0
}

// fautes : ce que l'interface explique elle-même, à la place de la page. Les mêmes que FAUTES dans navigateur.js.
func (o *onglet) aVoir() bool {
	return o != nil && o.adresse != "" && !(o.erreur == -1 || o.erreur >= 1 && o.erreur <= 13)
}

func (f *fenetreWeb) cadreDe() rect {
	var r rect
	pClientRect.Call(f.hwnd, uintptr(unsafe.Pointer(&r)))
	if !f.plein {
		e := f.echelle()
		h := r.b - int32(hautRangee*e+.5)
		r.h = int32((hautRangee+f.store)*e + .5)
		r.b = r.h + h // la page garde sa taille : son bas sort de la fenêtre
	}
	return r
}

// placer met la page choisie à sa place. Celle qu'on quitte reste devant le temps que la nouvelle se dessine : jamais de blanc entre les deux.
func (f *fenetreWeb) placer() {
	if f.reduite {
		return
	}
	o := f.ici
	if !o.aVoir() {
		o = nil
	}
	if o != nil {
		r := f.cadreDe()
		ordre := uintptr(0) // devant
		if f.devant != nil && f.devant != o && f.devant.montre && o.vue != nil {
			ordre = 1 // dessous
		}
		pSetPos.Call(o.cadre, ordre, uintptr(r.g), uintptr(r.h), uintptr(r.d-r.g), uintptr(r.b-r.h), sansActiver|montrer)
		if o.ctl != nil {
			b := rect{0, 0, r.d - r.g, r.b - r.h}
			o.ctl.appeler(6, uintptr(unsafe.Pointer(&b)))
			o.ctl.appeler(4, 1)
		}
		o.montre, o.dort = true, false
		if ordre == 1 {
			time.AfterFunc(90*time.Millisecond, func() { f.travailler(f.relever) })
			return
		}
	}
	f.relever()
}

// relever passe devant la page choisie, et cache les autres.
func (f *fenetreWeb) relever() {
	avant := f.devant
	f.devant = nil
	if f.ici.aVoir() && f.ici.montre {
		f.devant = f.ici
		pSetPos.Call(f.ici.cadre, 0, 0, 0, 0, 0, sansActiver|sansPlace|sansTaille)
	}
	for _, o := range f.onglets {
		if o != f.devant && o.montre {
			o.cacher()
		}
	}
	if f.devant != avant && !f.ouvert {
		f.clavier()
	}
}

// clavier le donne à ce qu'on regarde : la page, ou notre interface.
func (f *fenetreWeb) clavier() {
	if !f.ouvert && f.devant != nil && f.devant.ctl != nil {
		f.devant.ctl.appeler(12, 0)
	} else if f.uiCtl != nil {
		f.uiCtl.appeler(12, 0)
	}
}

func (o *onglet) cacher() {
	o.montre, o.quitte = false, time.Now()
	pSetPos.Call(o.cadre, 0, 0, 0, 0, 0, sansActiver|sansPlace|sansTaille|sansOrdre|cacher)
	if o.ctl != nil {
		o.ctl.appeler(4, 0)
	}
}

// reduire : une fenêtre qu'on ne voit plus ne dessine plus rien.
func (f *fenetreWeb) reduire(oui bool) {
	if f.reduite == oui {
		return
	}
	f.reduite = oui
	if f.uiCtl != nil {
		f.uiCtl.appeler(4, map[bool]uintptr{false: 1}[oui])
	}
	if !oui {
		f.placer()
		return
	}
	for _, o := range f.onglets {
		if o.montre {
			o.cacher()
		}
	}
}

// veiller endort les pages qu'on n'a pas regardées depuis une minute : elles ne calculent plus et rendent leur mémoire. Elles se réveillent d'elles-mêmes.
func (f *fenetreWeb) veiller() {
	for _, o := range f.onglets {
		if o.vue == nil || o.montre || o.dort || o.charge || time.Since(o.quitte) < time.Minute || o.joue() || f.telecharge(o) {
			continue
		}
		if v := o.vue.comme(idVue3); v != nil {
			v.appeler(68, quand(func(_, oui uintptr) { o.dort = oui != 0 && !o.montre }))
			v.appeler(2)
		}
	}
}

// descendre amène le store à cette hauteur, une position par image de l'écran. Il découvre l'interface, qui est déjà en place dessous.
func (f *fenetreWeb) descendre(h float64) {
	n, de, debut, w, z := f.course.Add(1), f.store, time.Now(), 19.0, .84 // le même ressort que STORE dans navigateur.js
	if h < de {
		w, z = 25, .999
	}
	bouger := func() {
		f.enRoute.Store(false)
		t := time.Since(debut).Seconds()
		if n != f.course.Load() {
			return
		}
		if f.store = h; t < dureeStore {
			d := w * math.Sqrt(1-z*z)
			f.store = h + (de-h)*math.Exp(-z*w*t)*(math.Cos(d*t)+z*w/d*math.Sin(d*t))
		}
		if o := f.devant; o != nil && !f.plein {
			r := f.cadreDe()
			pSetPos.Call(o.cadre, 0, uintptr(r.g), uintptr(r.h), 0, 0, sansActiver|sansOrdre|sansTaille)
			if t >= dureeStore && o.ctl != nil {
				o.ctl.appeler(23) // les listes et les infobulles de la page suivent
			}
		}
	}
	go func() {
		for n == f.course.Load() && time.Since(debut).Seconds() < dureeStore+.05 {
			pDwmImage.Call()
			if f.enRoute.CompareAndSwap(false, true) {
				f.travailler(bouger)
			}
		}
	}()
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
	if !o.pret {
		o.attente = append(o.attente, g)
		return
	}
	g()
}

// ouvrir ajoute un onglet. pour : une page a demandé cette fenêtre, et attend de pouvoir lui parler (une connexion à un compte, par exemple).
func (f *fenetreWeb) ouvrir(adresse string, devant bool, pour func(*com)) *onglet {
	f.suivant++
	o := &onglet{id: f.suivant, adresse: adresse, charge: adresse != "" || pour != nil}
	i := len(f.onglets)
	for j, x := range f.onglets {
		if x == f.ici && pour != nil {
			i = j + 1 // à côté de la page qui l'a ouvert
		}
	}
	f.onglets = append(f.onglets[:i:i], append([]*onglet{o}, f.onglets[i:]...)...)
	if devant {
		f.ici = o
	}
	o.quitte = time.Now()
	o.cadre, _, _ = pCreateWindow.Call(0, uintptr(unsafe.Pointer(u16("EchoPage"))), 0, 0x40000000|0x4000000|0x2000000, 0, 0, 800, 600, f.hwnd, 0, f.inst, 0)
	f.web.appeler(3, o.cadre, quand(func(erreur, ctl uintptr) {
		c := enCom(ctl)
		if int32(erreur) < 0 || c == nil || o.ferme {
			if c != nil {
				c.appeler(24)
			}
			return
		}
		c.appeler(1)
		if o.id == 1 {
			etape("première page")
		}
		o.ctl = c
		o.vue = c.objet(25)
		f.preparer(o)
		if f.ici == o {
			f.placer()
		} else {
			o.ctl.appeler(4, 0)
		}
		if f.devant == o {
			f.clavier()
		}
		if !f.equipe {
			f.equipe = true
			f.extensions()
		}
		o.vue.appeler(27, uintptr(unsafe.Pointer(u16(googleSansBarre))), quand(func(_, _ uintptr) {
			if o.ferme {
				return
			}
			if pour != nil {
				pour(o.vue)
			} else if pageSure(adresse) {
				o.vue.direTexte(5, adresse)
			}
			for _, g := range o.attente {
				g()
			}
			o.attente = nil
			o.pret = true
		}))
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
	f.oublierQuestions(o)
	if f.plein {
		f.pleinEcran(false)
	}
	f.placer()
	f.direOnglets()
	// sa page reste là tant que la suivante n'est pas dessinée
	time.AfterFunc(150*time.Millisecond, func() {
		f.travailler(func() {
			if f.devant == o {
				f.relever()
			}
			if f.telecharge(o) { // elle attend, cachée
				if o.ctl != nil {
					o.ctl.appeler(4, 0)
				}
				pShowWindow.Call(o.cadre, 0)
				return
			}
			o.detruire()
		})
	})
}

func (o *onglet) detruire() {
	if o.ctl != nil {
		o.ctl.appeler(24)
	}
	pDestroy.Call(o.cadre)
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
		c.appeler(2)
	}
	f.filtrer(o)
	f.demandes(o)
	v.ecouter(7, func(_, a *com) { // une navigation commence
		o.charge, o.erreur = true, 0
		f.oublierQuestions(o)
		if f.ici == o && !o.montre {
			f.placer()
		}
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
		if f.ici == o {
			f.placer()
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
			f.placer()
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
				f.envoyer(map[string]any{"m": "icone", "id": o.id, "icone": o.icone})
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

// googleSansBarre : la nôtre fait déjà ce travail. Sur ses pages de résultats, celle de Google disparaît avant même d'être dessinée. La même que dans Toile.kt.
const googleSansBarre = `if(top===self&&/(^|\.)google\.[a-z.]{2,6}$/.test(location.hostname)&&location.pathname==='/search'){const s=new CSSStyleSheet();s.replaceSync('form[role=search],header:has(form[role=search]),body *:has(>*>#searchform){display:none!important}');document.adoptedStyleSheets=[...document.adoptedStyleSheets,s]}`

// filtrer règle ce que Windows arrête : les traqueurs et leurs publicités, partout, ou seulement les plus connus. C'est la liste d'Edge.
func (f *fenetreWeb) filtrer(o *onglet) {
	v := o.vue.comme(idVue13)
	if v == nil {
		return
	}
	defer v.appeler(2)
	if p := v.objet(105); p != nil {
		if p3 := p.comme(idProfil3); p3 != nil {
			p3.appeler(14, map[bool]uintptr{true: 3, false: 2}[f.traqueurs])
			p3.appeler(2)
		}
		p.appeler(2)
	}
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
	return map[int32]string{'T': "nouveau", 'W': "fermer", 'L': "adresse", 'K': "adresse", 'D': "favori", 'H': "historique", 'F': "trouver", 'J': "telechargements"}[v]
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

// travailler fait g une fois l'évènement en cours terminé, sur le fil de la fenêtre.
func (f *fenetreWeb) travailler(g func()) {
	f.travaux <- g
	pPostMessage.Call(f.hwnd, msgTravail, 0, 0)
}

// recevoir : un ordre de notre interface.
func (f *fenetreWeb) recevoir(b string) {
	var p struct {
		M, URL, Quoi, Ext string
		ID, N             int
		H, V              float64
		Oui               bool
		Texte, Secret     string
		L                 []ligneMenu
	}
	if json.Unmarshal([]byte(b), &p) != nil {
		return
	}
	o := f.onglet(p.ID)
	if o == nil {
		o = f.ici
	}
	switch p.M {
	case "pret":
		etape("interface")
		f.envoyer(map[string]any{"m": "bonjour", "deja": len(f.onglets) > 0})
		f.direOnglets()
		for _, o := range f.onglets {
			f.envoyer(map[string]any{"m": "icone", "id": o.id, "icone": o.icone})
		}
		if f.petit.hwnd == 0 {
			f.preparerMenu()
		}
	case "nouveau":
		if p.URL == "" || pageSure(p.URL) {
			f.ouvrir(p.URL, p.Oui, nil)
		}
	case "store": // l'interface a quelque chose à montrer sous la rangée, haut comme ça ; 0 : plus rien
		change := (p.H > 0) != f.ouvert
		f.ouvert = p.H > 0
		if change {
			f.clavier()
		}
		f.descendre(max(0, min(p.H, 2000)))
	case "repondre":
		f.repondre(p.N, reponse{Oui: p.Oui, Texte: p.Texte, Secret: p.Secret, Ecartee: p.Quoi == "ecartee"})
	case "telechargement":
		f.agirFichier(p.N, p.Quoi)
	case "extension":
		f.agirExtension(p.Ext, p.Quoi)
	case "menu":
		for i := range p.L {
			p.L[i].faire = func() { f.envoyer(map[string]any{"m": "choisi", "n": p.N, "i": i}) }
		}
		f.menu(p.L, nil)
	case "defaut": // la page des Paramètres de Windows où l'on choisit son navigateur
		if err := windows.ShellExecute(0, nil, u16("ms-settings:defaultapps?registeredAppMachine=Echo-navigateur"), nil, nil, windows.SW_SHOWNORMAL); err != nil {
			log.Print("paramètres : ", err)
		}
	case "oublier-donnees":
		if q := f.profil(idProfil2); q != nil {
			q.appeler(12, quand(func(_, _ uintptr) { q.appeler(2) }))
		}
	case "traqueurs":
		f.traqueurs = p.Oui
		for _, o := range f.onglets {
			if o.vue != nil {
				f.filtrer(o)
			}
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
			f.placer()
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
	case "trouver":
		o.faire(func() { f.chercherDans(o, p.Texte, p.Quoi) })
	case "zoom":
		o.faire(func() { o.zoomer(p.V); f.direOnglets() })
	case "imprimer":
		o.faire(func() {
			if v := o.vue.comme(idVue16); v != nil {
				v.appeler(114, 0) // l'aperçu
				v.appeler(2)
			}
		})
	}
}

func (f *fenetreWeb) echelle() float64 {
	d, _, _ := pDpiFenetre.Call(f.hwnd)
	return float64(max(d, 96)) / 96
}

var lance = time.Now()

// etape note dans le journal le temps qu'il a fallu pour en arriver là : c'est là qu'on regarde quand l'appli s'ouvre lentement.
func etape(quoi string) { log.Printf("%s : %d ms", quoi, time.Since(lance).Milliseconds()) }

// creerDansNotreProfil crée une vue de notre interface, à l'écart du profil des sites. Faux si ce WebView2 ne connaît pas les profils.
func (f *fenetreWeb) creerDansNotreProfil(parent, suite uintptr) bool {
	e := f.web.comme(idEnv10)
	if e == nil {
		return false
	}
	defer e.appeler(2)
	o := e.objet(20)
	if o == nil {
		return false
	}
	defer o.appeler(2)
	o.direTexte(4, "interface")
	return int32(e.appeler(21, parent, uintptr(unsafe.Pointer(o)), suite)) >= 0
}

// naviguer ouvre la fenêtre du navigateur, et attend qu'on la ferme.
// Une adresse demandée part tout de suite, sans attendre l'interface.
func naviguer(jeton, adresse string) {
	runtime.LockOSThread()
	// son propre journal : une fenêtre qui s'arrête d'un coup y laisse la raison
	if j, err := os.Create(filepath.Join(dossier(), "navigateur.txt")); err == nil {
		log.SetOutput(j)
		debug.SetCrashOutput(j, debug.CrashOptions{})
	}
	etape("fenêtre")
	windows.CoInitializeEx(0, windows.COINIT_APARTMENTTHREADED)
	f := &fenetreWeb{travaux: make(chan func(), 256), aOuvrir: adresse, traqueurs: true, questions: map[int]reponse{}, miennes: map[string]bool{}, essayees: map[string]bool{}}
	inst, _, _ := pGetModule.Call(0)
	f.inst = inst
	icone, _, _ := pLoadImage.Call(inst, 1, 1, 0, 0, 0x40)
	fleche, _, _ := pLoadCursor.Call(0, 32512)
	fond := uintptr(0xfaf7f6) // --cote dans base.css, à l'envers
	if modeSombre() {
		fond = 0x191310
	}
	brosse, _, _ := pCreateBrosse.Call(fond)
	proc := windows.NewCallback(func(h, msg, wp, lp uintptr) uintptr {
		switch msg {
		case 0x5: // WM_SIZE
			if f.reduire(wp == 1); wp != 1 {
				if f.uiCtl != nil {
					var r rect
					pClientRect.Call(f.hwnd, uintptr(unsafe.Pointer(&r)))
					f.uiCtl.appeler(6, uintptr(unsafe.Pointer(&r)))
				}
				f.placer()
			}
			return 0
		case 0x113: // WM_TIMER
			f.veiller()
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
			if wp&0xffff != 0 {
				f.clavier()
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
		case 0x10: // WM_CLOSE
			if f.telecharge(nil) && f.ui != nil {
				if f.reduite {
					pShowWindow.Call(h, 9) // SW_RESTORE : la question se voit
				}
				f.demander(f.ici, map[string]any{"sorte": "fermer"}, func(r reponse) {
					if r.Oui {
						pDestroy.Call(h)
					}
				})
				return 0
			}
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
	blanc, _, _ := pCreateBrosse.Call(0xffffff)
	cadre := classeFenetre{proc: windows.NewCallback(func(h, msg, wp, lp uintptr) uintptr { r, _, _ := pDefWindowProc.Call(h, msg, wp, lp); return r }), instance: inst, curseur: fleche, fond: blanc, nom: u16("EchoPage")}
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
	// la barre de titre et la rangée des onglets ne font qu'une surface (Windows 11) ; le titre, de la même couleur, s'y efface
	for _, quoi := range []uintptr{35, 36} {
		c := uint32(fond)
		pDwmAttribut.Call(f.hwnd, quoi, uintptr(unsafe.Pointer(&c)), 4)
	}
	pShowWindow.Call(f.hwnd, 5)
	pSetTimer.Call(f.hwnd, 1, 15000, 0)

	rater := func(quoi string, r uintptr) {
		log.Printf("navigateur, %s : %x", quoi, uint32(r))
		commun.Alerte(titres["navigateur"], "Il manque un composant de Windows : installe « Microsoft Edge WebView2 Runtime » depuis le site de Microsoft, puis relance l'application.")
		pPostQuit.Call(1)
	}
	reglages := optionsMoteur()
	environnement := func(dossierDonnees string, suite func(*com)) {
		r, err := webviewloader.CreateCoreWebView2EnvironmentWithOptions(nil, u16(filepath.Join(dossier(), dossierDonnees)), reglages, quand(func(erreur, e uintptr) {
			if int32(erreur) < 0 || e == 0 {
				rater(dossierDonnees, erreur)
				return
			}
			enCom(e).appeler(1)
			suite(enCom(e))
		}))
		if err != nil || int32(r) < 0 {
			rater(fmt.Sprint(dossierDonnees, " ", err), r)
		}
	}
	// notre interface, dans son profil à elle
	interfacer := func(erreur, ctl uintptr) {
		if int32(erreur) < 0 || ctl == 0 {
			rater("interface", erreur)
			return
		}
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
		f.placer() // la page, arrivée la première, repasse devant
		f.ui.direTexte(5, "http://127.0.0.1:"+portLocal+"/entrer?"+url.Values{"jeton": {jeton}, "app": {"navigateur"}}.Encode())
	}
	environnement("sites", func(e *com) {
		etape("moteur")
		f.web = e
		if pageSure(f.aOuvrir) {
			f.ouvrir(f.aOuvrir, true, nil)
		}
		if f.creerDansNotreProfil(f.hwnd, quand(interfacer)) {
			return
		}
		// un vieux WebView2, sans profils : un deuxième moteur les sépare
		environnement("fenetre-navigateur", func(e *com) { e.appeler(3, f.hwnd, quand(interfacer)) })
	})

	var m message
	for {
		r, _, _ := pGetMessage.Call(uintptr(unsafe.Pointer(&m)), 0, 0, 0)
		if int32(r) <= 0 {
			return
		}
		pTranslate.Call(uintptr(unsafe.Pointer(&m)))
		pDispatch.Call(uintptr(unsafe.Pointer(&m)))
	}
}
