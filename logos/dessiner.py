"""Les logos de la suite : un symbole violet en vrai relief, éclairé dans Blender, posé sur une tuile blanche.

    pip install bpy scipy cairocffi svgpathtools pillow
    python3 logos/dessiner.py        (une vingtaine de minutes sans carte graphique)

Les rendus restent dans le dossier temporaire : relancer ne refait que l'export. Pour en redessiner un, effacer les siens.
"""
import math, pathlib, tempfile
import numpy as np
import bpy, addon_utils  # dans cet ordre : bpy apporte l'autre
from PIL import Image, ImageFilter
from scipy import ndimage

ICI = pathlib.Path(__file__).parent
RACINE = ICI.parent
RENDUS = pathlib.Path(tempfile.gettempdir()) / "logos-echo-system"
N = 1024

# ---- Les dessins : distances signées (positives dedans), en points sur 1024
yy, xx = np.mgrid[0:N, 0:N] + .5


def distances(dessin):
    """dessin(c) trace en noir dans un contexte cairo de 1024 points ; on en tire la distance exacte au contour."""
    import cairocffi as cairo
    K = 3
    s = cairo.ImageSurface(cairo.FORMAT_A8, N * K, N * K)
    c = cairo.Context(s)
    c.scale(K, K)
    c.set_line_join(cairo.LINE_JOIN_ROUND)
    c.set_line_cap(cairo.LINE_CAP_ROUND)
    dessin(c)
    a = np.frombuffer(s.get_data(), np.uint8).reshape(N * K, s.get_stride())[:, :N * K] > 127
    d = ndimage.distance_transform_edt(a) - ndimage.distance_transform_edt(~a)
    return ndimage.gaussian_filter(d, 2.2)[K // 2::K, K // 2::K] / K


def cadre(c, cx, cy, l, h, r):
    """Un rectangle arrondi. r : un rayon, ou quatre (haut gauche, haut droite, bas droite, bas gauche)."""
    a, b, d, e = (r,) * 4 if np.isscalar(r) else r
    x, y, p = cx - l / 2, cy - h / 2, math.pi / 2
    c.new_sub_path()
    c.arc(x + a, y + a, a, 2 * p, 3 * p)
    c.arc(x + l - b, y + b, b, -p, 0)
    c.arc(x + l - d, y + h - d, d, 0, p)
    c.arc(x + e, y + h - e, e, p, 2 * p)
    c.close_path()


def trace(c, d, echelle, dx, dy, trait):
    """Un tracé SVG, rempli et épaissi."""
    from svgpathtools import parse_path
    for i, z in enumerate(seg.point(t) for seg in parse_path(d) for t in np.linspace(0, 1, 60, endpoint=False)):
        (c.line_to if i else c.move_to)(z.real * echelle + dx, z.imag * echelle + dy)
    c.close_path()
    c.fill_preserve()
    c.set_line_width(trait)
    c.stroke()


# ---- Le relief : une arête largement arrondie, et un dessus à peine bombé

def relief(d, epaisseur, arrondi, bombe=0.):
    t = np.clip(d / arrondi, 0, 1)
    h = epaisseur * np.sqrt(1 - (1 - t) ** 2.4)
    if bombe:
        h = h + bombe * (1 - np.exp(-np.maximum(d, 0) / 70)) * (d > 0)
    return h


def maille(nom, h, dedans, matiere, pas=2):
    """Une surface à partir d'un relief, découpée au contour."""
    H = h[pas // 2::pas, pas // 2::pas]
    M = dedans[pas // 2::pas, pas // 2::pas]
    M = ndimage.binary_dilation(M, iterations=1)
    n = H.shape[0]
    ys, xs = np.nonzero(M)
    index = -np.ones((n, n), int)
    index[ys, xs] = np.arange(len(ys))
    X = (xs * pas + pas / 2 + .5 - N / 2) / N * 10
    Y = -(ys * pas + pas / 2 + .5 - N / 2) / N * 10
    Z = H[ys, xs] / N * 10
    a, b, c, d = index[:-1, :-1], index[:-1, 1:], index[1:, 1:], index[1:, :-1]
    ok = (a >= 0) & (b >= 0) & (c >= 0) & (d >= 0)
    q = np.stack([a[ok], d[ok], c[ok], b[ok]], 1)
    m = bpy.data.meshes.new(nom)
    m.from_pydata(np.stack([X, Y, Z], 1).tolist(), [], q.tolist())
    m.polygons.foreach_set("use_smooth", [True] * len(m.polygons))
    m.update()
    o = bpy.data.objects.new(nom, m)
    bpy.context.scene.collection.objects.link(o)
    m.materials.append(matiere)
    return o


def lin(hexa):
    return [((int(hexa[i:i + 2], 16) / 255 + .055) / 1.055) ** 2.4 if int(hexa[i:i + 2], 16) > 10 else int(hexa[i:i + 2], 16) / 255 / 12.92 for i in (1, 3, 5)] + [1]


def violet(haut="#A274FF", bas="#4A12CC", rugueux=.36):
    m = bpy.data.materials.new("violet")
    m.use_nodes = True
    nt = m.node_tree
    p = nt.nodes["Principled BSDF"]
    g = nt.nodes.new("ShaderNodeValToRGB")
    g.color_ramp.elements[0].color, g.color_ramp.elements[1].color = lin(bas), lin(haut)
    pos = nt.nodes.new("ShaderNodeNewGeometry")
    sep = nt.nodes.new("ShaderNodeSeparateXYZ")
    mp = nt.nodes.new("ShaderNodeMapRange")
    mp.inputs[1].default_value, mp.inputs[2].default_value = -2.9, 2.9
    nt.links.new(pos.outputs["Position"], sep.inputs[0])
    nt.links.new(sep.outputs["Y"], mp.inputs[0])
    nt.links.new(mp.outputs[0], g.inputs[0])
    nt.links.new(g.outputs[0], p.inputs["Base Color"])
    p.inputs["Roughness"].default_value = rugueux
    p.inputs["Coat Weight"].default_value = 1
    p.inputs["Coat Roughness"].default_value = .07
    p.inputs["Subsurface Weight"].default_value = .12
    p.inputs["Subsurface Radius"].default_value = (.5, .25, .9)
    return m


def lampe(nom, ou, vers, taille, force, couleur=(1, 1, 1)):
    import mathutils
    l = bpy.data.lights.new(nom, "AREA")
    l.shape = "RECTANGLE"
    l.size, l.size_y = taille
    l.energy, l.color = force, couleur
    o = bpy.data.objects.new(nom, l)
    o.location = ou
    o.rotation_euler = (mathutils.Vector(vers) - mathutils.Vector(ou)).to_track_quat("-Z", "Y").to_euler()
    bpy.context.scene.collection.objects.link(o)


def scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    addon_utils.enable("cycles")
    s = bpy.context.scene
    s.render.engine = "CYCLES"
    s.cycles.device = "CPU"
    s.cycles.samples = 64
    s.cycles.use_denoising = True
    s.cycles.max_bounces = 6
    s.render.resolution_x = s.render.resolution_y = N
    s.render.film_transparent = True
    s.render.image_settings.file_format = "PNG"
    s.render.image_settings.color_mode = "RGBA"
    s.view_settings.view_transform = "Standard"
    s.world = bpy.data.worlds.new("m")
    s.world.use_nodes = True
    # le studio éclaire doucement partout, mais ne se reflète presque pas : la couleur reste franche
    nt = s.world.node_tree
    f = nt.nodes["Background"]
    f.inputs[0].default_value = (.86, .82, 1, 1)
    lp, mr = nt.nodes.new("ShaderNodeLightPath"), nt.nodes.new("ShaderNodeMapRange")
    mr.inputs[3].default_value, mr.inputs[4].default_value = .62, .10
    nt.links.new(lp.outputs["Is Glossy Ray"], mr.inputs[0])
    nt.links.new(mr.outputs[0], f.inputs[1])
    c = bpy.data.cameras.new("c")
    c.type, c.ortho_scale = "ORTHO", 10
    o = bpy.data.objects.new("c", c)
    o.location = (0, 0, 20)
    s.collection.objects.link(o)
    s.camera = o
    # le sol ne garde que l'ombre
    bpy.ops.mesh.primitive_plane_add(size=40)
    sol = bpy.context.object
    sol.is_shadow_catcher = True
    m = bpy.data.materials.new("sol")
    m.use_nodes = True
    m.node_tree.nodes["Principled BSDF"].inputs["Base Color"].default_value = (.9, .88, .95, 1)
    sol.data.materials.append(m)
    # une grande boîte à lumière en haut à gauche, un filet en bas à droite, une réglette pour un reflet net
    lampe("cle", (-6, 9, 11), (0, 0, 0), (7, 7), 1500)
    lampe("filet", (9, -8, 4), (0, 0, 0), (4, 13), 560, (.80, .68, 1))
    lampe("reglette", (-1, 9.5, 4.2), (0, 0, .4), (9, .9), 300)
    return s


def rendre(sortie):
    """Deux images : le symbole seul, puis son ombre seule. Leurs bords restent propres."""
    s = bpy.context.scene
    sol = next(o for o in s.objects if o.is_shadow_catcher)
    formes = [o for o in s.objects if o.type == "MESH" and o is not sol]
    for nom in ("forme", "ombre"):
        for o in formes:
            o.visible_camera = nom == "forme"
        sol.hide_render = nom == "forme"
        s.render.filepath = f"{sortie}-{nom}.png"
        bpy.ops.render.render(write_still=True)


TEL = "M13.832 16.568a1 1 0 0 0 1.213-.303l.355-.465A2 2 0 0 1 17 15h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2A18 18 0 0 1 2 4a2 2 0 0 1 2-2h3a2 2 0 0 1 2 2v3a2 2 0 0 1-.8 1.6l-.468.351a1 1 0 0 0-.292 1.233 14 14 0 0 0 6.392 6.384z"


def graver(h, e, fond, doux=11):
    k = np.clip(e / doux + .5, 0, 1)
    return h - k * k * (3 - 2 * k) * fond


def messages():
    def bulle(c):
        cadre(c, 512, 474, 612, 462, 168)
        c.fill()
        # la pointe descend droit du bord gauche
        c.move_to(230, 480); c.line_to(230, 784); c.curve_to(230, 806, 254, 814, 270, 800); c.curve_to(330, 748, 384, 705, 470, 690); c.close_path()
        c.set_line_width(48); c.fill_preserve(); c.stroke()
    d = distances(bulle)
    def lignes(c):
        cadre(c, 512, 416, 316, 58, 29); c.fill()
        cadre(c, 446, 532, 184, 58, 29); c.fill()
    maille("bulle", graver(relief(d, 104, 96, 16), distances(lignes), 52), d > -1.2, violet())


def telephone():
    d = distances(lambda c: trace(c, TEL, 25.5, 512 - 12 * 25.5 + 8, 512 - 12 * 25.5 - 8, 56))
    maille("tel", relief(d, 112, 78, 12), d > -1.2, violet())


def contacts():
    v = violet()
    t = distances(lambda c: (c.arc(512, 340, 142, 0, 7), c.fill()))
    b = distances(lambda c: (cadre(c, 512, 692, 560, 316, (216, 216, 104, 104)), c.fill()))
    maille("tete", relief(t, 128, 128), t > -1.2, v)
    maille("corps", relief(b, 108, 104, 14), b > -1.2, v)


def echo():
    """Deux carrés arrondis passés l'un dans l'autre : deux appareils reliés."""
    v1, v2 = violet("#B391FF", "#6A32E6"), violet("#8A55FF", "#3A0EAA")
    ep = 92
    def anneau(cx, cy, t, r):
        def dessin(c):
            cadre(c, cx, cy, t - ep, t - ep, r - ep / 2)
            c.set_line_width(ep)
            c.stroke()
        return distances(dessin)
    a, b = anneau(412, 612, 432, 150), anneau(612, 412, 432, 150)
    croix = lambda x, y: np.exp(-((xx - x) ** 2 + (yy - y) ** 2) / (2 * 78 ** 2))
    c1, c2 = croix(396 + ep / 2, 396 + ep / 2), croix(628 - ep / 2, 628 - ep / 2)
    maille("a", relief(a, 66, 40) + 40 + 74 * c2 - 40 * c1, a > -1.2, v1)
    maille("b", relief(b, 66, 40) + 40 + 74 * c1 - 40 * c2, b > -1.2, v2)


def pay():
    """Une carte. Pour Echo-pay, à venir."""
    d = distances(lambda c: (cadre(c, 512, 512, 640, 444, 104), c.fill()))
    h = graver(relief(d, 100, 84, 12), distances(lambda c: (c.rectangle(0, 390, N, 74), c.fill())), 44)
    maille("carte", graver(h, distances(lambda c: (cadre(c, 340, 612, 150, 52, 26), c.fill())), 44), d > -1.2, violet())


# ---- La tuile et les exports

def symbole(nom):
    """Le symbole sur son ombre, teintée de violet."""
    o = np.asarray(Image.open(RENDUS / f"{nom}-ombre.png").convert("RGBA"))[..., 3]
    image = Image.new("RGBA", (N, N), (58, 20, 140, 0))
    image.putalpha(Image.fromarray((o * .92).astype(np.uint8)))
    image.alpha_composite(Image.open(RENDUS / f"{nom}-forme.png").convert("RGBA"))
    return image


def tuile(s, echelle=1.):
    """Blanche en haut, à peine violette en bas, avec une arête qui prend la lumière. echelle : la taille du symbole."""
    y, x = np.abs((np.mgrid[0:N * 4, 0:N * 4] + .5) / (N * 2) - 1)
    masque = Image.fromarray(((x ** 4.6 + y ** 4.6 <= 1) * 255).astype(np.uint8)).resize((N, N), Image.BOX)
    t = np.linspace(0, 1, N)[:, None, None]
    f = Image.fromarray(np.broadcast_to(255 + (np.array([229, 224, 245]) - 255) * t, (N, N, 3)).astype(np.uint8).copy()).convert("RGBA")
    n = round(N * echelle)
    grand = s.resize((n, n), Image.LANCZOS)
    f.alpha_composite(grand.crop(((n - N) // 2,) * 2 + ((n - N) // 2 + N,) * 2))
    bord = np.asarray(masque) / 255.
    dedans = np.asarray(masque.filter(ImageFilter.GaussianBlur(N * .012))) / 255.
    k = np.clip((1 - dedans) * 2 * bord, 0, 1)[..., None] * (.75 * (1 - t) + .42 * t)
    a = np.asarray(f) / 255.
    a[..., :3] = a[..., :3] * (1 - k) + (1 - t + np.array([176, 160, 226]) / 255 * t) * k
    a[..., 3] = bord
    return Image.fromarray((a * 255 + .5).astype(np.uint8))


def main():
    RENDUS.mkdir(exist_ok=True)
    for dessin in (echo, messages, telephone, contacts, pay):
        nom = dessin.__name__
        if not (RENDUS / f"{nom}-ombre.png").exists():
            scene()
            dessin()
            rendre(RENDUS / nom)
        s = symbole(nom)
        entier = tuile(s)
        entier.resize((512, 512), Image.LANCZOS).save(ICI / f"{nom}.png")
        if nom == "pay":
            continue
        # Android : le symbole tient dans la zone sûre (66 des 108 dp) ; le blanc est à part, dans ic_fond.xml.
        calque = Image.new("RGBA", (432, 432))
        calque.alpha_composite(s.resize((290, 290), Image.LANCZOS), (71, 71))
        calque.save(RACINE / f"android/app/src/main/res/drawable-xxxhdpi/ic_{nom}.webp", quality=95, method=6)
        if nom in ("echo", "messages"):
            # Windows montre aussi ces logos en tout petit : le symbole y prend plus de place.
            petit = tuile(s, 1.24)
            tailles = [(petit if t <= 32 else entier).resize((t, t), Image.LANCZOS) for t in (256, 128, 64, 48, 32, 24, 16)]
            tailles[0].save(RACINE / f"pc/winres/{'echo-system' if nom == 'echo' else nom}.ico", append_images=tailles[1:], sizes=[t.size for t in tailles])
        if nom == "messages":
            entier.resize((192, 192), Image.LANCZOS).save(RACINE / "pc/ui/messages.png")


main()
