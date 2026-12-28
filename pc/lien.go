package main

import (
	"context"
	"crypto/aes"
	"crypto/cipher"
	"crypto/hkdf"
	"crypto/sha256"
	"encoding/binary"
	"encoding/json"
	"errors"
	"sync"
	"time"

	"github.com/coder/websocket"
)

// Protocole (identique dans android/.../Lien.kt) :
//  1. téléphone -> PC, texte : {"id":"...","n":base64(16 octets)}
//  2. PC -> téléphone, texte : {"n":base64(16 octets)}
//  3. ensuite, trames binaires AES-256-GCM. Une clé par sens, nonce = compteur.
// La clé partagée ne circule que dans le QR code.
// shortcut: pas de confidentialité persistante si la clé fuit un jour, ajouter un échange ECDH avec le relais 4G.

type paquet struct {
	ID int64           `json:"id,omitempty"`
	M  string          `json:"m,omitempty"`
	P  json.RawMessage `json:"p,omitempty"`
	R  json.RawMessage `json:"r,omitempty"`
	E  string          `json:"e,omitempty"`
	Ev string          `json:"ev,omitempty"`
}

type chiffreur struct {
	aead cipher.AEAD
	n    uint64
}

func (c *chiffreur) nonce() []byte {
	b := make([]byte, 12)
	binary.BigEndian.PutUint64(b[4:], c.n)
	c.n++
	return b
}

// deriver renvoie les clés téléphone->PC puis PC->téléphone.
func deriver(cle, nTel, nPC []byte) (versPC, versTel *chiffreur, err error) {
	k, err := hkdf.Key(sha256.New, cle, append(append([]byte{}, nTel...), nPC...), "echo-system v1", 64)
	if err != nil {
		return nil, nil, err
	}
	out := [2]*chiffreur{}
	for i := range out {
		b, err := aes.NewCipher(k[i*32 : i*32+32])
		if err != nil {
			return nil, nil, err
		}
		g, err := cipher.NewGCM(b)
		if err != nil {
			return nil, nil, err
		}
		out[i] = &chiffreur{aead: g}
	}
	return out[0], out[1], nil
}

var errHorsLigne = errors.New("Le téléphone n'est pas connecté.")

type session struct {
	ws      *websocket.Conn
	envoi   *chiffreur
	recu    *chiffreur
	mu      sync.Mutex // protège envoi et l'ordre des trames
	attMu   sync.Mutex
	attente map[int64]chan paquet
	suivant int64
	fin     context.Context
	fermer  context.CancelFunc
}

func (s *session) ecrire(p paquet) error {
	clair, err := json.Marshal(p)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	ctx, stop := context.WithTimeout(s.fin, 20*time.Second+time.Duration(len(clair)/50_000)*time.Second) // les pièces jointes prennent leur temps, surtout en Bluetooth
	defer stop()
	return s.ws.Write(ctx, websocket.MessageBinary, s.envoi.aead.Seal(nil, s.envoi.nonce(), clair, nil))
}

func (s *session) lire(ctx context.Context) (p paquet, err error) {
	typ, b, err := s.ws.Read(ctx)
	if err != nil {
		return p, err
	}
	if typ != websocket.MessageBinary {
		return p, errors.New("trame inattendue")
	}
	clair, err := s.recu.aead.Open(nil, s.recu.nonce(), b, nil)
	if err != nil {
		return p, err
	}
	return p, json.Unmarshal(clair, &p)
}

// appeler pose une question au téléphone et attend sa réponse.
func (s *session) appeler(ctx context.Context, m string, params json.RawMessage) (json.RawMessage, error) {
	ch := make(chan paquet, 1)
	s.attMu.Lock()
	s.suivant++
	id := s.suivant
	s.attente[id] = ch
	s.attMu.Unlock()
	defer func() {
		s.attMu.Lock()
		delete(s.attente, id)
		s.attMu.Unlock()
	}()
	if err := s.ecrire(paquet{ID: id, M: m, P: params}); err != nil {
		return nil, errHorsLigne
	}
	select {
	case r := <-ch:
		if r.E != "" {
			return nil, errors.New(r.E)
		}
		return r.R, nil
	case <-s.fin.Done():
		return nil, errHorsLigne
	case <-ctx.Done():
		return nil, errors.New("Le téléphone n'a pas répondu à temps.")
	}
}

func (s *session) repondre(p paquet) {
	s.attMu.Lock()
	ch := s.attente[p.ID]
	s.attMu.Unlock()
	if ch != nil {
		select {
		case ch <- p:
		default:
		}
	}
}
