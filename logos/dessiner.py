"""Dessine les logos de la suite (relief doux, ombres légères) et les exporte pour Android, Windows et l'interface du PC.

    python3 logos/dessiner.py        (demande playwright et pillow)
"""
import io, pathlib, sys
from PIL import Image
from playwright.sync_api import sync_playwright

ICI = pathlib.Path(__file__).parent
RACINE = ICI.parent

# Le relief : volume clair en haut, creux en bas, filet de lumière sur l'arête, ombre portée douce.
# Chaque symbole a deux couches : une de verre derrière, une pleine devant.
FILTRES = """
<filter id="devant" x="-30%" y="-30%" width="160%" height="170%" color-interpolation-filters="sRGB">
  <feFlood flood-color="#fff" result="inv0"/><feComposite in="inv0" in2="SourceAlpha" operator="out" result="inv"/>
  <feOffset in="inv" dy="22"/><feGaussianBlur stdDeviation="16" result="h"/><feComposite in="h" in2="SourceAlpha" operator="in" result="haut"/>
  <feOffset in="inv" dy="-30"/><feGaussianBlur stdDeviation="26" result="b0"/><feFlood flood-color="var(--creux)" flood-opacity=".55"/><feComposite in2="b0" operator="in"/><feComposite in2="SourceAlpha" operator="in" result="bas"/>
  <feOffset in="inv" dy="5"/><feGaussianBlur stdDeviation="2.5" result="a0"/><feComposite in="a0" in2="SourceAlpha" operator="in" result="arete"/>
  <feOffset in="SourceAlpha" dy="26"/><feGaussianBlur stdDeviation="24" result="o1"/><feFlood flood-color="var(--ombre)" flood-opacity=".42"/><feComposite in2="o1" operator="in" result="ombre"/>
  <feOffset in="SourceAlpha" dy="6"/><feGaussianBlur stdDeviation="6" result="o2"/><feFlood flood-color="var(--ombre)" flood-opacity=".28"/><feComposite in2="o2" operator="in" result="contact"/>
  <feMerge><feMergeNode in="ombre"/><feMergeNode in="contact"/><feMergeNode in="SourceGraphic"/><feMergeNode in="bas"/><feMergeNode in="haut"/><feMergeNode in="arete"/></feMerge>
</filter>
<filter id="derriere" x="-30%" y="-30%" width="160%" height="170%" color-interpolation-filters="sRGB">
  <feFlood flood-color="#fff" result="inv0"/><feComposite in="inv0" in2="SourceAlpha" operator="out" result="inv"/>
  <feOffset in="inv" dy="7"/><feGaussianBlur stdDeviation="5" result="a0"/><feComposite in="a0" in2="SourceAlpha" operator="in" result="arete"/>
  <feOffset in="inv" dy="-6"/><feGaussianBlur stdDeviation="9" result="b0"/><feFlood flood-color="#fff" flood-opacity=".5"/><feComposite in2="b0" operator="in"/><feComposite in2="SourceAlpha" operator="in" result="bas"/>
  <feOffset in="SourceAlpha" dy="16"/><feGaussianBlur stdDeviation="16" result="o1"/><feFlood flood-color="var(--ombre)" flood-opacity=".3"/><feComposite in2="o1" operator="in"/><feComposite in2="SourceAlpha" operator="out" result="ombre"/>
  <feComponentTransfer in="SourceGraphic" result="corps"><feFuncA type="linear" slope=".42"/></feComponentTransfer>
  <feMerge><feMergeNode in="ombre"/><feMergeNode in="corps"/><feMergeNode in="bas"/><feMergeNode in="arete"/></feMerge>
</filter>"""

BULLE = "M512 262c-154 0-278 101-278 226 0 72 41 136 105 177-3 39-20 73-45 99-7 8-1 20 10 19 62-5 115-28 157-64 17 2 34 3 51 3 154 0 278-103 278-234S666 262 512 262z"
COMBINE = "M389 268c-17-31-55-43-86-26l-31 17c-41 23-61 71-49 117 57 218 183 344 401 401 46 12 94-8 117-49l17-31c17-31 5-69-26-86l-83-46c-29-16-65-8-84 19l-20 28c-9 13-26 17-40 9-52-30-92-70-122-122-8-14-4-31 9-40l28-20c27-19 35-55 19-84z"

LOGOS = {
    "messages": dict(
        haut="#5cb0ff", bas="#0a5be0", creux="#8fb4e8", ombre="#042a75", plein="#ffffff", pleinbas="#eaf3ff",
        derriere=f'<g transform="translate(118 -92) translate(512 512) scale(-.74 .74) translate(-512 -512)"><path d="{BULLE}" fill="#fff"/></g>',
        devant=f'<g transform="translate(-34 40) translate(512 512) scale(.88) translate(-512 -512)"><path d="{BULLE}" fill="url(#plein)"/></g>'),
    "telephone": dict(
        haut="#5fe08a", bas="#0a9a45", creux="#93d3aa", ombre="#02441d", plein="#ffffff", pleinbas="#eafff1",
        derriere='<g fill="none" stroke="#fff" stroke-width="58" stroke-linecap="round"><path d="M560 372a126 126 0 0 1 92 92"/><path d="M582 246a254 254 0 0 1 196 196"/></g>',
        devant=f'<path d="{COMBINE}" fill="url(#plein)"/>'),
    "contacts": dict(
        haut="#ffc65c", bas="#f0640c", creux="#edb98a", ombre="#7a2c00", plein="#ffffff", pleinbas="#fff4e6",
        derriere='<g transform="translate(136 -26) translate(512 512) scale(.84) translate(-512 -512)" fill="#fff"><circle cx="512" cy="384" r="124"/><path d="M512 548c-138 0-236 78-250 188-4 32 20 58 52 58h396c32 0 56-26 52-58-14-110-112-188-250-188z"/></g>',
        devant='<g transform="translate(-42 22)" fill="url(#plein)"><circle cx="512" cy="372" r="126"/><path d="M512 540c-142 0-244 80-258 194-4 33 20 60 53 60h410c33 0 57-27 53-60-14-114-116-194-258-194z"/></g>'),
    "echo": dict(
        haut="#ffffff", bas="#d3e3f7", creux="#063a94", ombre="#0b3f8f", plein="#58adff", pleinbas="#0a58d8",
        derriere='<g fill="none" stroke="#2f86ee" stroke-width="44"><circle cx="446" cy="574" r="268"/></g>',
        devant='<path d="M556 408c28 22 56 0 70-34a118 118 0 1 1 92 138c-50 0-98 22-106 70a206 206 0 1 1-56-174z" fill="url(#plein)"/>'),
}


def svg(l, fond, forme):
    """fond : dessiner la couleur ; forme : carré arrondi (Windows) ou pleine surface (Android)."""
    f = ""
    if fond:
        f = '<rect width="1024" height="1024" fill="url(#fond)"/><rect width="1024" height="1024" fill="url(#lueur)"/>'
    corps = f'<g filter="url(#derriere)">{l["derriere"]}</g><g filter="url(#devant)">{l["devant"]}</g>'
    if forme:
        c = "M512 0C868 0 1024 156 1024 512S868 1024 512 1024 0 868 0 512 156 0 512 0z"
        f = (f'<clipPath id="c"><path d="{c}"/></clipPath><g clip-path="url(#c)">{f}{corps}'
             f'<path d="{c}" fill="none" stroke="url(#bord)" stroke-width="22"/></g>')
        corps = ""
    return f"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024" style="--creux:{l['creux']};--ombre:{l['ombre']}"><defs>{FILTRES}
<linearGradient id="fond" x2="0" y2="1"><stop stop-color="{l['haut']}"/><stop offset="1" stop-color="{l['bas']}"/></linearGradient>
<radialGradient id="lueur" cx=".3" cy="0" r=".9"><stop stop-color="#fff" stop-opacity=".34"/><stop offset="1" stop-color="#fff" stop-opacity="0"/></radialGradient>
<linearGradient id="bord" x2="0" y2="1"><stop stop-color="#fff" stop-opacity=".75"/><stop offset=".35" stop-color="#fff" stop-opacity="0"/><stop offset=".8" stop-color="{l['ombre']}" stop-opacity="0"/><stop offset="1" stop-color="{l['ombre']}" stop-opacity=".3"/></linearGradient>
<linearGradient id="plein" x2="0" y2="1"><stop stop-color="{l['plein']}"/><stop offset="1" stop-color="{l['pleinbas']}"/></linearGradient></defs>{f}{corps}</svg>"""


def main():
    with sync_playwright() as pw:
        nav = pw.chromium.launch(executable_path=sys.argv[1] if len(sys.argv) > 1 else None)
        page = nav.new_page(viewport={"width": 1024, "height": 1024})

        def image(s):
            page.set_content(f'<body style="margin:0;background:none">{s}')
            return Image.open(io.BytesIO(page.screenshot(omit_background=True))).convert("RGBA")

        res = RACINE / "android/app/src/main/res"
        (res / "drawable-xxxhdpi").mkdir(parents=True, exist_ok=True)
        for nom, l in LOGOS.items():
            entier = image(svg(l, True, True))
            # Android : le symbole tient dans la zone sûre (66 des 108 dp), le fond est un dégradé à part.
            symbole = image(svg(l, False, False)).resize((290, 290), Image.LANCZOS)
            calque = Image.new("RGBA", (432, 432))
            calque.alpha_composite(symbole, (71, 71))
            calque.save(res / f"drawable-xxxhdpi/ic_{nom}.webp", quality=95, method=6)
            (res / f"drawable/ic_{nom}_fond.xml").write_text(
                f'<shape xmlns:android="http://schemas.android.com/apk/res/android">\n    <gradient android:angle="270" android:startColor="{l["haut"]}" android:endColor="{l["bas"]}" />\n</shape>\n')
            if nom in ("echo", "messages"):
                win = "echo-system" if nom == "echo" else nom
                entier.resize((256, 256), Image.LANCZOS).save(RACINE / f"pc/winres/{win}.ico", sizes=[(s, s) for s in (16, 24, 32, 48, 64, 128, 256)])
                entier.resize((192, 192), Image.LANCZOS).save(RACINE / f"pc/ui/{nom}.png", optimize=False)
            entier.resize((512, 512), Image.LANCZOS).save(ICI / f"{nom}.png")
        nav.close()


main()
