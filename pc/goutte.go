package main

import (
	"math"
	"runtime"
	"sync"
	"unicode/utf16"
)

// La notification d'un message : une goutte de verre qui sort de la barre des tâches, s'ouvre, puis repart par le même chemin.
// Ici, son dessin et ses mouvements ; goutte_windows.go lui donne une fenêtre, le bureau à courber et le texte.
// Les longueurs sont en points (dp) : ech pixels par point.

const (
	largeurGoutte = 372.0
	hauteurGoutte = 84.0
	margeGoutte   = 16.0 // jusqu'au bord de l'écran et à la barre des tâches
	bordGoutte    = 46.0 // place pour l'ombre et les rebonds
	dureeGoutte   = 6.0  // secondes
	rayonBouton   = 24.0
)

// Refuser et répondre : leur centre, compté depuis le bord gauche de la goutte ouverte.
var placeBoutons = [2]float64{274, 334}

/* ---- Les mouvements : des ressorts */

type ressort struct{ x, v, but, raideur, amorti float64 }

func (r *ressort) avancer(s float64) {
	r.v += (r.raideur*(r.but-r.x) - r.amorti*r.v) * s
	r.x += r.v * s
}
func (r *ressort) pose() bool { return math.Abs(r.but-r.x) < 0.15 && math.Abs(r.v) < 3 }

// calque : une image prémultipliée BGRA, prête à poser sur le verre.
type calque struct {
	l, h int
	px   []byte
}

// page : ce que dit une notification. Quand un autre message arrive, sa page pousse la précédente vers le haut.
type page struct {
	fil                   int64
	appli                 string
	photo, titre, texte   calque
	boutons               []calque // refuser, répondre
	place, dTitre, dTexte ressort
	hTitre, hTexte        float32 // leur place, comptée depuis le milieu de la goutte
}

type goutte struct {
	ech                        float64
	sombre                     bool
	y, l, tire, enfle          ressort // hauteur du centre, largeur, décalage sous la souris, gonflement quand on appuie
	pages                      []*page
	age, reste                 float64
	entree                     bool // elle monte encore, toute ronde
	sortie                     int  // 1 : se referme, 2 : redescend
	survol, prise, finie, jete bool
	appel                      bool // le téléphone sonne : elle reste jusqu'à ce qu'il s'arrête
}

func nouvelleGoutte(ech float64, sombre bool) *goutte {
	h := hauteurFenetre()
	return &goutte{
		ech: ech, sombre: sombre, entree: true, reste: dureeGoutte,
		y:     ressort{x: h + 74, but: h - margeGoutte - hauteurGoutte/2, raideur: 400, amorti: 23},
		l:     ressort{x: hauteurGoutte, but: hauteurGoutte, raideur: 330, amorti: 24},
		tire:  ressort{raideur: 460, amorti: 15},
		enfle: ressort{raideur: 640, amorti: 26},
	}
}
func largeurFenetre() float64 { return largeurGoutte + margeGoutte + bordGoutte }
func hauteurFenetre() float64 { return hauteurGoutte + margeGoutte + bordGoutte }

func (g *goutte) ajouter(p *page) {
	p.place = ressort{raideur: 330, amorti: 26}
	p.dTitre, p.dTexte = ressort{raideur: 400, amorti: 23}, ressort{raideur: 340, amorti: 22}
	if len(g.pages) > 0 {
		for _, a := range g.pages {
			a.place.but = -hauteurGoutte
		}
		p.place.x = hauteurGoutte
		g.enfle.v = 90 // elle sursaute
	} else {
		p.dTitre.x, p.dTexte.x = 64, 78
	}
	g.pages = append(g.pages, p)
	g.reste = dureeGoutte
	if g.sortie > 0 { // elle repartait : elle remonte
		g.sortie, g.entree, g.age = 0, true, 0
		g.y.but = hauteurFenetre() - margeGoutte - hauteurGoutte/2
	}
}

// fermer : jetee si on l'a poussée du doigt vers le bord.
func (g *goutte) fermer(jetee bool) {
	if g.sortie > 0 {
		return
	}
	g.sortie, g.jete, g.prise = 1, jetee, false
	if jetee {
		g.tire.but, g.tire.raideur, g.tire.amorti = largeurGoutte+margeGoutte+60, 160, 18
		return
	}
	g.l.but, g.l.raideur, g.l.amorti = hauteurGoutte, 520, 38
}

// avancer fait vivre la goutte pendant s secondes et dit si quelque chose bouge encore.
func (g *goutte) avancer(s float64) bool {
	g.age += s
	if !g.survol && !g.prise && !g.entree && !g.appel && g.sortie == 0 {
		if g.reste -= s; g.reste <= 0 {
			g.fermer(false)
		}
	}
	if g.entree && g.age > 0.21 {
		g.entree = false
		g.l.but = largeurGoutte
	}
	if g.sortie == 1 && !g.jete && g.l.x < hauteurGoutte+14 {
		g.sortie = 2
		g.y.but, g.y.raideur, g.y.amorti = hauteurFenetre()+110, 210, 16
	}
	g.finie = g.sortie == 2 && g.y.x > hauteurFenetre()+74 || g.jete && g.tire.x > largeurGoutte+margeGoutte+20
	bouge := g.entree || g.sortie > 0
	for n := math.Ceil(s / 0.004); n > 0; n-- {
		pas := s / math.Ceil(s/0.004)
		if !g.prise {
			g.tire.avancer(pas)
		}
		for _, r := range []*ressort{&g.y, &g.l, &g.enfle} {
			r.avancer(pas)
		}
		for _, p := range g.pages {
			p.place.avancer(pas)
			if g.age > 0.3 || g.pages[0] != p {
				p.dTitre.avancer(pas)
			}
			if g.age > 0.36 || g.pages[0] != p {
				p.dTexte.avancer(pas)
			}
		}
	}
	for len(g.pages) > 1 && g.pages[0].place.x < 4-hauteurGoutte {
		g.pages = g.pages[1:]
	}
	for _, r := range []*ressort{&g.y, &g.l, &g.tire, &g.enfle} {
		bouge = bouge || !r.pose()
	}
	for _, p := range g.pages {
		bouge = bouge || !p.place.pose() || !p.dTitre.pose() || !p.dTexte.pose()
	}
	return bouge || g.prise
}

// tirer : la goutte suit la souris de moins en moins vers la gauche, et librement vers le bord de l'écran.
func (g *goutte) tirer(dx float64) {
	g.prise = true
	if dx < 0 {
		dx = -26 * math.Tanh(-dx/90)
	}
	g.tire.x, g.tire.v = dx, 0
}
func (g *goutte) lacher() (clic bool) {
	x := g.tire.x
	g.prise = false
	if x > 80 {
		g.fermer(true)
	}
	return math.Abs(x) < 4
}

// bouton : celui qui est sous x, en points depuis le bord gauche de la fenêtre. -1 s'il n'y en a pas.
func (g *goutte) bouton(x float64) int {
	cx, _, l, _ := g.forme()
	for i, p := range placeBoutons {
		if g.appel && math.Abs(x-(cx-l/2)-p) < rayonBouton+4 {
			return i
		}
	}
	return -1
}

/* ---- Le dessin */

// forme : la goutte à cet instant, en points. Une goutte qui file s'allonge dans le sens de sa course.
func (g *goutte) forme() (x, y, l, h float64) {
	e := math.Min(18, math.Abs(g.y.v)*0.012)
	l, h = g.l.x-e*0.5+g.enfle.x, hauteurGoutte+e+g.enfle.x*0.6-math.Min(10, math.Abs(g.l.v)*0.004)
	return largeurFenetre() - margeGoutte - (g.l.x-g.enfle.x)/2 + g.tire.x, g.y.x, math.Max(l, h), h
}

func fin(x float64) float32 { return float32(math.Min(1, math.Max(0, x))) }

// Des courbes calculées une fois : elles ne dépendent que de la distance au bord, comptée en huitièmes de point.
var courbes = func() (t struct{ devie, doux, creux, dos, face, nuit, ombre [400]float32 }) {
	for i := range t.devie {
		x := float64(i) / 8
		b := math.Min(1, math.Max(0, 1-x/25))
		t.devie[i] = float32((0.55*b*b + 0.45*(1-math.Sqrt(1-b*b))) * 30) // la même lentille que dans ui/verre.js
		m := math.Min(1, math.Max(0, (x-4)/10))
		t.doux[i] = float32(m * m * (3 - 2*m)) // 0 : bords nets, 1 : milieu adouci, pour lire le texte
		cloche := func(c, l float64) float32 { return float32(math.Exp(-(x - c) * (x - c) / (l * l))) }
		t.creux[i], t.dos[i], t.face[i], t.nuit[i] = cloche(0.5, 0.7), cloche(5.5, 4), cloche(5, 3.5), cloche(2, 4)
		t.ombre[i] = float32(math.Exp(-x/11)*0.17 + math.Exp(-x/2.2)*0.05)
	}
	return
}()

// sous : l'entier juste en dessous, même pour un nombre négatif.
func sous(x float32) int { return int(x+4096) - 4096 }

func racine(x float32) float32 { return float32(math.Sqrt(float64(x))) }

// adoucir réduit le bureau au quart et le floute : le milieu de la goutte le montre sans qu'il gêne la lecture.
func adoucir(fond []byte, l, h, rayon int) (petit []float32, pl, ph int) {
	pl, ph = l/4, h/4
	petit = make([]float32, pl*ph*3)
	for y := range ph {
		for x := range pl {
			var s [3]int
			for j := range 4 {
				o := ((y*4+j)*l + x*4) * 4
				for i := 0; i < 16; i += 4 {
					s[0] += int(fond[o+i])
					s[1] += int(fond[o+i+1])
					s[2] += int(fond[o+i+2])
				}
			}
			for c := range 3 {
				petit[(y*pl+x)*3+c] = float32(s[c]) / 16
			}
		}
	}
	tmp := make([]float32, len(petit))
	passe := func(src, dst []float32, n, lignes, pas, saut int) {
		for i := range lignes {
			for c := range 3 {
				o := i*saut + c
				var s float32
				for k := -rayon; k <= rayon; k++ {
					s += src[o+min(n-1, max(0, k))*pas]
				}
				for x := range n {
					dst[o+x*pas] = s / float32(2*rayon+1)
					s += src[o+min(n-1, x+rayon+1)*pas] - src[o+max(0, x-rayon)*pas]
				}
			}
		}
	}
	for range 2 {
		passe(petit, tmp, pl, ph, 3, pl*3)
		passe(tmp, petit, ph, pl, pl*3, 3)
	}
	return
}

// dessiner peint la goutte dans dst (BGRA prémultiplié) par-dessus le bureau qu'elle recouvre, fond (BGRA), de l par h pixels.
func (g *goutte) dessiner(dst, fond []byte, l, h int) {
	clear(dst)
	ech := float32(g.ech)
	cx64, cy64, l64, h64 := g.forme()
	cx, cy, r := float32(cx64)*ech, float32(cy64)*ech, float32(h64/2)*ech
	demi := max(0, float32(l64)*ech/2-r) // la goutte est l'ensemble des points à moins de r d'un segment
	sol := float32(h)
	lien := 30 * ech * fin((0.42-g.age)*8) // en sortant de la barre des tâches, elle y tient encore un peu
	if g.sortie == 2 {
		lien = 30 * ech
	}
	petit, pl, ph := adoucir(fond, l, h, max(1, int(1.6*g.ech+0.5)))
	teinte, dose := [3]float32{255, 255, 255}, float32(0.5)
	if g.sombre {
		teinte, dose = [3]float32{50, 40, 35}, 0.6
	}
	ombre := float32(1)
	if g.sombre {
		ombre = 2.2
	}
	gauche := float32(cx64-l64/2) * ech

	// distance au bord, positive dedans, et direction du bord
	mesurer := func(x, y float32) (d, nx, ny float32) {
		dx, dy := x-cx, y-cy
		if dx > demi {
			dx -= demi
		} else if dx < -demi {
			dx += demi
		} else {
			dx = 0
		}
		n := racine(dx*dx + dy*dy)
		d = r - n
		if n > 0.001 {
			nx, ny = dx/n, dy/n
		}
		if s := y - sol; lien > 0 && s-d < lien && d-s < lien {
			a := 0.5 + 0.5*(d-s)/lien
			d = s + (d-s)*a + lien*a*(1-a)
			nx, ny = nx*a, ny*a-(1-a)
			if n = racine(nx*nx + ny*ny); n > 0.001 {
				nx, ny = nx/n, ny/n
			}
		} else if s > d {
			d, nx, ny = s, 0, -1
		}
		return
	}
	lire := func(x, y float32, c int) float32 { // le bureau, net
		x, y = min(max(x, 0), float32(l)-1.01), min(max(y, 0), float32(h)-1.01)
		i, j := int(x), int(y)
		u, v := x-float32(i), y-float32(j)
		o := (j*l+i)*4 + c
		return (float32(fond[o])*(1-u)+float32(fond[o+4])*u)*(1-v) + (float32(fond[o+l*4])*(1-u)+float32(fond[o+l*4+4])*u)*v
	}
	flou := func(x, y float32) (v [3]float32) {
		x, y = min(max(x/4-0.5, 0), float32(pl)-1.01), min(max(y/4-0.5, 0), float32(ph)-1.01)
		i, j := int(x), int(y)
		u, w := x-float32(i), y-float32(j)
		o, b := (j*pl+i)*3, ((j+1)*pl+i)*3
		for c := range v {
			v[c] = (petit[o+c]*(1-u)+petit[o+c+3]*u)*(1-w) + (petit[b+c]*(1-u)+petit[b+c+3]*u)*w
		}
		return
	}
	huitiemes := func(d float32) int { return min(len(courbes.devie)-1, int(d*8/ech)) }

	rangee := func(j int) {
		y := float32(j) + 0.5
		for i := range l {
			x := float32(i) + 0.5
			d, nx, ny := mesurer(x, y)
			plein := min(1, max(0, d+0.5))
			o := (j*l + i) * 4
			// l'ombre, un peu plus bas
			if plein < 1 {
				if e, _, _ := mesurer(x, y-9*ech); e > -46*ech {
					a := min(0.6, courbes.ombre[huitiemes(max(0, -e))]*ombre) * (1 - plein)
					dst[o+3] = byte(a * 255)
					if !g.sombre {
						dst[o], dst[o+1], dst[o+2] = byte(a*68), byte(a*42), byte(a*27)
					}
				}
				if plein == 0 {
					continue
				}
			}
			q := huitiemes(max(d, 0))
			k := courbes.devie[q] * ech
			ux, uy := x-nx*k, y-ny*k
			var v [3]float32
			doux := courbes.doux[q]
			if doux < 1 {
				e := k * 0.035 // le rouge et le bleu se courbent un peu différemment : les bords s'irisent
				v = [3]float32{lire(ux-nx*e, uy-ny*e, 0), lire(ux, uy, 1), lire(ux+nx*e, uy+ny*e, 2)}
			}
			if doux > 0 {
				f := flou(ux, uy)
				for c := range v {
					v[c] += (f[c] - v[c]) * doux
				}
			}
			gris := v[0]*0.114 + v[1]*0.587 + v[2]*0.299
			p := d / ech
			lumiere := -0.45*nx - 0.89*ny
			face, dos := max(lumiere, 0), max(-lumiere, 0)
			var creux, lum float32
			if g.sombre {
				lum = min(1, max(0, 1.3-p))*(0.13+0.55*face*racine(face)+0.34*dos*dos) + courbes.nuit[q]*(face*face*0.1+dos*dos*0.06)
			} else {
				creux = courbes.creux[q] * 0.09
				lum = min(1, max(0, 1.6-p))*(0.55+0.45*max(face, dos*dos))*0.5 + courbes.dos[q]*dos*racine(dos)*0.35 + courbes.face[q]*face*face*0.25
			}
			lum = min(1, lum)
			sombreur := [3]float32{97, 66, 43}
			for c := range v {
				a := min(255, max(0, gris+(v[c]-gris)*1.35))
				a += (teinte[c] - a) * dose
				a += (sombreur[c] - a) * creux
				a += (255 - a) * lum
				dst[o+c] = byte(a*plein + float32(dst[o+c]) + 0.5)
			}
			dst[o+3] = byte(min(255, plein*255+float32(dst[o+3])+0.5))
			// le contenu, au bord gauche de la goutte
			if d < 1 {
				continue
			}
			for _, p := range g.pages {
				haut := cy + float32(p.place.x)*ech
				poser(dst[o:o+4], &p.photo, sous(x-gauche-16*ech), sous(y-haut+26*ech), d)
				poser(dst[o:o+4], &p.titre, sous(x-gauche-82*ech), sous(y-haut-(float32(p.dTitre.x)+p.hTitre)*ech), d)
				poser(dst[o:o+4], &p.texte, sous(x-gauche-82*ech), sous(y-haut-(float32(p.dTexte.x)+p.hTexte)*ech), d)
				for i := range p.boutons {
					poser(dst[o:o+4], &p.boutons[i], sous(x-gauche-float32(placeBoutons[i]-rayonBouton)*ech), sous(y-haut-float32(p.dTexte.x-rayonBouton)*ech), d)
				}
			}
		}
	}
	var wg sync.WaitGroup
	n := min(4, runtime.NumCPU())
	for k := range n {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for j := k; j < h; j += n {
				rangee(j)
			}
		}()
	}
	wg.Wait()
}

func poser(dst []byte, c *calque, x, y int, d float32) {
	if x < 0 || y < 0 || x >= c.l || y >= c.h {
		return
	}
	s := c.px[(y*c.l+x)*4:]
	if s[3] == 0 {
		return
	}
	k := min(256, int(d*64)) // rien ne dépasse du bord
	a := 255 - int(s[3])*k/256
	for i := range 4 {
		dst[i] = byte((int(dst[i])*a+127)/255 + int(s[i])*k/256)
	}
}

// disque découpe une photo en rond, ou pose un disque pâle.
func disque(d int, couleur func(x, y int) (r, v, b uint32)) calque {
	c := calque{d, d, make([]byte, d*d*4)}
	r := float64(d) / 2
	for y := range d {
		for x := range d {
			a := math.Min(1, math.Max(0, r-math.Hypot(float64(x)+0.5-r, float64(y)+0.5-r)+0.5))
			if a == 0 {
				continue
			}
			rr, vv, bb := couleur(x, y)
			o := (y*d + x) * 4
			c.px[o], c.px[o+1], c.px[o+2], c.px[o+3] = byte(float64(bb)*a), byte(float64(vv)*a), byte(float64(rr)*a), byte(255*a)
		}
	}
	return c
}

// Mêmes teintes et même choix que dans les fenêtres (ui/base.js) et sur Android : la même personne a la même couleur partout.
var teintes = [][2]uint32{{0xd3e4ff, 0x0b57d0}, {0xe9ddff, 0x6e3ad6}, {0xffd8e8, 0xc2185b}, {0xffdad5, 0xc5281f}, {0xffdfc2, 0xb04a00},
	{0xfde9a2, 0x835600}, {0xccefd3, 0x12733a}, {0xc1eee8, 0x00766b}, {0xc8eafb, 0x02709f}, {0xdde0ff, 0x3d4ed1}}

func teinteDe(nom string) (pale, vif uint32) {
	var h int32
	for _, u := range utf16.Encode([]rune(nom)) {
		h = 31*h + int32(u)
	}
	t := teintes[uint32(h&0x7fffffff)%uint32(len(teintes))]
	return t[0], t[1]
}
