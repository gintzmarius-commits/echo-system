package main

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/coder/websocket"
)

var nomVoie = [2]string{"Wi-Fi", "Bluetooth"}

const (
	portLien  = "47800" // téléphone -> PC, sur le réseau local
	portLocal = "47801" // fenêtres -> noyau, sur ce PC uniquement
	dureeQR   = 10 * time.Minute
)

type telephone struct {
	ID  string `json:"id"`
	Cle []byte `json:"cle"`
	Nom string `json:"nom"`
	BT  string `json:"bt,omitempty"` // son adresse Bluetooth, connue quand il est venu par là
}

type config struct {
	Jeton string `json:"jeton"`
	// shortcut: un seul téléphone à la fois, passer à une liste quand un deuxième appareil arrive.
	Tel *telephone `json:"tel,omitempty"`
	// Les casques de l'écosystème (casque.go). Absent tant qu'aucun n'y est entré.
	Casques []ajoute `json:"casques"`
	// Les notifications de Windows en goutte de verre (notifs.go), et le réglage que chaque appli avait avant.
	Verre     bool           `json:"verre,omitempty"`
	Bannieres map[string]int `json:"bannieres,omitempty"`
	// Le téléphone peut parcourir les dossiers de l'utilisateur sur ce PC (fichiers.go).
	Ouvert bool `json:"ouvert,omitempty"`
}

// avis : un message qui vient d'arriver sur le téléphone, ou un appel. Photo est l'identifiant de celle du contact, image son contenu.
type avis struct {
	Fil    int64  `json:"fil"`
	Nom    string `json:"nom"`
	Texte  string `json:"texte"`
	Photo  string `json:"photo"`
	image  []byte
	appel  bool   // le téléphone sonne ; sans nom : il ne sonne plus
	casque bool   // les écouteurs viennent d'arriver ici
	appli  string // la notification d'une autre appli de Windows : son identifiant ; ou « fichiers: » et le dossier où des fichiers viennent d'arriver
}

const (
	wifi = iota
	bluetooth
)

type noyau struct {
	mu        sync.Mutex
	cfg       config
	enAttente *telephone // QR affiché, pas encore scanné
	expire    time.Time
	voies     [2]*session // les liaisons ouvertes avec le téléphone : wifi et bluetooth
	radio     string      // l'adresse Bluetooth de ce PC, vide s'il est éteint
	mains     mains
	cote      string        // où doit sortir l'appel en cours : pc, tel, ou rien
	ordres    chan struct{} // réveille conduireMainsLibres

	casques       [2]casque
	casquePasse   sync.Mutex        // un passage à la fois
	casqueRepos   time.Time         // avant cette heure, une musique qui démarre ne fait rien
	casqueRoute   map[string]int    // les casques qui changent d'appareil, et vers lequel
	casqueSon     string            // le dernier appareil qui a joué : pc, tel, ou rien
	casqueNoms    map[string]string // leurs noms dans Windows
	casqueDouble  map[string]bool   // les écouteurs déjà vus connectés aux deux à la fois
	casqueDire    sync.Mutex
	casquePerdu   map[string]time.Time // depuis quand un casque n'est plus nulle part. Sous casqueDire
	casqueDernier string               // le dernier casque allumé ou écouté, parmi ceux qui suivent le son
	casquesMuets  []string             // ceux où le PC n'arrive pas à jouer en même temps que dans un autre
	casquePartage string               // les casques du PC qui jouent ensemble. Sous casqueDire
	casquesVus    []vueCasque          // ce qu'on a dit en dernier
	casqueOrdres  chan string
	casqueFait    chan bool

	bannieres    bannieres // les réglages de Windows, quand la goutte de verre peut remplacer ses bannières
	accord       int       // celui de l'utilisateur pour lire les notifications : 0 pas demandé, 1 donné, 2 refusé, -1 inconnu
	notifsOrdres chan string

	transferts map[string]context.CancelFunc // les fichiers en route d'un appareil à l'autre

	nav         *navigation
	fenetresNav int // combien de fenêtres de Navigateur écoutent

	abonnes  map[chan []byte]bool
	lecture  bool // la fenêtre Messages est au premier plan
	sonne    bool // un appel attend une réponse
	sonnerie sync.Mutex
	notifier func(avis)
}

func dossier() string {
	d := os.Getenv("ECHO_DIR")
	if d == "" {
		base, err := os.UserCacheDir() // %LOCALAPPDATA% sous Windows
		if err != nil {
			log.Fatal(err)
		}
		d = filepath.Join(base, "Echo-system")
	}
	if err := os.MkdirAll(d, 0o700); err != nil {
		log.Fatal(err)
	}
	return d
}

func lireConfig() (c config, err error) {
	b, err := os.ReadFile(filepath.Join(dossier(), "config.json"))
	if err != nil {
		return c, err
	}
	return c, json.Unmarshal(b, &c)
}

func (n *noyau) sauver() error {
	b, err := json.MarshalIndent(n.cfg, "", " ")
	if err != nil {
		return err
	}
	f := filepath.Join(dossier(), "config.json")
	if err := os.WriteFile(f+".tmp", b, 0o600); err != nil {
		return err
	}
	return os.Rename(f+".tmp", f)
}

func alea(n int) []byte {
	b := make([]byte, n)
	rand.Read(b)
	return b
}

func nouveauNoyau() (*noyau, error) {
	n := &noyau{abonnes: map[chan []byte]bool{}, transferts: map[string]context.CancelFunc{}, nav: ouvrirNavigation(), ordres: make(chan struct{}, 1), casqueNoms: map[string]string{}, casqueDouble: map[string]bool{}, casqueRoute: map[string]int{}, casquePerdu: map[string]time.Time{}, casqueOrdres: make(chan string), casqueFait: make(chan bool, 1), notifsOrdres: make(chan string, 4), accord: -1, notifier: func(avis) {}}
	c, err := lireConfig()
	if err != nil && !os.IsNotExist(err) {
		log.Printf("config illisible, on repart de zéro : %v", err)
		c = config{}
	}
	n.cfg = c
	if n.cfg.Jeton == "" {
		n.cfg.Jeton = hex.EncodeToString(alea(32))
	}
	return n, n.sauver()
}

type etat struct {
	PC       string      `json:"pc"`
	Relie    bool        `json:"relie"`
	Connecte bool        `json:"connecte"`
	Nom      string      `json:"nom"`
	Voie     string      `json:"voie"`  // bt ou wifi quand il est connecté
	Radio    bool        `json:"radio"` // ce PC a le Bluetooth allumé
	BT       bool        `json:"bt"`    // le téléphone est déjà venu en Bluetooth
	Mains    mains       `json:"mains"`
	Casques  []vueCasque `json:"casques"`
	Ouvert   bool        `json:"ouvert"` // le téléphone peut voir les fichiers de ce PC
	Verre    string      `json:"verre"`  // les notifications de Windows : « oui », « non », « accord » s'il manque, ou vide si c'est impossible
}

func nomPC() string {
	h, _ := os.Hostname()
	return h
}

func (n *noyau) etat() etat {
	n.mu.Lock()
	defer n.mu.Unlock()
	e := etat{PC: nomPC(), Relie: n.cfg.Tel != nil, Connecte: n.session(false) != nil, Radio: n.radio != "", Mains: n.mains, Casques: n.casquesVus, Ouvert: n.cfg.Ouvert}
	if n.bannieres != nil && n.accord >= 0 {
		e.Verre = map[bool]string{true: "oui", false: "non"}[n.cfg.Verre]
		if n.cfg.Verre && n.accord != 1 {
			e.Verre = "accord"
		}
	}
	if n.cfg.Tel != nil {
		e.Nom, e.BT = n.cfg.Tel.Nom, n.cfg.Tel.BT != ""
	}
	switch {
	case n.voies[bluetooth] != nil:
		e.Voie = "bt"
	case e.Connecte:
		e.Voie = "wifi"
	}
	return e
}

// session : le Bluetooth d'abord. Le Wi-Fi le remplace s'il manque, et l'aide pour ce qui est lourd. À appeler avec mu.
func (n *noyau) session(lourd bool) *session {
	if s := n.voies[bluetooth]; s != nil && !(lourd && n.voies[wifi] != nil) {
		return s
	}
	return n.voies[wifi]
}

func (n *noyau) diffuser(ev string, p any) {
	b, err := json.Marshal(map[string]any{"ev": ev, "p": p})
	if err != nil {
		return
	}
	n.mu.Lock()
	defer n.mu.Unlock()
	for ch := range n.abonnes {
		select {
		case ch <- b:
		default: // fenêtre trop lente : elle se recharge à la reconnexion
		}
	}
}

// adresses liste les IPv4 du PC, celle qui sort vers Internet en premier.
func adresses() []string {
	var l []string
	if c, err := net.Dial("udp4", "8.8.8.8:53"); err == nil {
		l = append(l, c.LocalAddr().(*net.UDPAddr).IP.String())
		c.Close()
	}
	ifs, _ := net.Interfaces()
	for _, i := range ifs {
		if i.Flags&net.FlagUp == 0 || i.Flags&net.FlagLoopback != 0 {
			continue
		}
		ads, _ := i.Addrs()
		for _, a := range ads {
			ip, ok := a.(*net.IPNet)
			if !ok || ip.IP.To4() == nil || ip.IP.IsLinkLocalUnicast() {
				continue
			}
			if s := ip.IP.String(); len(l) == 0 || s != l[0] {
				l = append(l, s)
			}
		}
	}
	return l
}

// associer prépare un nouveau QR code. Le précédent ne marche plus.
func (n *noyau) associer() (string, error) {
	t := &telephone{ID: hex.EncodeToString(alea(8)), Cle: alea(32)}
	n.mu.Lock()
	n.enAttente, n.expire = t, time.Now().Add(dureeQR)
	radio := n.radio
	n.mu.Unlock()
	b, err := json.Marshal(map[string]any{"i": t.ID, "k": t.Cle, "a": adresses(), "n": nomPC(), "b": radio})
	return "ECHO1:" + base64.RawURLEncoding.EncodeToString(b), err
}

func (n *noyau) oublier() error {
	n.mu.Lock()
	n.cfg.Tel, n.enAttente = nil, nil
	voies := n.voies
	err := n.sauver()
	n.mu.Unlock()
	for _, s := range voies {
		if s != nil {
			s.fermer()
		}
	}
	n.ordonner()
	n.diffuser("etat", n.etat())
	return err
}

func (n *noyau) chercher(id string) *telephone {
	n.mu.Lock()
	defer n.mu.Unlock()
	if t := n.cfg.Tel; t != nil && t.ID == id {
		return t
	}
	if t := n.enAttente; t != nil && t.ID == id && time.Now().Before(n.expire) {
		return t
	}
	return nil
}

// lien : le téléphone arrive, par cette voie.
func (n *noyau) lien(voie int) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) { n.accueillir(voie, w, r) }
}

func (n *noyau) accueillir(voie int, w http.ResponseWriter, r *http.Request) {
	ws, err := websocket.Accept(w, r, nil)
	if err != nil {
		return
	}
	defer ws.CloseNow()
	ws.SetReadLimit(4 << 10)
	ctx, stop := context.WithTimeout(context.Background(), 10*time.Second)
	defer stop()

	_, b, err := ws.Read(ctx)
	var h struct {
		ID string `json:"id"`
		N  []byte `json:"n"`
	}
	if err != nil || json.Unmarshal(b, &h) != nil || len(h.N) != 16 {
		return
	}
	t := n.chercher(h.ID)
	if t == nil {
		ws.Close(4001, "inconnu")
		return
	}
	nPC := alea(16)
	b, _ = json.Marshal(map[string]any{"n": nPC})
	if ws.Write(ctx, websocket.MessageText, b) != nil {
		return
	}
	recu, envoi, err := deriver(t.Cle, h.N, nPC)
	if err != nil {
		return
	}
	s := &session{ws: ws, recu: recu, envoi: envoi, attente: map[int64]chan paquet{}}
	s.fin, s.fermer = context.WithCancel(context.Background())
	defer s.fermer()

	// Le premier paquet chiffré prouve que le téléphone possède la clé.
	p, err := s.lire(ctx)
	var bonjour struct {
		Nom string `json:"nom"`
	}
	if err != nil || p.Ev != "bonjour" || json.Unmarshal(p.P, &bonjour) != nil {
		log.Printf("liaison refusée : %v", err)
		return
	}
	n.mu.Lock()
	if n.cfg.Tel != t && n.enAttente != t { // oublié ou remplacé entre-temps
		n.mu.Unlock()
		return
	}
	if n.enAttente == t {
		n.enAttente = nil
	}
	t.Nom = bonjour.Nom
	if voie == bluetooth {
		t.BT = r.RemoteAddr
	}
	n.cfg.Tel = t
	n.casquesVus = nil // il ne les a pas encore vus
	if err := n.sauver(); err != nil {
		log.Printf("sauvegarde impossible : %v", err)
	}
	ancienne, radio := n.voies[voie], n.radio
	n.voies[voie] = s
	n.mu.Unlock()
	if ancienne != nil {
		ancienne.fermer()
	}
	defer func() {
		n.mu.Lock()
		if n.voies[voie] == s {
			n.voies[voie] = nil
		}
		seul := n.session(false) == nil
		n.mu.Unlock()
		if seul {
			n.suivreAppels(nil)
			n.suivreCasque(surTel, casque{})
		}
		n.diffuser("etat", n.etat())
		log.Print("téléphone déconnecté : ", nomVoie[voie])
	}()
	moi, _ := json.Marshal(map[string]string{"nom": nomPC(), "bt": radio})
	if s.ecrire(paquet{Ev: "bonjour", P: moi}) != nil {
		return
	}
	log.Print("téléphone connecté : ", nomVoie[voie])
	n.ordonner()
	n.diffuser("etat", n.etat())
	ws.SetReadLimit(32 << 20) // les photos des MMS

	go func() {
		for {
			select {
			case <-s.fin.Done():
				ws.CloseNow()
				return
			case <-time.After(30 * time.Second):
				if voie == bluetooth {
					continue // le Bluetooth sait dire lui-même qu'il est coupé, et une photo y retarde les réponses
				}
				if !s.mu.TryLock() {
					continue // un gros envoi est en route : la réponse attendrait derrière lui
				}
				s.mu.Unlock()
				c, stop := context.WithTimeout(s.fin, time.Minute) // le temps qu'une grosse photo finisse d'arriver
				if ws.Ping(c) != nil {
					s.fermer()
				}
				stop()
			}
		}
	}()

	for {
		p, err := s.lire(s.fin)
		if err != nil {
			return
		}
		switch {
		case p.Ev == "recu":
			var m avis
			if json.Unmarshal(p.P, &m) != nil {
				continue
			}
			n.mu.Lock()
			lecture, notifier := n.lecture, n.notifier
			n.mu.Unlock()
			if !lecture {
				go func() { // la réponse du téléphone passe par cette boucle
					m.image = n.photo(m.Photo)
					notifier(m)
				}()
			}
			n.diffuser("recu", p.P)
		case p.Ev == "appels":
			n.suivreAppels(p.P)
			n.diffuser("appels", p.P)
		case p.Ev == "casque":
			var c casque
			if json.Unmarshal(p.P, &c) == nil {
				n.suivreCasque(surTel, c)
			}
		case p.Ev == "nav":
			go n.recevoirNavigation(p.P)
		case p.Ev == "demande":
			go n.demandeDuTelephone(s.fin, p.P)
		case p.Ev == "note": // pour notre journal
			var t string
			json.Unmarshal(p.P, &t)
			log.Printf("téléphone : %.200q", t)
		case p.Ev == "casque-demande": // l'utilisateur a touché ou glissé un casque, sur le téléphone
			var d demandeCasque
			if json.Unmarshal(p.P, &d) == nil {
				go func() {
					if err := n.demanderCasque(d.Adresse, d.Faire); err != nil {
						log.Print("écouteurs : ", err)
						n.montrerCasques(n.voirCasques(), err.Error())
					}
				}()
			}
		case p.Ev != "":
			n.diffuser(p.Ev, p.P)
		default:
			s.repondre(p)
		}
	}
}

// suivreAppels prévient quand le téléphone se met à sonner, puis quand il s'arrête.
func (n *noyau) suivreAppels(b json.RawMessage) {
	var p struct {
		Pc    bool                                `json:"pc"`
		Liste []struct{ Etat, Nom, Photo string } `json:"liste"`
	}
	json.Unmarshal(b, &p)
	a, cote := avis{appel: true}, ""
	for _, x := range p.Liste {
		if x.Etat == "sonne" {
			a.Nom, a.Photo, a.Texte = x.Nom, x.Photo, "Appel entrant"
		} else if cote = "tel"; p.Pc {
			cote = "pc"
		}
	}
	n.mu.Lock()
	if n.cote != cote {
		n.cote = cote
		defer n.ordonner()
	}
	change, notifier := n.sonne != (a.Nom != ""), n.notifier
	n.sonne = a.Nom != ""
	n.mu.Unlock()
	if change {
		go func() { // la réponse du téléphone passe par la boucle qui nous appelle
			a.image = n.photo(a.Photo)
			n.sonnerie.Lock()
			defer n.sonnerie.Unlock()
			n.mu.Lock()
			vrai := n.sonne == (a.Nom != "") // il a pu s'arrêter de sonner le temps d'avoir la photo
			n.mu.Unlock()
			if vrai {
				notifier(a)
			}
		}()
	}
}

// repondreRecherche aide un téléphone déjà relié à retrouver le PC quand son adresse change.
func (n *noyau) repondreRecherche(c net.PacketConn) {
	b := make([]byte, 256)
	for {
		k, de, err := c.ReadFrom(b)
		if err != nil {
			return
		}
		if id, ok := strings.CutPrefix(string(b[:k]), "ECHO?"); ok && n.chercher(id) != nil {
			c.WriteTo([]byte("ECHO!"+id), de)
		}
	}
}

// demarrer renvoie false si un noyau tourne déjà.
func (n *noyau) demarrer() bool {
	local, err := net.Listen("tcp4", "127.0.0.1:"+portLocal)
	if err != nil {
		return false
	}
	go http.Serve(local, n.web())
	mux := http.NewServeMux()
	mux.HandleFunc("/lien", n.lien(wifi))
	srv := &http.Server{Addr: ":" + portLien, Handler: mux, ReadHeaderTimeout: 10 * time.Second}
	go func() { log.Printf("port %s : %v", portLien, srv.ListenAndServe()) }()
	if u, err := net.ListenPacket("udp4", ":"+portLien); err == nil {
		go n.repondreRecherche(u)
	} else {
		log.Printf("recherche automatique indisponible : %v", err)
	}
	parBT, muxBT := make(attente), http.NewServeMux()
	muxBT.HandleFunc("/lien", n.lien(bluetooth))
	go http.Serve(parBT, muxBT)
	go servirBluetooth(parBT, func(a string) {
		n.mu.Lock()
		n.radio = a
		n.mu.Unlock()
		n.diffuser("etat", n.etat())
		if a != "" { // un téléphone déjà relié par le Wi-Fi apprend où nous trouver
			q, _ := json.Marshal(map[string]string{"bt": a})
			go n.appeler(context.Background(), "pc", q)
		}
	})
	go n.conduireMainsLibres(cheminMainsLibres)
	return true
}

// photo demande au téléphone la photo du contact. Sans réponse rapide, la notification montre sa lettre.
func (n *noyau) photo(id string) []byte {
	if id == "" {
		return nil
	}
	ctx, stop := context.WithTimeout(context.Background(), 1500*time.Millisecond)
	defer stop()
	q, _ := json.Marshal(map[string]string{"id": id})
	r, err := n.appeler(ctx, "image", q)
	var x struct {
		B []byte `json:"b"`
	}
	if err != nil || json.Unmarshal(r, &x) != nil {
		return nil
	}
	return x.B
}
