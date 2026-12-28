package main

import (
	"io"
	"net"
	"sync"
)

// La liaison Bluetooth : un canal série entre le téléphone et ce PC. On y fait passer exactement ce qui passe sur le Wi-Fi.

// attente fait passer pour un serveur réseau des connexions arrivées autrement.
type attente chan net.Conn

func (a attente) Accept() (net.Conn, error) { return <-a, nil }
func (a attente) Close() error              { return nil }
func (a attente) Addr() net.Addr            { return adresseBT("") }

// adresseBT : celle de l'appareil d'en face, AABBCCDDEEFF.
type adresseBT string

func (adresseBT) Network() string  { return "bluetooth" }
func (a adresseBT) String() string { return string(a) }

type priseBT struct {
	net.Conn
	de adresseBT
}

func (p priseBT) RemoteAddr() net.Addr { return p.de }

// brancher fait d'un canal qui bloque une connexion ordinaire, que net/http sait interrompre.
func brancher(c io.ReadWriteCloser, de string) net.Conn {
	ici, la := net.Pipe()
	fermer := sync.OnceFunc(func() { c.Close(); la.Close() })
	go func() { defer fermer(); io.Copy(la, c) }()
	go func() { defer fermer(); io.Copy(c, la) }()
	return priseBT{ici, adresseBT(de)}
}
