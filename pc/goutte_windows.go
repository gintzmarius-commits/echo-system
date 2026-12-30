package main

import (
	"bytes"
	_ "embed"
	"errors"
	"fmt"
	"image"
	_ "image/jpeg"
	_ "image/png"
	"log"
	"math"
	"runtime"
	"strings"
	"sync/atomic"
	"syscall"
	"time"
	"unicode"
	"unicode/utf16"
	"unsafe"

	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/registry"
)

var (
	gdi32  = windows.NewLazySystemDLL("gdi32.dll")
	d2d1   = windows.NewLazySystemDLL("d2d1.dll")
	dwrite = windows.NewLazySystemDLL("dwrite.dll")
	dwmapi = windows.NewLazySystemDLL("dwmapi.dll")
	winmm  = windows.NewLazySystemDLL("winmm.dll")
	ntdll  = windows.NewLazySystemDLL("ntdll.dll")

	pGetDC            = user32.NewProc("GetDC")
	pReleaseDC        = user32.NewProc("ReleaseDC")
	pUpdateLayered    = user32.NewProc("UpdateLayeredWindow")
	pPeekMessage      = user32.NewProc("PeekMessageW")
	pMsgWait          = user32.NewProc("MsgWaitForMultipleObjectsEx")
	pSetCapture       = user32.NewProc("SetCapture")
	pReleaseCapture   = user32.NewProc("ReleaseCapture")
	pParametres       = user32.NewProc("SystemParametersInfoW")
	pLoadCursor       = user32.NewProc("LoadCursorW")
	pAffinite         = user32.NewProc("SetWindowDisplayAffinity")
	pCreateDC         = gdi32.NewProc("CreateCompatibleDC")
	pDeleteDC         = gdi32.NewProc("DeleteDC")
	pCreateDIB        = gdi32.NewProc("CreateDIBSection")
	pSelectObject     = gdi32.NewProc("SelectObject")
	pDeleteObject     = gdi32.NewProc("DeleteObject")
	pBitBlt           = gdi32.NewProc("BitBlt")
	pGdiFlush         = gdi32.NewProc("GdiFlush")
	pD2DCreateFactory = d2d1.NewProc("D2D1CreateFactory")
	pDWCreateFactory  = dwrite.NewProc("DWriteCreateFactory")
	pDwmFlush         = dwmapi.NewProc("DwmFlush")
	pPlaySound        = winmm.NewProc("PlaySoundW")
	pEtatNotif        = shell32.NewProc("SHQueryUserNotificationState")
	pQueryWnf         = ntdll.NewProc("NtQueryWnfStateData")

	//go:embed fonte/titre.ttf
	fonteTitre []byte
	//go:embed fonte/texte.ttf
	fonteTexte []byte
)

/* ---- Une image que Windows et nous partageons */

type toile struct {
	dc, dib, ancien uintptr
	l, h            int
	px              []byte // BGRA, de haut en bas
}

func nouvelleToile(l, h int) (*toile, error) {
	type entete struct {
		taille               uint32
		l, h                 int32
		plans, bits          uint16
		compression, octets  uint32
		ppx, ppy             int32
		couleurs, importants uint32
	}
	e := entete{l: int32(l), h: int32(-h), plans: 1, bits: 32}
	e.taille = uint32(unsafe.Sizeof(e))
	t := &toile{l: l, h: h}
	t.dc, _, _ = pCreateDC.Call(0)
	var p unsafe.Pointer
	t.dib, _, _ = pCreateDIB.Call(t.dc, uintptr(unsafe.Pointer(&e)), 0, uintptr(unsafe.Pointer(&p)), 0, 0)
	if t.dc == 0 || t.dib == 0 {
		return nil, errors.New("image refusée par Windows")
	}
	t.ancien, _, _ = pSelectObject.Call(t.dc, t.dib)
	t.px = unsafe.Slice((*byte)(p), l*h*4)
	return t, nil
}
func (t *toile) liberer() {
	pSelectObject.Call(t.dc, t.ancien)
	pDeleteObject.Call(t.dib)
	pDeleteDC.Call(t.dc)
}

/* ---- Le texte : Direct2D sait dessiner les emojis en couleur */

type com struct{ methodes *[160]uintptr }

//go:uintptrescapes
func (c *com) appeler(i int, args ...uintptr) uintptr {
	r, _, _ := syscall.SyscallN(c.methodes[i], append([]uintptr{uintptr(unsafe.Pointer(c))}, args...)...)
	return r
}

//go:uintptrescapes
func (c *com) essayer(quoi string, i int, args ...uintptr) error {
	if r := int32(c.appeler(i, args...)); r < 0 {
		return fmt.Errorf("%s : %#x", quoi, uint32(r))
	}
	return nil
}

type plume struct {
	surface *com            // ID2D1DCRenderTarget
	formats map[string]*com // par police, taille et disposition
	dw      *com            // IDWriteFactory5
	polices map[string]*com // collections : une police chacune
}

func nouvellePlume() (*plume, error) {
	p := &plume{formats: map[string]*com{}, polices: map[string]*com{}}
	idD2D := windows.GUID{Data1: 0x06152247, Data2: 0x6f50, Data3: 0x465a, Data4: [8]byte{0x92, 0x45, 0x11, 0x8b, 0xfd, 0x3b, 0x60, 0x07}}
	idDW := windows.GUID{Data1: 0x958db99a, Data2: 0xbe2a, Data3: 0x4f09, Data4: [8]byte{0xaf, 0x7d, 0x65, 0x18, 0x98, 0x03, 0xd1, 0xd3}}
	var d2d, chargeur *com
	if r, _, _ := pD2DCreateFactory.Call(0, uintptr(unsafe.Pointer(&idD2D)), 0, uintptr(unsafe.Pointer(&d2d))); int32(r) < 0 {
		return nil, fmt.Errorf("Direct2D : %#x", uint32(r))
	}
	if r, _, _ := pDWCreateFactory.Call(0, uintptr(unsafe.Pointer(&idDW)), uintptr(unsafe.Pointer(&p.dw))); int32(r) < 0 {
		return nil, fmt.Errorf("DirectWrite : %#x", uint32(r))
	}
	// D2D1_RENDER_TARGET_PROPERTIES : par défaut, B8G8R8A8 prémultiplié, 96 points par pouce
	props := struct {
		genre, format, alpha uint32
		dx, dy               float32
		usage, niveau        uint32
	}{0, 87, 1, 96, 96, 0, 0}
	if err := d2d.essayer("surface de dessin", 16, uintptr(unsafe.Pointer(&props)), uintptr(unsafe.Pointer(&p.surface))); err != nil {
		return nil, err
	}
	if err := p.dw.essayer("chargeur de polices", 44, uintptr(unsafe.Pointer(&chargeur))); err != nil {
		return nil, err
	}
	if err := p.dw.essayer("enregistrement du chargeur", 13, uintptr(unsafe.Pointer(chargeur))); err != nil {
		return nil, err
	}
	for nom, b := range map[string][]byte{"Echo Titre": fonteTitre, "Echo Texte": fonteTexte} {
		var fichier, bati, ensemble, collection *com
		err := errors.Join(
			chargeur.essayer("police", 4, uintptr(unsafe.Pointer(p.dw)), uintptr(unsafe.Pointer(&b[0])), uintptr(len(b)), 0, uintptr(unsafe.Pointer(&fichier))),
			p.dw.essayer("collection", 43, uintptr(unsafe.Pointer(&bati))))
		if err == nil {
			err = bati.essayer("ajout de la police", 7, uintptr(unsafe.Pointer(fichier)))
		}
		if err == nil {
			err = bati.essayer("ensemble de polices", 6, uintptr(unsafe.Pointer(&ensemble)))
		}
		if err == nil {
			err = p.dw.essayer("collection de polices", 37, uintptr(unsafe.Pointer(ensemble)), uintptr(unsafe.Pointer(&collection)))
		}
		if err != nil {
			return nil, err
		}
		p.polices[nom] = collection
	}
	return p, nil
}

func reel(x float64) uintptr { return uintptr(math.Float32bits(float32(x))) }

// ecrire rend une image du texte, transparente autour. centre : au milieu ; sinon à gauche, coupé par « … » s'il est trop long.
func (p *plume) ecrire(s, police string, taille float64, couleur uint32, l, h int, centre, lignes bool) (calque, error) {
	cle := fmt.Sprint(police, taille, centre, lignes)
	f := p.formats[cle]
	if f == nil {
		if err := p.dw.essayer("format du texte", 15, uintptr(unsafe.Pointer(u16(police))), uintptr(unsafe.Pointer(p.polices[police])), 400, 0, 5, reel(taille), uintptr(unsafe.Pointer(u16("fr-fr"))), uintptr(unsafe.Pointer(&f))); err != nil {
			return calque{}, err
		}
		if centre {
			f.appeler(3, 2)
			f.appeler(4, 2)
		}
		if !lignes {
			f.appeler(5, 1)
		}
		var points *com
		if p.dw.essayer("points de suspension", 20, uintptr(unsafe.Pointer(f)), uintptr(unsafe.Pointer(&points))) == nil {
			coupe := struct{ grain, delimiteur, nombre uint32 }{grain: 1}
			f.appeler(9, uintptr(unsafe.Pointer(&coupe)), uintptr(unsafe.Pointer(points)))
		}
		p.formats[cle] = f
	}
	t, err := nouvelleToile(l, h)
	if err != nil {
		return calque{}, err
	}
	defer t.liberer()
	cadre := [4]int32{0, 0, int32(l), int32(h)}
	if err := p.surface.essayer("toile du texte", 57, t.dc, uintptr(unsafe.Pointer(&cadre))); err != nil {
		return calque{}, err
	}
	rvba := [4]float32{float32(couleur>>16&255) / 255, float32(couleur>>8&255) / 255, float32(couleur&255) / 255, 1}
	rien, zone, u := [4]float32{}, [4]float32{0, 0, float32(l), float32(h)}, utf16.Encode([]rune(s))
	if len(u) == 0 {
		return calque{l, h, make([]byte, l*h*4)}, nil
	}
	p.surface.appeler(48)
	p.surface.appeler(47, uintptr(unsafe.Pointer(&rien)))
	p.surface.appeler(34, 2) // bords lissés en gris : le verre n'a pas de fond fixe
	var encre *com
	if err := p.surface.essayer("encre", 8, uintptr(unsafe.Pointer(&rvba)), 0, uintptr(unsafe.Pointer(&encre))); err != nil {
		p.surface.appeler(49, 0, 0)
		return calque{}, err
	}
	p.surface.appeler(27, uintptr(unsafe.Pointer(&u[0])), uintptr(len(u)), uintptr(unsafe.Pointer(f)), uintptr(unsafe.Pointer(&zone)), uintptr(unsafe.Pointer(encre)), 2|4, 0)
	err = p.surface.essayer("texte", 49, 0, 0)
	encre.appeler(2)
	pGdiFlush.Call()
	return calque{l, h, bytes.Clone(t.px)}, err
}

/* ---- La fenêtre */

// vitrine montre les notifications l'une après l'autre dans une seule goutte.
type vitrine struct {
	plume    *plume
	arrivee  chan avis
	ouvrir   func(fil int64, appli string)
	repondre func(ordre string) // à un appel : raccrocher, repondre, ou rien pour seulement l'ouvrir
	apres    []avis             // les messages arrivés pendant que le téléphone sonnait
	inst     uintptr
	courant  atomic.Pointer[goutte]
	origine  int32 // où la souris a appuyé
	immobile bool  // pour l'essai : le bureau ne bouge pas, et la goutte se laisse photographier
}

func nouvelleVitrine(inst uintptr, ouvrir func(int64, string), repondre func(string)) (*vitrine, error) {
	v := &vitrine{arrivee: make(chan avis, 8), ouvrir: ouvrir, repondre: repondre, inst: inst}
	pret := make(chan error)
	go func() {
		runtime.LockOSThread() // Direct2D et la fenêtre restent sur ce fil
		var err error
		v.plume, err = nouvellePlume()
		if err == nil {
			_, err = v.plume.ecrire("Écho", "Echo Titre", 16, 0, 80, 24, false, false)
		}
		if err == nil {
			err = v.declarer()
		}
		pret <- err
		if err != nil {
			return
		}
		for m := range v.arrivee {
			if m.appel && m.Nom == "" {
				continue // il ne sonne déjà plus
			}
			for l := []avis{m}; len(l) > 0; l, v.apres = v.apres, nil {
				for _, m := range l {
					if err := v.montrer(m); err != nil {
						log.Print("goutte : ", err)
					}
				}
			}
		}
	}()
	return v, <-pret
}

func (v *vitrine) declarer() error {
	main, _, _ := pLoadCursor.Call(0, 32649) // la main
	c := classeFenetre{instance: v.inst, curseur: main, nom: u16("EchoGoutte")}
	c.taille = uint32(unsafe.Sizeof(c))
	c.proc = windows.NewCallback(func(h, msg, wp, lp uintptr) uintptr {
		g := v.courant.Load()
		if g != nil {
			x := int32(int16(lp & 0xffff))
			switch msg {
			case 0x21: // WM_MOUSEACTIVATE : ne prend pas le clavier à la fenêtre d'à côté
				return 3
			case 0x201:
				v.origine = x
				g.prise = true
				g.enfle.but = 5
				pSetCapture.Call(h)
				return 0
			case 0x200:
				if g.prise {
					g.tirer(float64(x-v.origine) / g.ech)
				}
				return 0
			case 0x202:
				if g.prise {
					pReleaseCapture.Call()
					g.enfle.but = 0
					if g.lacher() && g.sortie == 0 {
						if g.appel {
							v.repondre(map[int]string{0: "raccrocher", 1: "repondre"}[g.bouton(float64(x)/g.ech)])
						} else {
							p := g.pages[len(g.pages)-1]
							v.ouvrir(p.fil, p.appli)
						}
						g.fermer(false)
					}
				}
				return 0
			case 0x205:
				g.fermer(false)
				return 0
			}
		}
		r, _, _ := pDefWindowProc.Call(h, msg, wp, lp)
		return r
	})
	if r, _, err := pRegisterClass.Call(uintptr(unsafe.Pointer(&c))); r == 0 {
		return err
	}
	return nil
}

func (v *vitrine) montrer(m avis) error {
	var dpi uintptr
	if dpi, _, _ = pGetDpiForSystem.Call(); dpi == 0 {
		dpi = 96
	}
	ech, sombre := float64(dpi)/96, modeSombre()
	g := nouvelleGoutte(ech, sombre)
	if err := v.remplir(g, m); err != nil {
		return err
	}
	var bureau [4]int32
	if r, _, err := pParametres.Call(0x30, 0, uintptr(unsafe.Pointer(&bureau)), 0); r == 0 {
		return err
	}
	l, h := int(largeurFenetre()*ech), int(hauteurFenetre()*ech)
	coin := point{bureau[2] - int32(l), bureau[3] - int32(h)}
	// au premier plan, sans bouton dans la barre des tâches, sans prendre le clavier
	fen, _, err := pCreateWindow.Call(0x80000|0x8|0x80|0x08000000, uintptr(unsafe.Pointer(u16("EchoGoutte"))), uintptr(unsafe.Pointer(u16("Echo-system"))), 0x80000000, uintptr(coin.x), uintptr(coin.y), uintptr(l), uintptr(h), 0, 0, v.inst, 0)
	if fen == 0 {
		return err
	}
	defer pDestroyWindow.Call(fen)
	dessin, erreur := nouvelleToile(l, h)
	if erreur != nil {
		return erreur
	}
	defer dessin.liberer()
	v.courant.Store(g)
	defer v.courant.Store(nil)

	// Les captures d'écran ne voient pas la goutte, sinon elle se courberait elle-même. Un Windows trop ancien ne sait pas le
	// faire : le bureau est alors photographié une fois, avant qu'elle arrive.
	exclue, _, _ := pAffinite.Call(fen, 0x11)
	if v.immobile {
		pAffinite.Call(fen, 0)
		exclue = 0
	}
	fond, stop := regarderBureau(coin, l, h, exclue != 0)
	defer stop()
	sonner(m)
	defer func() {
		if g.appel {
			sons <- func() { pPlaySound.Call(0, 0, 0) }
		}
	}()

	avant, montree := time.Now(), false
	var vu *[]byte
	for !g.finie {
		select {
		case m := <-v.arrivee:
			if g.appel && !m.appel {
				v.apres = append(v.apres, m)
			} else if m.appel && m.Nom == "" {
				if g.appel {
					g.fermer(false)
				}
			} else if err := v.remplir(g, m); err != nil {
				log.Print("goutte : ", err)
			} else if m.appel {
				sonner(m)
			}
		default:
		}
		var msg message
		for {
			if r, _, _ := pPeekMessage.Call(uintptr(unsafe.Pointer(&msg)), 0, 0, 0, 1); r == 0 {
				break
			}
			pDispatch.Call(uintptr(unsafe.Pointer(&msg)))
		}
		var souris point
		pGetCursorPos.Call(uintptr(unsafe.Pointer(&souris)))
		x, y, gl, gh := g.forme()
		g.survol = math.Abs(float64(souris.x-coin.x)/ech-x) < gl/2 && math.Abs(float64(souris.y-coin.y)/ech-y) < gh/2

		t := time.Now()
		bouge := g.avancer(min(0.05, t.Sub(avant).Seconds()))
		avant = t
		f := fond()
		if bouge || f != vu {
			vu = f
			g.dessiner(dessin.px, *f, l, h)
			taille, zero := [2]int32{int32(l), int32(h)}, point{}
			melange := [4]byte{0, 0, 255, 1} // transparence point par point
			if r, _, err := pUpdateLayered.Call(fen, 0, uintptr(unsafe.Pointer(&coin)), uintptr(unsafe.Pointer(&taille)), dessin.dc, uintptr(unsafe.Pointer(&zero)), 0, uintptr(unsafe.Pointer(&melange)), 2); r == 0 {
				return err
			}
			if !montree {
				montree = true
				pShowWindow.Call(fen, 4)
			}
		}
		if bouge {
			if r, _, _ := pDwmFlush.Call(); int32(r) < 0 || time.Since(t) < time.Millisecond {
				time.Sleep(12 * time.Millisecond)
			}
		} else {
			pMsgWait.Call(0, 0, 40, 0x4ff, 4)
		}
	}
	return nil
}

// sonner joue le son des messages de Windows, celui de ses notifications (il les fait taire en même temps que leur bannière), ou sa sonnerie d'appel, en boucle. Aucun bip s'il n'y en a pas.
func sonner(m avis) {
	if m.casque {
		return
	}
	alias, mode := "Notification.SMS", uintptr(0x10000|0x1|0x2)
	if m.appli != "" {
		alias = "Notification.Default"
	}
	if m.appel {
		alias, mode = "Notification.Looping.Call", mode|0x8
	}
	sons <- func() { pPlaySound.Call(uintptr(unsafe.Pointer(u16(alias))), 0, mode) }
}

// Windows peut mettre plusieurs secondes à jouer un son, le temps de réveiller un casque ou de finir le précédent : la goutte ne l'attend pas.
var sons = func() chan func() {
	c := make(chan func(), 64)
	go func() {
		for f := range c {
			f()
		}
	}()
	return c
}()

// regarderBureau relit sans arrêt ce que la goutte recouvre, pour le courber. Rien n'est gardé ni envoyé : chaque image remplace
// la précédente. Si la goutte ne peut pas être vivante, une seule lecture.
func regarderBureau(coin point, l, h int, vivant bool) (derniere func() *[]byte, stop func()) {
	var image atomic.Pointer[[]byte]
	fin, prete := make(chan struct{}), make(chan struct{})
	go func() {
		runtime.LockOSThread()
		defer runtime.UnlockOSThread()
		vide := make([]byte, l*h*4)
		image.Store(&vide)
		t, err := nouvelleToile(l, h)
		if err != nil {
			close(prete)
			return
		}
		defer t.liberer()
		for premier := true; ; premier = false {
			ecran, _, _ := pGetDC.Call(0)
			pBitBlt.Call(t.dc, 0, 0, uintptr(l), uintptr(h), ecran, uintptr(coin.x), uintptr(coin.y), 0x00cc0020)
			pReleaseDC.Call(0, ecran)
			pGdiFlush.Call()
			if !bytes.Equal(*image.Load(), t.px) {
				b := bytes.Clone(t.px)
				image.Store(&b)
			}
			if premier {
				close(prete)
				if !vivant {
					return
				}
			}
			select {
			case <-fin:
				return
			case <-time.After(30 * time.Millisecond):
			}
		}
	}()
	<-prete
	return image.Load, func() { close(fin) }
}

func (v *vitrine) remplir(g *goutte, m avis) (err error) {
	encre := uint32(0x12151b)
	if g.sombre {
		encre = 0xf1f3f7
	}
	p := &page{fil: m.Fil, appli: m.appli, hTitre: -23, hTexte: -1}
	e := func(x float64) int { return int(x*g.ech + 0.5) }
	texte := strings.Join(strings.FieldsFunc(m.Texte, unicode.IsSpace), " ")
	if texte == "" {
		texte = "Nouveau message"
	}
	if r := []rune(texte); len(r) > 36 {
		p.hTitre, p.hTexte = -33, -11 // sur deux lignes
		if len(r) > 78 {
			texte = strings.TrimRight(string(r[:76]), " ,.;:") + "…"
		}
	}
	d := e(52)
	if im, _, err := image.Decode(bytes.NewReader(m.image)); err == nil {
		p.photo = photoRonde(im, d)
	} else {
		pale, vif := teinteDe(m.Nom)
		if g.sombre {
			pale, vif = melanger(vif, 0x0b0d11, 0.58), pale
		}
		p.photo = disque(d, func(int, int) (uint32, uint32, uint32) { return pale >> 16, pale >> 8 & 255, pale & 255 })
		if r := []rune(strings.TrimSpace(m.Nom)); len(r) > 0 && unicode.IsLetter(r[0]) {
			lettre, err := v.plume.ecrire(string(unicode.ToUpper(r[0])), "Echo Titre", 22*g.ech, vif, d, d, true, false)
			if err != nil {
				return err
			}
			for y := range d {
				for x := range d {
					poser(p.photo.px[(y*d+x)*4:(y*d+x)*4+4], &lettre, x, y, 99)
				}
			}
		}
	}
	large := 264.0
	if m.appel {
		large = placeBoutons[0] - rayonBouton - 90
		for _, b := range []struct {
			signe   string // dans la police d'icônes de Windows
			couleur uint32
		}{{"\uE778", 0xd93a34}, {"\uE717", 0x12a150}} {
			d := e(2 * rayonBouton)
			rond := disque(d, func(int, int) (uint32, uint32, uint32) { return b.couleur >> 16, b.couleur >> 8 & 255, b.couleur & 255 })
			signe, err := v.plume.ecrire(b.signe, "Segoe MDL2 Assets", 20*g.ech, 0xffffff, d, d, true, false)
			if err != nil {
				return err
			}
			for i := 0; i < len(rond.px); i += 4 {
				poser(rond.px[i:i+4], &signe, i/4%d, i/4/d, 99)
			}
			p.boutons = append(p.boutons, rond)
		}
	}
	if p.titre, err = v.plume.ecrire(m.Nom, "Echo Titre", 15.5*g.ech, encre, e(large), e(22), false, false); err != nil {
		return err
	}
	if p.texte, err = v.plume.ecrire(texte, "Echo Texte", 14.5*g.ech, encre, e(large+4), e(40), false, true); err != nil {
		return err
	}
	g.appel = m.appel
	g.ajouter(p)
	return nil
}

func melanger(a, b uint32, k float64) (c uint32) {
	for _, d := range []int{16, 8, 0} {
		c |= uint32(float64(a>>d&255)*k+float64(b>>d&255)*(1-k)) << d
	}
	return
}

// photoRonde réduit la photo en faisant la moyenne des points, puis la découpe en rond.
func photoRonde(im image.Image, d int) calque {
	b := im.Bounds()
	c := min(b.Dx(), b.Dy())
	x0, y0 := b.Min.X+(b.Dx()-c)/2, b.Min.Y+(b.Dy()-c)/2
	return disque(d, func(x, y int) (r, v, bl uint32) {
		n := uint32(0)
		for j := y * c / d; j < max(y*c/d+1, (y+1)*c/d); j++ {
			for i := x * c / d; i < max(x*c/d+1, (x+1)*c/d); i++ {
				a, q, w, _ := im.At(x0+i, y0+j).RGBA()
				r, v, bl, n = r+a>>8, v+q>>8, bl+w>>8, n+1
			}
		}
		return r / n, v / n, bl / n
	})
}

/* ---- Ce que Windows permet en ce moment */

func modeSombre() bool {
	k, err := registry.OpenKey(registry.CURRENT_USER, `Software\Microsoft\Windows\CurrentVersion\Themes\Personalize`, registry.QUERY_VALUE)
	if err != nil {
		return false
	}
	defer k.Close()
	clair, _, err := k.GetIntegerValue("AppsUseLightTheme")
	return err == nil && clair == 0
}

// peutDeranger : pas de goutte par-dessus un jeu ou une présentation, ni en mode « Ne pas déranger ».
func peutDeranger() bool {
	var etat uint32
	if r, _, _ := pEtatNotif.Call(uintptr(unsafe.Pointer(&etat))); int32(r) >= 0 && etat != 5 && etat != 6 { // 5 : rien ne gêne, 6 : la première heure d'un compte Windows neuf
		return false
	}
	nom := [2]uint32{0xa3bf1c75, 0x0d83063e} // WNF_SHEL_QUIETHOURS_ACTIVE_PROFILE_CHANGED : 0 quand rien n'est coupé
	var profil, version uint32
	taille := uint32(4)
	if pQueryWnf.Find() != nil {
		return true
	}
	r, _, _ := pQueryWnf.Call(uintptr(unsafe.Pointer(&nom)), 0, 0, uintptr(unsafe.Pointer(&version)), uintptr(unsafe.Pointer(&profil)), uintptr(unsafe.Pointer(&taille)))
	return int32(r) < 0 || profil == 0
}
