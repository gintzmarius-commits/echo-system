"""La barre de recherche de l'écran d'accueil : la poser, la toucher, la voir descendre au-dessus du clavier, chercher."""
import pathlib, subprocess, sys, time

from PIL import Image

import faux_site
from android import adb, capture, ecrire, elements, ouvrir, retour, toucher, voir

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)
SITE = "http://10.0.2.2:8099"
faux_site.servir()


def ralentir(n):
    adb("shell", "settings", "put", "global", "animator_duration_scale", str(n))
    time.sleep(1)


def rafale(nom, geste, n=20):
    """Une image de l'écran après l'autre pendant un geste. (screenrecord s'arrête quand une fenêtre transparente s'ouvre.)"""
    p = subprocess.Popen(["adb", "shell", f"for i in $(seq 10 {n + 9}); do screencap /data/local/tmp/r$i.raw; done"])
    time.sleep(.3)
    geste()
    p.wait(120)
    vues = []
    for i in range(10, n + 10):
        b = subprocess.run(["adb", "exec-out", "cat", f"/data/local/tmp/r{i}.raw"], capture_output=True).stdout
        l, h = int.from_bytes(b[:4], "little"), int.from_bytes(b[4:8], "little")
        v = Image.frombytes("RGBA", (l, h), b[-l * h * 4:]).convert("RGB").resize((270, 270 * h // l))
        if not vues or v.tobytes() != vues[-1].tobytes():
            vues.append(v)
    f = Image.new("RGB", (270 * 7, vues[0].height * ((len(vues) + 6) // 7)))
    for i, v in enumerate(vues):
        f.paste(v, (270 * (i % 7), v.height * (i // 7)))
    f.save(SORTIE / f"film-{nom}.png")
    print(nom, ":", len(vues), "images", flush=True)


try:
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
    adb("install", sys.argv[1])
    adb("shell", "pm", "grant", "fr.echosystem", "android.permission.POST_NOTIFICATIONS")
    for p in ("mer", "velo", "nuit"):  # de quoi avoir des idées
        adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-n", "fr.echosystem/.NavigateurActivity", "-d", f"{SITE}/{p}")
        time.sleep(9)
    toucher("Menu")
    capture(SORTIE, "1-menu")
    toucher("Mettre la recherche sur l'accueil")
    voir("Barre de recherche*", 60)
    capture(SORTIE, "2-proposee")
    l = elements()
    print([e[0] for e in l])
    b = next(e for e in l if e[0].lower() in ("add to home screen", "add automatically", "add"))
    adb("shell", "input", "tap", str(b[1]), str(b[2]))
    time.sleep(3)
    adb("shell", "input", "keyevent", "HOME")
    time.sleep(3)
    if not any(e[0] == "Chercher sur le web" for e in elements()):  # posée sur une autre page
        adb("shell", "input", "swipe", "900", "1200", "150", "1200", "250")
        time.sleep(2)
    voir("Chercher sur le web")
    capture(SORTIE, "3-accueil")
    # sans le droit de voir le fond d'écran : la barre est claire, et propose de le demander
    toucher("Chercher sur le web")
    voir("Voir ton fond d'écran dans le verre")
    capture(SORTIE, "3b-sans-fond")
    retour()
    for p in ("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"):
        adb("shell", "pm", "grant", "fr.echosystem", f"android.permission.{p}")
    adb("shell", "appops", "set", "--uid", "fr.echosystem", "MANAGE_EXTERNAL_STORAGE", "allow")
    time.sleep(3)
    # la première fois, elle ne sait pas encore où elle est
    toucher("Chercher sur le web")
    time.sleep(3)
    capture(SORTIE, "4-descendue")
    retour()
    time.sleep(3)
    capture(SORTIE, "5-revenue")
    adb("pull", "/sdcard/Android/data/fr.echosystem/files/papier.png", str(SORTIE / "papier.png"))
    x = voir("Chercher sur le web")
    ralentir(10)
    rafale("descend", lambda: adb("shell", "input", "tap", str(x[1]), str(x[2])))
    time.sleep(4)
    rafale("remonte", lambda: adb("shell", "input", "keyevent", "BACK"))
    time.sleep(4)
    ralentir(1)
    rafale("normal", lambda: adb("shell", "input", "tap", str(x[1]), str(x[2])))
    time.sleep(4)
    ecrire("obs")
    time.sleep(3)
    capture(SORTIE, "6-idees")
    voir("Observatoire")
    adb("shell", "input", "text", "erv")
    time.sleep(2)
    toucher("Observatoire")
    voir("Ce soir, Jupiter*", 40)
    capture(SORTIE, "7-ouverte")
    adb("shell", "input", "keyevent", "HOME")
    voir("Chercher sur le web")
    capture(SORTIE, "8-toujours-la")
    print("TOUT EST BON")
finally:
    capture(SORTIE, "fin")
    subprocess.run(f"adb logcat -d -v time | grep -E 'E.AndroidRuntime|Echo |AppWidget|DEBUG' | tail -140 > {SORTIE}/logcat.txt", shell=True)
