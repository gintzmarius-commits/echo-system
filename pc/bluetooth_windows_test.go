package main

import (
	"testing"
	"unsafe"

	"golang.org/x/sys/windows"
)

// Sans radio Bluetooth, on ne peut vérifier que ceci : Windows connaît ces fonctions, et nos structures ont la taille qu'il attend.
func TestBluetooth(t *testing.T) {
	for _, p := range []*windows.LazyProc{pFindRadio, pCloseRadio, pRadioInfo, pSetService, pAccept, pNomSocket} {
		if err := p.Find(); err != nil {
			t.Error(err)
		}
	}
	for nom, x := range map[string][2]uintptr{
		"BLUETOOTH_RADIO_INFO": {unsafe.Sizeof(infoRadio{}), 520},
		"SOCKADDR_BTH":         {unsafe.Sizeof(windows.RawSockaddrBth{}), 30},
		"WSAQUERYSETW":         {unsafe.Sizeof(windows.WSAQUERYSET{}), 120},
		"CSADDR_INFO":          {unsafe.Sizeof(windows.CSAddrInfo{}), 40},
	} {
		if x[0] != x[1] {
			t.Errorf("%s : %d octets au lieu de %d", nom, x[0], x[1])
		}
	}
	s, err := annoncer()
	t.Logf("radio %q, canal : %v", radioBT(), err)
	if err == nil {
		windows.Closesocket(s)
	}
}
