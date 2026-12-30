package main

import (
	"cmp"
	"context"
	"encoding/json"
	"log"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"sync/atomic"
	"unsafe"

	webview2 "github.com/jchv/go-webview2"
	"golang.org/x/sys/windows"
)

var (
	user32   = windows.NewLazySystemDLL("user32.dll")
	shell32  = windows.NewLazySystemDLL("shell32.dll")
	kernel32 = windows.NewLazySystemDLL("kernel32.dll")

	pFindWindow      = user32.NewProc("FindWindowW")
	pShowWindow      = user32.NewProc("ShowWindow")
	pSetForeground   = user32.NewProc("SetForegroundWindow")
	pIsIconic        = user32.NewProc("IsIconic")
	pMessageBox      = user32.NewProc("MessageBoxW")
	pGetDpiForSystem = user32.NewProc("GetDpiForSystem")
	pGetMetrics      = user32.NewProc("GetSystemMetrics")
	pRegisterClass   = user32.NewProc("RegisterClassExW")
	pCreateWindow    = user32.NewProc("CreateWindowExW")
	pDefWindowProc   = user32.NewProc("DefWindowProcW")
	pGetMessage      = user32.NewProc("GetMessageW")
	pDispatch        = user32.NewProc("DispatchMessageW")
	pPostQuit        = user32.NewProc("PostQuitMessage")
	pDestroyWindow   = user32.NewProc("DestroyWindow")
	pLoadImage       = user32.NewProc("LoadImageW")
	pCreatePopupMenu = user32.NewProc("CreatePopupMenu")
	pAppendMenu      = user32.NewProc("AppendMenuW")
	pTrackPopupMenu  = user32.NewProc("TrackPopupMenu")
	pDestroyMenu     = user32.NewProc("DestroyMenu")
	pGetCursorPos    = user32.NewProc("GetCursorPos")
	pRegisterMessage = user32.NewProc("RegisterWindowMessageW")
	pNotifyIcon      = shell32.NewProc("Shell_NotifyIconW")
	pGetModule       = kernel32.NewProc("GetModuleHandleW")
)

func u16(s string) *uint16 {
	p, _ := windows.UTF16PtrFromString(s)
	return p
}

func remettreDevant(titre string) bool {
	h, _, _ := pFindWindow.Call(uintptr(unsafe.Pointer(u16("webview"))), uintptr(unsafe.Pointer(u16(titre))))
	if h == 0 {
		return false
	}
	if r, _, _ := pIsIconic.Call(h); r != 0 {
		pShowWindow.Call(h, 9) // SW_RESTORE
	}
	pSetForeground.Call(h)
	return true
}

func alerte(s string) {
	pMessageBox.Call(0, uintptr(unsafe.Pointer(u16(s))), uintptr(unsafe.Pointer(u16("Echo-system"))), 0x30)
}

func ouvrirLien(s string) error {
	return exec.Command("rundll32", "url.dll,FileProtocolHandler", s).Start()
}

func fenetre(titre, url string) {
	runtime.LockOSThread()
	dpi, _, _ := pGetDpiForSystem.Call()
	ecranL, _, _ := pGetMetrics.Call(0)
	ecranH, _, _ := pGetMetrics.Call(1)
	w := webview2.NewWithOptions(webview2.WebViewOptions{
		AutoFocus: true,
		DataPath:  filepath.Join(dossier(), "fenetre-"+app),
		WindowOptions: webview2.WindowOptions{
			Title:  titre,
			Width:  min(uint(1060*dpi/96), uint(ecranL*94/100)),
			Height: min(uint(720*dpi/96), uint(ecranH*88/100)),
			IconId: 1,
			Center: true,
		},
	})
	if w == nil {
		alerte("Il manque un composant de Windows : installe « Microsoft Edge WebView2 Runtime » depuis le site de Microsoft, puis relance l'application.")
		ouvrirLien("https://developer.microsoft.com/microsoft-edge/webview2/")
		return
	}
	defer w.Destroy()
	w.Navigate(url)
	w.Run()
}

type donneesIcone struct {
	taille       uint32
	hwnd         uintptr
	id           uint32
	drapeaux     uint32
	message      uint32
	icone        uintptr
	bulle        [128]uint16
	etat, masque uint32
	info         [256]uint16
	version      uint32
	titre        [64]uint16
	drapeauxInfo uint32
	guid         windows.GUID
	iconeGrande  uintptr
}

type classeFenetre struct {
	taille, style            uint32
	proc                     uintptr
	extraClasse, extraFen    int32
	instance, icone, curseur uintptr
	fond                     uintptr
	menu                     uintptr
	nom                      *uint16
	petite                   uintptr
}

type point struct{ x, y int32 }

type message struct {
	hwnd   uintptr
	msg    uint32
	wp, lp uintptr
	temps  uint32
	pt     point
	_      uint32
}

func copier(dst []uint16, s string) {
	u, err := windows.UTF16FromString(s)
	if err != nil {
		return
	}
	if len(u) > len(dst) {
		u = append(u[:len(dst)-2:len(dst)-2], '…', 0)
	}
	copy(dst, u)
}

const (
	msgIcone    = 0x8001
	nifMessage  = 0x1
	nifIcone    = 0x2
	nifBulle    = 0x4
	nifInfo     = 0x10
	clicGauche  = 0x202
	clicDroit   = 0x205
	clicBulle   = 0x405 // NIN_BALLOONUSERCLICK
	msgDetruire = 0x2
)

// zoneNotification affiche l'icône près de l'horloge et les notifications de messages : une goutte de verre, ou celle de Windows
// quand on ne veut pas être dérangé (elle va alors directement dans son centre de notifications).
func zoneNotification(n *noyau) {
	runtime.LockOSThread()
	inst, _, _ := pGetModule.Call(0)
	icone, _, _ := pLoadImage.Call(inst, 1, 1, 0, 0, 0x40)
	var dernierFil atomic.Int64
	var hwnd uintptr

	base := func(drapeaux uint32) donneesIcone {
		d := donneesIcone{hwnd: hwnd, id: 1, drapeaux: drapeaux, message: msgIcone, icone: icone}
		d.taille = uint32(unsafe.Sizeof(d))
		copier(d.bulle[:], "Echo-system")
		return d
	}
	poser := func() {
		d := base(nifMessage | nifIcone | nifBulle)
		if ok, _, err := pNotifyIcon.Call(0, uintptr(unsafe.Pointer(&d))); ok == 0 {
			log.Printf("icône refusée : %v", err)
		}
	}
	ouvrir := func(nom string, args ...string) {
		if err := lancer(nom, args...); err != nil {
			log.Print(err)
		}
	}
	ouvrirFil := func(fil int64, appli string) {
		if appli != "" {
			go ouvrirAppli(appli) // la fenêtre de la goutte n'attend pas qu'elle démarre
			return
		}
		if fil == 0 { // la goutte des écouteurs
			ouvrir("echo-system")
			return
		}
		n.diffuser("ouvrir", fil)
		ouvrir("messages", "--fil", strconv.FormatInt(fil, 10))
	}
	repondre := func(ordre string) {
		go func() { // la fenêtre de la goutte n'attend pas le téléphone
			if ordre != "" {
				if _, err := n.appeler(context.Background(), ordre, json.RawMessage("{}")); err != nil {
					log.Print(err)
				}
			}
			if ordre != "raccrocher" {
				ouvrir("telephone")
			}
		}()
	}
	menu := func() {
		m, _, _ := pCreatePopupMenu.Call()
		defer pDestroyMenu.Call(m)
		for i, t := range []string{"Ouvrir Echo-system", "Ouvrir Messages", "Ouvrir Contacts", "Ouvrir Téléphone", "Ouvrir Echo-maps", "Quitter"} {
			pAppendMenu.Call(m, 0, uintptr(i+1), uintptr(unsafe.Pointer(u16(t))))
		}
		var p point
		pGetCursorPos.Call(uintptr(unsafe.Pointer(&p)))
		pSetForeground.Call(hwnd) // sinon le menu ne se ferme pas quand on clique ailleurs
		r, _, _ := pTrackPopupMenu.Call(m, 0x100, uintptr(p.x), uintptr(p.y), 0, hwnd, 0)
		switch r {
		case 1, 2, 3, 4, 5:
			ouvrir([]string{"echo-system", "messages", "contacts", "telephone", "maps"}[r-1])
		case 6:
			pDestroyWindow.Call(hwnd)
		}
	}
	barreRecreee, _, _ := pRegisterMessage.Call(uintptr(unsafe.Pointer(u16("TaskbarCreated"))))
	proc := windows.NewCallback(func(h, msg, wp, lp uintptr) uintptr {
		switch msg {
		case msgIcone:
			switch lp & 0xffff {
			case clicGauche:
				ouvrir("echo-system")
			case clicDroit:
				menu()
			case clicBulle:
				if f := dernierFil.Load(); f != 0 {
					ouvrirFil(f, "")
				} else {
					ouvrir("telephone")
				}
			}
			return 0
		case msgDetruire:
			d := base(0)
			pNotifyIcon.Call(2, uintptr(unsafe.Pointer(&d)))
			pPostQuit.Call(0)
			return 0
		case barreRecreee: // l'explorateur Windows a redémarré
			poser()
			return 0
		}
		r, _, _ := pDefWindowProc.Call(h, msg, wp, lp)
		return r
	})
	c := classeFenetre{proc: proc, instance: inst, icone: icone, nom: u16("EchoNoyau")}
	c.taille = uint32(unsafe.Sizeof(c))
	pRegisterClass.Call(uintptr(unsafe.Pointer(&c)))
	hwnd, _, _ = pCreateWindow.Call(0, uintptr(unsafe.Pointer(c.nom)), uintptr(unsafe.Pointer(c.nom)), 0, 0, 0, 0, 0, 0, 0, inst, 0)
	poser()

	verre, err := nouvelleVitrine(inst, ouvrirFil, repondre)
	if err != nil {
		log.Print("pas de goutte de verre : ", err)
	}
	n.mu.Lock()
	n.notifier = func(r avis) {
		if err == nil && (peutDeranger() || r.appel && r.Nom == "") {
			verre.arrivee <- r
			return
		}
		if r.appli != "" {
			return // Windows l'a déjà rangée dans son centre de notifications
		}
		dernierFil.Store(r.Fil)
		d := base(nifInfo)
		d.drapeauxInfo = 0x4 | 0x20 // notre icône, en grand
		d.iconeGrande = icone
		copier(d.titre[:], r.Nom)
		copier(d.info[:], cmp.Or(r.Texte, "Nouveau message"))
		if ok, _, err := pNotifyIcon.Call(1, uintptr(unsafe.Pointer(&d))); ok == 0 {
			log.Printf("notification refusée : %v", err)
		}
	}
	n.mu.Unlock()
	if err == nil {
		n.brancherNotifs(reglagesWindows{})
	}

	var m message
	for {
		r, _, _ := pGetMessage.Call(uintptr(unsafe.Pointer(&m)), 0, 0, 0)
		if int32(r) <= 0 {
			n.perdreNotifs() // on nous a quittés : les bannières de Windows reviennent
			return
		}
		pDispatch.Call(uintptr(unsafe.Pointer(&m)))
	}
}
