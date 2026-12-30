"""De fausses photos pour les essais : un ciel, un astre et des collines, jamais deux fois les mêmes."""
import colorsys, math, os, pathlib, random, shutil, subprocess, time

from PIL import Image, ImageDraw, ImageFilter


def photo(n, l=1600, h=1200):
    a = random.Random(n)
    t = a.random()
    c = lambda d, s, v: tuple(int(x * 255) for x in colorsys.hsv_to_rgb((t + d) % 1, s, v))
    haut, bas = c(0, .55 + .3 * a.random(), .45 + .5 * a.random()), c(.09 + .1 * a.random(), .35, 1)
    im = Image.new("RGB", (l // 4, h // 4))
    d = ImageDraw.Draw(im)
    for y in range(h // 4):
        k = min(1, y / (h // 4 * .72))
        d.line([(0, y), (l, y)], tuple(int(p + (q - p) * k) for p, q in zip(haut, bas)))
    x, y, r = a.uniform(.2, .8) * l / 4, a.uniform(.2, .45) * h / 4, a.uniform(.05, .1) * h / 4
    halo = Image.new("L", im.size)
    ImageDraw.Draw(halo).ellipse((x - r * 2, y - r * 2, x + r * 2, y + r * 2), 90)
    im.paste((255, 250, 235), mask=halo.filter(ImageFilter.GaussianBlur(r)))
    d.ellipse((x - r, y - r, x + r, y + r), (255, 252, 240))
    for i in range(4):
        base, amp = h / 4 * (.56 + .12 * i), h / 4 * (.1 - .015 * i)
        f = [(a.uniform(1, 4 + i), a.uniform(0, 6.3), a.uniform(.3, 1)) for _ in range(4)]
        pts = [(px, base - amp * sum(g * math.sin(px / (l / 4) * w * 3 + p) for w, p, g in f) / 2) for px in range(0, l // 4 + 4, 4)]
        d.polygon(pts + [(l // 4, h // 4), (0, h // 4)], c(.02 * i - .05, .5 + .08 * i, .62 - .13 * i))
    return im.resize((l, h), Image.LANCZOS)


def remplir(dossier, n=24, graine=0, depuis=None, pas=9 * 3600):
    """n photos datées, de plus en plus vieilles, et une vidéo si ffmpeg est là."""
    dossier = pathlib.Path(dossier)
    dossier.mkdir(parents=True, exist_ok=True)
    depuis = depuis or time.time() - 1800
    for i in range(n):
        t = depuis - pas * i
        l, h = (1600, 1200) if i % 5 else (1200, 1600)
        f = dossier / time.strftime("IMG_%Y%m%d_%H%M%S.jpg", time.localtime(t))
        im = photo(graine + i, l, h)
        ex = Image.Exif()
        ex.get_ifd(0x8769)[36867] = time.strftime("%Y:%m:%d %H:%M:%S", time.localtime(t))
        im.save(f, quality=86, exif=ex)
        os.utime(f, (t, t))
    f = dossier / "VID_vagues.mp4"
    if not shutil.which("ffmpeg"):
        return
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "gradients=s=960x540:d=6:speed=0.03:c0=0x3b1d8f:c1=0xecb4ff:c2=0x2f7bff:n=3", "-f", "lavfi", "-i", "sine=f=330:d=6", "-pix_fmt", "yuv420p", "-c:v", "libx264", "-c:a", "aac", "-shortest", str(f)])
    if f.exists():
        os.utime(f, (depuis - pas * 2.5, depuis - pas * 2.5))
