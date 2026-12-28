package main

import (
	"encoding/binary"
	"fmt"
	"io"
	"log"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"
	"unsafe"

	"golang.org/x/sys/windows"
)

var (
	ws2         = windows.NewLazySystemDLL("ws2_32.dll")
	pAccept     = ws2.NewProc("accept")
	pRecv       = ws2.NewProc("recv")
	pSend       = ws2.NewProc("send")
	pShutdown   = ws2.NewProc("shutdown")
	pNomSocket  = ws2.NewProc("getsockname")
	pSetService = ws2.NewProc("WSASetServiceW")

	bthprops    = windows.NewLazySystemDLL("BluetoothApis.dll")
	pFindRadio  = bthprops.NewProc("BluetoothFindFirstRadio")
	pCloseRadio = bthprops.NewProc("BluetoothFindRadioClose")
	pRadioInfo  = bthprops.NewProc("BluetoothGetRadioInfo")

	// Le même que SERVICE dans Lien.kt : le téléphone nous retrouve par lui.
	serviceBT = windows.GUID{Data1: 0x6f3a1c52, Data2: 0x8e0d, Data3: 0x4b7a, Data4: [8]byte{0x9c, 0x41, 0x2d, 0x5b, 0xe7, 0xa0, 0xf9, 0x13}}
)

// infoRadio : BLUETOOTH_RADIO_INFO.
type infoRadio struct {
	taille               uint32
	adresse              uint64
	nom                  [248]uint16
	classe               uint32
	version, fabrication uint16
}

// radioBT renvoie l'adresse Bluetooth de ce PC, ou rien si le Bluetooth est absent ou éteint.
func radioBT() string {
	if pFindRadio.Find() != nil {
		return ""
	}
	taille := uint32(4)
	var h windows.Handle
	f, _, _ := pFindRadio.Call(uintptr(unsafe.Pointer(&taille)), uintptr(unsafe.Pointer(&h)))
	if f == 0 {
		return ""
	}
	defer pCloseRadio.Call(f)
	defer windows.CloseHandle(h)
	i := infoRadio{}
	i.taille = uint32(unsafe.Sizeof(i))
	if r, _, _ := pRadioInfo.Call(uintptr(h), uintptr(unsafe.Pointer(&i))); r != 0 {
		return ""
	}
	return fmt.Sprintf("%012X", i.adresse&0xffffffffffff)
}

// canal : une connexion RFCOMM.
type canal struct {
	s  windows.Handle
	un sync.Once
}

func (c *canal) Read(b []byte) (int, error) {
	r, _, err := pRecv.Call(uintptr(c.s), uintptr(unsafe.Pointer(&b[0])), uintptr(len(b)), 0)
	switch n := int32(r); {
	case n > 0:
		return int(n), nil
	case n == 0:
		return 0, io.EOF
	}
	return 0, err
}

func (c *canal) Write(b []byte) (fait int, err error) {
	for fait < len(b) {
		r, _, err := pSend.Call(uintptr(c.s), uintptr(unsafe.Pointer(&b[fait])), uintptr(len(b)-fait), 0)
		if int32(r) <= 0 {
			return fait, err
		}
		fait += int(int32(r))
	}
	return fait, nil
}

func (c *canal) Close() error {
	c.un.Do(func() {
		pShutdown.Call(uintptr(c.s), 2) // réveille une lecture en cours
		windows.Closesocket(c.s)
	})
	return nil
}

// annoncer ouvre un canal RFCOMM et le déclare aux appareils appairés.
func annoncer() (windows.Handle, error) {
	s, err := windows.Socket(windows.AF_BTH, windows.SOCK_STREAM, windows.BTHPROTO_RFCOMM)
	if err != nil {
		return 0, err
	}
	var a windows.RawSockaddrBth
	n := int32(unsafe.Sizeof(a))
	err = func() error {
		if err := windows.Bind(s, &windows.SockaddrBth{Port: 0xffffffff}); err != nil { // BT_PORT_ANY : Windows choisit le canal
			return err
		}
		if r, _, err := pNomSocket.Call(uintptr(s), uintptr(unsafe.Pointer(&a)), uintptr(unsafe.Pointer(&n))); r != 0 {
			return err
		}
		if err := windows.Listen(s, 2); err != nil {
			return err
		}
		ici := windows.SocketAddress{Sockaddr: (*syscall.RawSockaddrAny)(unsafe.Pointer(&a)), SockaddrLength: n}
		q := windows.WSAQUERYSET{
			ServiceInstanceName: u16("Echo-system"), Comment: u16("Liaison avec le téléphone"), ServiceClassId: &serviceBT, NameSpace: windows.NS_BTH,
			NumberOfCsAddrs: 1, SaBuffer: &windows.CSAddrInfo{LocalAddr: ici, RemoteAddr: ici, SocketType: windows.SOCK_STREAM, Protocol: windows.BTHPROTO_RFCOMM},
		}
		q.Size = uint32(unsafe.Sizeof(q))
		if r, _, err := pSetService.Call(uintptr(unsafe.Pointer(&q)), 0, 0); r != 0 {
			return err
		}
		return nil
	}()
	if err != nil {
		windows.Closesocket(s)
	}
	return s, err
}

// servirBluetooth attend le téléphone, et recommence quand le Bluetooth du PC s'éteint puis se rallume. radio : prévenu de l'adresse du PC.
func servirBluetooth(vers attente, radio func(string)) {
	connue, mort := "", make(chan struct{}, 1)
	var ecoute *canal
	for {
		if a := radioBT(); a != connue {
			if ecoute != nil {
				ecoute.Close()
				ecoute = nil
			}
			connue = a
			radio(a)
			if a != "" {
				s, err := annoncer()
				if err != nil {
					log.Print("Bluetooth : ", err)
					connue = "" // on réessaie
				} else {
					log.Print("Bluetooth : en attente du téléphone")
					ecoute = &canal{s: s}
					go func(c *canal) {
						accepter(c, vers)
						c.Close()
						mort <- struct{}{}
					}(ecoute)
				}
			}
		}
		select {
		case <-mort:
			if radioBT() == connue { // notre écoute s'est arrêtée toute seule
				connue = ""
			}
			time.Sleep(time.Second)
		case <-time.After(6 * time.Second):
		}
	}
}

func accepter(c *canal, vers attente) {
	for {
		var a windows.RawSockaddrBth
		n := int32(unsafe.Sizeof(a))
		r, _, err := pAccept.Call(uintptr(c.s), uintptr(unsafe.Pointer(&a)), uintptr(unsafe.Pointer(&n)))
		if windows.Handle(r) == windows.InvalidHandle {
			log.Print("Bluetooth : écoute arrêtée, ", err)
			return
		}
		vers <- brancher(&canal{s: windows.Handle(r)}, fmt.Sprintf("%012X", binary.LittleEndian.Uint64(a.BtAddr[:])&0xffffffffffff))
	}
}

// cheminMainsLibres : le nom sous lequel Windows lance echo-mains-libres.exe avec son identité (mainslibres/AppxManifest.xml).
// Si son paquet n'a pas pu être posé, le programme nu s'occupe des écouteurs, mais pas du son des appels : manque dit pourquoi (mainslibres/poser.ps1).
func cheminMainsLibres() (chemin, manque string) {
	chemin = filepath.Join(os.Getenv("LOCALAPPDATA"), "Microsoft", "WindowsApps", "echo-mains-libres.exe")
	if _, err := os.Lstat(chemin); err == nil {
		return chemin, ""
	}
	appli, _ := os.Executable()
	manque = "non installé"
	b, _ := os.ReadFile(filepath.Join(filepath.Dir(appli), "pose.txt"))
	if l := strings.Fields(string(b)); len(l) > 0 {
		manque += " : " + l[len(l)-1]
	}
	log.Printf("mains libres : %s\n%s", manque, b)
	return filepath.Join(filepath.Dir(appli), "echo-mains-libres.exe"), manque
}
