package commun

import (
	"os/exec"
	"runtime"
	"unsafe"

	webview2 "github.com/jchv/go-webview2"
	"golang.org/x/sys/windows"
)

var (
	user32 = windows.NewLazySystemDLL("user32.dll")

	pFindWindow      = user32.NewProc("FindWindowW")
	pShowWindow      = user32.NewProc("ShowWindow")
	pSetForeground   = user32.NewProc("SetForegroundWindow")
	pIsIconic        = user32.NewProc("IsIconic")
	pMessageBox      = user32.NewProc("MessageBoxW")
	pGetDpiForSystem = user32.NewProc("GetDpiForSystem")
	pGetMetrics      = user32.NewProc("GetSystemMetrics")
)

func u16(s string) *uint16 {
	p, _ := windows.UTF16PtrFromString(s)
	return p
}

// RemettreDevant montre la fenêtre de ce nom si elle est déjà ouverte.
func RemettreDevant(titre string) bool {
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

func Alerte(titre, s string) {
	pMessageBox.Call(0, uintptr(unsafe.Pointer(u16(s))), uintptr(unsafe.Pointer(u16(titre))), 0x30)
}

func OuvrirLien(s string) error {
	return exec.Command("rundll32", "url.dll,FileProtocolHandler", s).Start()
}

// Fenetre montre cette page dans une fenêtre et attend qu'on la ferme. donnees : le dossier de ses réglages.
func Fenetre(titre, donnees, url string) {
	runtime.LockOSThread()
	dpi, _, _ := pGetDpiForSystem.Call()
	ecranL, _, _ := pGetMetrics.Call(0)
	ecranH, _, _ := pGetMetrics.Call(1)
	w := webview2.NewWithOptions(webview2.WebViewOptions{
		AutoFocus: true,
		DataPath:  donnees,
		WindowOptions: webview2.WindowOptions{
			Title:  titre,
			Width:  min(uint(1060*dpi/96), uint(ecranL*94/100)),
			Height: min(uint(720*dpi/96), uint(ecranH*88/100)),
			IconId: 1,
			Center: true,
		},
	})
	if w == nil {
		Alerte(titre, "Il manque un composant de Windows : installe « Microsoft Edge WebView2 Runtime » depuis le site de Microsoft, puis relance l'application.")
		OuvrirLien("https://developer.microsoft.com/microsoft-edge/webview2/")
		return
	}
	defer w.Destroy()
	w.Navigate(url)
	w.Run()
}
