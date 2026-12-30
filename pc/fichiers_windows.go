package main

import (
	"errors"
	"fmt"
	"image"
	"io/fs"
	"os"
	"path/filepath"
	"runtime"
	"syscall"
	"unsafe"

	"golang.org/x/sys/windows"
)

var (
	pFileOperation   = shell32.NewProc("SHFileOperationW")
	pItemFromName    = shell32.NewProc("SHCreateItemFromParsingName")
	pGetDIBits       = gdi32.NewProc("GetDIBits")
	pGetObject       = gdi32.NewProc("GetObjectW")
	iidImageFactory  = windows.GUID{Data1: 0xbcc18b79, Data2: 0xba16, Data3: 0x442f, Data4: [8]byte{0x80, 0xc4, 0x8a, 0x59, 0xc3, 0x0c, 0x46, 0x3b}}
	demandesVignette = make(chan demandeVignette)
)

func lieuxPC() (l []lieu) {
	for _, x := range []struct {
		id         *windows.KNOWNFOLDERID
		nom, genre string
	}{
		{windows.FOLDERID_Desktop, "Bureau", "bureau"}, {windows.FOLDERID_Documents, "Documents", "documents"}, {windows.FOLDERID_Pictures, "Images", "images"},
		{windows.FOLDERID_Downloads, "Téléchargements", "telechargements"}, {windows.FOLDERID_Music, "Musique", "musique"}, {windows.FOLDERID_Videos, "Vidéos", "videos"},
	} {
		if c, err := windows.KnownFolderPath(x.id, windows.KF_FLAG_DONT_VERIFY); err == nil {
			if _, err := os.Stat(c); err == nil {
				l = append(l, lieu{x.nom, c, x.genre})
			}
		}
	}
	return
}

func disquesPC() (l []lieu) {
	b, _ := windows.GetLogicalDrives()
	for i := range 26 {
		if b>>i&1 == 0 {
			continue
		}
		c := string(rune('A'+i)) + `:\`
		var nom [261]uint16
		if windows.GetVolumeInformation(u16(c), &nom[0], uint32(len(nom)), nil, nil, nil, nil, 0) != nil {
			continue // un lecteur vide
		}
		n := windows.UTF16ToString(nom[:])
		if n == "" {
			n = map[bool]string{true: "Clé USB", false: "Disque local"}[windows.GetDriveType(u16(c)) == windows.DRIVE_REMOVABLE]
		}
		l = append(l, lieu{n + " (" + c[:2] + ")", c, "disque"})
	}
	return
}

func placePC(chemin string) (libre, total int64) {
	var a, b uint64
	windows.GetDiskFreeSpaceEx(u16(chemin), &a, &b, nil)
	return int64(a), int64(b)
}

func cachePC(x fs.DirEntry) bool {
	i, err := x.Info()
	if err != nil {
		return true
	}
	a, ok := i.Sys().(*syscall.Win32FileAttributeData)
	return ok && a.FileAttributes&(windows.FILE_ATTRIBUTE_HIDDEN|windows.FILE_ATTRIBUTE_SYSTEM) != 0
}

func ouvrirFichierPC(c string) error {
	err := windows.ShellExecute(0, nil, u16(c), nil, u16(filepath.Dir(c)), windows.SW_SHOWNORMAL)
	if errors.Is(err, windows.ERROR_NO_ASSOCIATION) || errors.Is(err, syscall.Errno(31)) {
		return errors.New("Aucune appli de ce PC n'ouvre ce genre de fichier.")
	}
	return err
}

// jeterPC met à la corbeille. Windows prévient lui-même quand un fichier est trop gros pour elle.
func jeterPC(l []string) error {
	var de []uint16
	for _, c := range l {
		u, err := windows.UTF16FromString(c)
		if err != nil {
			return err
		}
		de = append(de, u...)
	}
	if len(de) == 0 {
		return nil
	}
	de = append(de, 0)
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	if windows.CoInitializeEx(0, windows.COINIT_APARTMENTTHREADED) == nil {
		defer windows.CoUninitialize()
	}
	op := struct {
		fenetre  uintptr
		quoi     uint32
		de, vers *uint16
		drapeaux uint16
		annule   int32
		noms     uintptr
		avancee  *uint16
	}{quoi: 3, de: &de[0], drapeaux: 0x40 | 0x10 | 0x400 | 0x4 | 0x4000} // FO_DELETE : corbeille, sans question ni fenêtre, mais avec l'avertissement si c'est définitif
	r, _, _ := pFileOperation.Call(uintptr(unsafe.Pointer(&op)))
	runtime.KeepAlive(de)
	if r != 0 {
		return fmt.Errorf("Windows n'a pas pu le mettre à la corbeille (code %d).", r)
	}
	if op.annule != 0 {
		return errors.New("La suppression a été annulée.")
	}
	return nil
}

type demandeVignette struct {
	chemin string
	cote   int
	rep    chan reponseVignette
}
type reponseVignette struct {
	b   []byte
	err error
}

func init() {
	// Les vignettes de Windows veulent toujours le même fil, préparé pour elles.
	for range 3 {
		go func() {
			var pret bool
			for d := range demandesVignette {
				if !pret {
					runtime.LockOSThread()
					windows.CoInitializeEx(0, windows.COINIT_APARTMENTTHREADED)
					pret = true
				}
				b, err := vignetteWindows(d.chemin, d.cote)
				d.rep <- reponseVignette{b, err}
			}
		}()
	}
}

func vignettePC(c string, cote int) ([]byte, error) {
	d := demandeVignette{c, cote, make(chan reponseVignette, 1)}
	demandesVignette <- d
	r := <-d.rep
	return r.b, r.err
}

// vignetteWindows : celle de l'Explorateur, qui sait lire les photos, les vidéos, les PDF et ce qu'ajoutent les autres applis.
func vignetteWindows(chemin string, cote int) ([]byte, error) {
	u, err := windows.UTF16PtrFromString(chemin)
	if err != nil {
		return nil, err
	}
	var f *com
	if r, _, _ := pItemFromName.Call(uintptr(unsafe.Pointer(u)), 0, uintptr(unsafe.Pointer(&iidImageFactory)), uintptr(unsafe.Pointer(&f))); int32(r) < 0 {
		return nil, fmt.Errorf("vignette : %x", uint32(r))
	}
	defer f.appeler(2)
	var h uintptr
	// SIZE tient dans un registre ; 8 : une vraie vignette ou rien, jamais l'icône du type
	if err := f.essayer("GetImage", 3, uintptr(cote)|uintptr(cote)<<32, 8, uintptr(unsafe.Pointer(&h))); err != nil {
		return nil, err
	}
	defer pDeleteObject.Call(h)
	var bm struct {
		typ, l, h, pas int32
		plans, bits    uint16
		p              uintptr
	}
	if r, _, _ := pGetObject.Call(h, unsafe.Sizeof(bm), uintptr(unsafe.Pointer(&bm))); r == 0 || bm.l <= 0 || bm.h <= 0 {
		return nil, errors.New("vignette illisible")
	}
	entete := struct {
		taille       uint32
		l, h         int32
		plans, bits  uint16
		comp, octets uint32
		x, y         int32
		n, important uint32
	}{taille: 40, l: bm.l, h: -bm.h, plans: 1, bits: 32}
	im := image.NewRGBA(image.Rect(0, 0, int(bm.l), int(bm.h)))
	dc, _, _ := pCreateDC.Call(0)
	defer pDeleteDC.Call(dc)
	if r, _, _ := pGetDIBits.Call(dc, h, 0, uintptr(bm.h), uintptr(unsafe.Pointer(&im.Pix[0])), uintptr(unsafe.Pointer(&entete)), 0); r == 0 {
		return nil, errors.New("vignette illisible")
	}
	// Windows donne bleu, vert, rouge ; un fond transparent devient blanc
	opaque := true
	for i := 3; i < len(im.Pix); i += 4 {
		if im.Pix[i] != 0 {
			opaque = false
			break
		}
	}
	for i := 0; i < len(im.Pix); i += 4 {
		p := im.Pix[i : i+4 : i+4]
		p[0], p[2] = p[2], p[0]
		if !opaque {
			for k := range 3 {
				p[k] = uint8(min(255, int(p[k])+255-int(p[3])))
			}
		}
		p[3] = 255
	}
	return enJpeg(im)
}
