"""Les logos de la suite : un symbole violet, à plat, en deux couches, sur une tuile blanche.

La couche du fond est foncée. Celle de devant fond du lilas au violet, et s'éclaircit là où elle recouvre l'autre, comme un verre dépoli.

    pip install numpy scipy pillow cairocffi svgpathtools
    python3 logos/dessiner.py
"""
import math, pathlib
import cairocffi as cairo
import numpy as np
from PIL import Image
from scipy.ndimage import distance_transform_edt as distance, gaussian_filter as flou
from svgpathtools import parse_path

ICI = pathlib.Path(__file__).parent
RACINE = ICI.parent
N = 1024
yy, xx = np.mgrid[0:N, 0:N] + .5
LILAS, VIF, VIOLET, FONCE = "#ecb4ff", "#a566ff", "#7438f6", "#4a20da"


# ---- Les formes : de 0 (dehors) à 1 (dedans), sur 1024 points

def forme(*dessins):
    s = cairo.ImageSurface(cairo.FORMAT_A8, N * 3, N * 3)
    c = cairo.Context(s)
    c.scale(3, 3)
    c.set_line_join(cairo.LINE_JOIN_ROUND)
    for dessin in dessins:
        dessin(c)
    a = np.frombuffer(s.get_data(), np.uint8).reshape(N * 3, s.get_stride())[:, :N * 3]
    return np.asarray(Image.fromarray(a.copy()).resize((N, N), Image.BOX)) / 255


def cadre(cx, cy, l, h, r, trait=0):
    """Un rectangle arrondi, plein ou d'une certaine épaisseur. r : un rayon, ou quatre (haut gauche, haut droite, bas droite, bas gauche)."""
    a, b, d, e = (r,) * 4 if np.isscalar(r) else r
    x, y, p = cx - l / 2, cy - h / 2, math.pi / 2

    def dessin(c):
        c.new_path()
        c.arc(x + a, y + a, a, 2 * p, 3 * p)
        c.arc(x + l - b, y + b, b, -p, 0)
        c.arc(x + l - d, y + h - d, d, 0, p)
        c.arc(x + e, y + h - e, e, p, 2 * p)
        c.close_path()
        c.set_line_width(trait)
        c.stroke() if trait else c.fill()
    return dessin


def trace(d, echelle=1., dx=0., dy=0., trait=0.):
    """Un tracé SVG, rempli et épaissi."""
    def dessin(c):
        c.new_path()
        for morceau in parse_path(d):
            for t in np.linspace(0, 1, 60, endpoint=False):
                z = morceau.point(t)
                c.line_to(z.real * echelle + dx, z.imag * echelle + dy)
        c.close_path()
        c.set_line_width(trait)
        c.fill_preserve()
        c.stroke()
    return dessin


def adoucir(f, r):
    """Arrondit les angles rentrants d'une forme, sans toucher aux autres."""
    return np.maximum(f, np.clip(distance(distance(f < .5) <= r) - r, 0, 1))


# ---- Les couleurs, mélangées dans OKLab : un fondu ne passe jamais par du gris

M1 = np.array([[.4122214708, .5363325363, .0514459929], [.2119034982, .6806995451, .1073969566], [.0883024619, .2817188376, .6299787005]])
M2 = np.array([[.2104542553, .793617785, -.0040720468], [1.9779984951, -2.428592205, .4505937099], [.0259040371, .7827717662, -.808675766]])


def lab(hexa):
    c = np.array([int(hexa[i:i + 2], 16) for i in (1, 3, 5)]) / 255
    return M2 @ np.cbrt(M1 @ np.where(c <= .04045, c / 12.92, ((c + .055) / 1.055) ** 2.4))


def rvb(couleurs):
    c = np.clip((couleurs @ np.linalg.inv(M2).T) ** 3 @ np.linalg.inv(M1).T, 0, 1)
    return np.where(c <= .0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - .055)


def fondu(x0, y0, x1, y1, *arrets):
    """Un dégradé d'un point à l'autre. arrets : (place de 0 à 1, couleur)."""
    dx, dy = x1 - x0, y1 - y0
    t = ((xx - x0) * dx + (yy - y0) * dy) / (dx * dx + dy * dy)
    c = np.array([lab(h) for _, h in arrets])
    return np.stack([np.interp(t, [a for a, _ in arrets], c[:, i]) for i in range(3)], -1)


def lueur(fond, couleur, force):
    return fond + (lab(couleur) - fond) * np.clip(force, 0, 1)[..., None]


def poser(*calques):
    """(couleurs, forme), de l'arrière vers l'avant."""
    c, a = np.zeros((N, N, 3)), np.zeros((N, N, 1))
    for couleurs, f in calques:
        f = f[..., None]
        n = f + a * (1 - f)
        c, a = (rvb(couleurs) * f + c * a * (1 - f)) / np.maximum(n, 1e-6), n
    grain = (np.random.default_rng(1).random((N, N, 1)) - .5) / 255  # invisible : il évite les bandes dans les fondus
    return Image.fromarray((np.clip(np.concatenate([c + grain, a], -1), 0, 1) * 255 + .5).astype(np.uint8))


BLANC = np.broadcast_to(lab("#ffffff"), (N, N, 3))


# ---- Les symboles

def echo():
    """Deux carrés passés l'un dans l'autre : deux appareils reliés."""
    a, b = forme(cadre(412, 612, 340, 340, 104, 92)), forme(cadre(612, 412, 340, 340, 104, 92))
    croise = lambda p: np.exp(-((xx - p) ** 2 + (yy - p) ** 2) / (2 * 84 ** 2))
    c1, c2 = croise(442), croise(582)
    fa = lueur(fondu(260, 420, 560, 830, (0, "#8443fb"), (1, FONCE)), "#c58cff", c2 * .95)
    fb = lueur(fondu(560, 196, 680, 628, (0, LILAS), (.5, "#a868ff"), (1, "#7a3cf8")), "#e6bcff", c1 * .95)
    # chacun passe devant l'autre une fois
    return Image.composite(poser((fa, a), (fb, b)), poser((fb, b), (fa, a)), Image.fromarray(((c1 > c2) * 255).astype(np.uint8)))


def messages():
    bulle = forme(cadre(512, 474, 612, 462, 168))
    pointe = forme(trace("M206 470V784C206 826 256 846 287 818C346 762 404 718 492 705L560 470Z"))
    couleur = fondu(512, 243, 512, 705, (0, LILAS), (.45, VIF), (.8, "#7d42fb"), (1, VIOLET))
    return poser((fondu(206, 560, 206, 840, (0, "#7d45fa"), (1, "#6630ee")), pointe),
                 (lueur(couleur, "#b67aff", flou(pointe * (1 - bulle), 60) * 1.5), bulle),
                 (BLANC, forme(cadre(512, 416, 316, 58, 29), cadre(446, 532, 184, 58, 29))))


# Le combiné de Lucide, dans un carré de 24.
TEL = "M13.832 16.568a1 1 0 0 0 1.213-.303l.355-.465A2 2 0 0 1 17 15h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2A18 18 0 0 1 2 4a2 2 0 0 1 2-2h3a2 2 0 0 1 2 2v3a2 2 0 0 1-.8 1.6l-.468.351a1 1 0 0 0-.292 1.233 14 14 0 0 0 6.392 6.384z"


def telephone():
    """Le combiné d'un seul tenant : un seul fondu, d'un bout à l'autre."""
    u = 25.5
    g = lambda v: 214 + v * u
    return poser((lueur(fondu(g(3), g(1), g(20), g(21), (0, LILAS), (.3, "#b070ff"), (.62, "#8445fc"), (1, VIOLET)),
                        "#c48cff", np.exp(-((xx - g(22)) ** 2 + (yy - g(16)) ** 2) / (2 * 120 ** 2)) * .55), adoucir(forme(trace(TEL, u, g(0), g(0) - 16, 56)), 60)))


def contacts():
    tete, corps = forme(cadre(512, 340, 284, 284, 142)), forme(cadre(512, 692, 560, 316, (216, 216, 104, 104)))
    return poser((lueur(fondu(0, 534, 0, 850, (0, "#a05eff"), (.5, "#7539f6"), (1, FONCE)), "#e2b0ff", flou(tete, 62) * 2.6), corps),
                 (fondu(0, 198, 0, 482, (0, LILAS), (.55, "#b678ff"), (1, "#9152ff")), tete))


def pay():
    """Une carte : un seul fondu, la bande à peine plus foncée que lui."""
    carte = forme(cadre(512, 512, 640, 444, 104))
    couleur = fondu(0, 290, 0, 734, (0, LILAS), (.45, VIF), (.8, "#7d42fb"), (1, VIOLET))
    return poser((couleur, carte),
                 (fondu(192, 0, 832, 0, (0, "#a566ff"), (1, "#7d42fb")), carte * ((yy > 392) & (yy < 466))),
                 (BLANC, forme(cadre(346, 610, 150, 54, 27))))


def maps():
    """Un repère planté dans un bout de carte."""
    sol = forme(trace("M512 566L846 716L512 866L178 716Z", trait=88))
    pointe = forme(trace("M512 744C446 664 330 552 330 408C330 306 412 226 512 226C612 226 694 306 694 408C694 552 578 664 512 744Z", trait=36))
    return poser((lueur(fondu(178, 0, 846, 0, (0, "#7d45fa"), (1, FONCE)), "#d9a6ff", flou(pointe, 44) * 1.9), sol),
                 (fondu(512, 208, 512, 760, (0, LILAS), (.45, VIF), (.8, "#7d42fb"), (1, VIOLET)), pointe),
                 (BLANC, forme(cadre(512, 402, 150, 150, 75))))


def fichiers():
    """Un dossier : le dos foncé avec son onglet, la face devant, et le bout d'une feuille entre les deux."""
    dos = forme(trace("M236 300H428C452 300 466 306 482 322L520 360H788V700H236Z", trait=88))
    feuille = forme(cadre(512, 460, 440, 250, 48))
    face = forme(cadre(512, 612, 640, 372, (92, 92, 116, 116)))
    return poser((lueur(fondu(0, 256, 0, 600, (0, "#7d45fa"), (1, FONCE)), "#d9a6ff", flou(face, 40) * .9), dos),
                 (fondu(0, 335, 0, 430, (0, "#ffffff"), (1, "#ecd6ff")), feuille),
                 (fondu(512, 426, 512, 798, (0, LILAS), (.42, VIF), (.8, "#7d42fb"), (1, VIOLET)), face),
                 (BLANC, forme(cadre(512, 708, 190, 54, 27))))


def galerie():
    """Deux photos l'une sur l'autre. Celle de devant montre un soleil et des collines."""
    dessous = forme(cadre(592, 424, 484, 420, 112))
    dessus = forme(cadre(448, 590, 540, 440, 116))
    collines = forme(trace("M150 830L366 588L486 716L572 632L760 830Z", trait=56)) * dessus
    return poser((lueur(fondu(700, 214, 760, 634, (0, "#8a4bfc"), (1, FONCE)), "#dcaaff", flou(dessus, 46) * 1.1), dessous),
                 (fondu(448, 370, 448, 810, (0, LILAS), (.55, "#b272ff"), (1, VIF)), dessus),
                 (fondu(0, 560, 0, 810, (0, "#8a4dfd"), (1, "#6a30ee")), collines),
                 (BLANC, forme(cadre(566, 494, 104, 104, 52))))


def navigateur():
    """Le monde et ce qui en fait le tour : deux anneaux passés l'un dans l'autre, comme les deux carrés d'Echo-system."""
    def anneau(a, b, angle, trait):
        def dessin(c):
            c.save()
            c.translate(512, 512)
            c.rotate(math.radians(angle))
            c.scale(a, b)
            c.new_path()
            c.arc(0, 0, 1, 0, 2 * math.pi)
            c.close_path()
            c.restore()
            c.set_line_width(trait)
            c.stroke()
        return forme(dessin)
    monde, tour = anneau(232, 232, 0, 94), anneau(372, 118, -30, 84)
    devant = (xx - 512) * math.sin(math.radians(30)) + (yy - 512) * math.cos(math.radians(30)) > 0  # la moitié basse du tour passe devant
    fm = lueur(fondu(300, 300, 660, 800, (0, "#8443fb"), (1, FONCE)), "#c58cff", flou(monde * tour, 30) * 2.6 * devant * .95)
    ft = fondu(840, 250, 190, 760, (0, LILAS), (.5, "#a868ff"), (1, "#7a3cf8"))
    return Image.composite(poser((fm, monde), (ft, tour)), poser((ft, tour), (fm, monde)), Image.fromarray((devant * 255).astype(np.uint8)))


# ---- La tuile et les exports

def tuile(s, echelle=1.):
    """Blanche en haut, à peine violette en bas. echelle : la taille du symbole."""
    y, x = np.abs((np.mgrid[0:N * 2, 0:N * 2] + .5) / N - 1)
    f = Image.fromarray((255 + (np.array([238, 234, 250]) - 255) * np.broadcast_to(np.linspace(0, 1, N)[:, None, None], (N, N, 3))).astype(np.uint8)).convert("RGBA")
    n = round(N * echelle)
    d = (n - N) // 2
    f.alpha_composite(s.resize((n, n), Image.LANCZOS).crop((d, d, d + N, d + N)))
    f.putalpha(Image.fromarray(((x ** 4.6 + y ** 4.6 <= 1) * 255).astype(np.uint8)).resize((N, N), Image.BOX))
    return f


def main():
    for dessin in (echo, messages, telephone, contacts, pay, maps, fichiers, galerie, navigateur):
        nom = dessin.__name__
        s = dessin()
        entier = tuile(s)
        entier.resize((512, 512), Image.LANCZOS).save(ICI / f"{nom}.png")
        # Android : le symbole tient dans la zone sûre (66 des 108 dp) ; le blanc est à part, dans ic_fond.xml.
        calque = Image.new("RGBA", (432, 432))
        calque.alpha_composite(s.resize((290, 290), Image.LANCZOS), (71, 71))
        calque.save(RACINE / ("maps/commun/android/res" if nom == "maps" else "android/app/src/main/res") / f"drawable-xxxhdpi/ic_{nom}.webp", quality=95, method=6)
        if nom == "pay":  # Echo-pay n'existe que sur le téléphone
            continue
        # Windows montre aussi ces logos en tout petit : le symbole y prend plus de place.
        petit = tuile(s, 1.24)
        tailles = [(petit if t <= 32 else entier).resize((t, t), Image.LANCZOS) for t in (256, 128, 64, 48, 32, 24, 16)]
        tailles[0].save(RACINE / ("maps/pc/winres" if nom == "maps" else "pc/winres") / f"{'echo-system' if nom == 'echo' else nom}.ico", append_images=tailles[1:], sizes=[t.size for t in tailles])
        if nom != "echo":
            entier.resize((192, 192), Image.LANCZOS).save(RACINE / f"pc/ui/{nom}.png")


main()
