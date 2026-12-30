"""La barre de recherche de l'écran d'accueil : la poser, la toucher, la voir descendre au-dessus du clavier, chercher."""
import pathlib, subprocess, sys, time

import faux_site
from android import Film, adb, capture, ecrire, elements, ouvrir, retour, toucher, voir

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)
SITE = "http://10.0.2.2:8099"
faux_site.servir()


def ralentir(n):
    adb("shell", "settings", "put", "global", "animator_duration_scale", str(n))
    time.sleep(1)


try:
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
    adb("install", sys.argv[1])
    adb("shell", "pm", "grant", "fr.echosystem", "android.permission.POST_NOTIFICATIONS")
    adb("shell", "appops", "set", "--uid", "fr.echosystem", "MANAGE_EXTERNAL_STORAGE", "allow")
    for p in ("mer", "velo", "nuit"):  # de quoi avoir des idées
        adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-n", "fr.echosystem/.NavigateurActivity", "-d", f"{SITE}/{p}")
        time.sleep(9)
    toucher("Menu")
    capture(SORTIE, "1-menu")
    toucher("Mettre la recherche sur l'accueil")
    time.sleep(4)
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
    # la première fois, elle ne sait pas encore où elle est
    toucher("Chercher sur le web")
    time.sleep(3)
    capture(SORTIE, "4-descendue")
    retour()
    time.sleep(3)
    capture(SORTIE, "5-revenue")
    x = voir("Chercher sur le web")
    ralentir(10)
    with Film(SORTIE, "descend"):
        adb("shell", "input", "tap", str(x[1]), str(x[2]))
        time.sleep(14)
    with Film(SORTIE, "remonte"):
        adb("shell", "input", "keyevent", "BACK")
        time.sleep(14)
    ralentir(1)
    with Film(SORTIE, "normal"):
        adb("shell", "input", "tap", str(x[1]), str(x[2]))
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
    for n in ("descend", "remonte", "normal"):
        subprocess.run(f"cd {SORTIE} && ffmpeg -loglevel error -i {n}.mp4 -vf 'fps=30,mpdecimate=hi=1500:lo=600:frac=.02,scale=216:-1,tile=9x4' -fps_mode vfr -frames:v 1 film-{n}.png", shell=True)
    subprocess.run(f"adb logcat -d -v time | grep -E 'E.AndroidRuntime|Echo |AppWidget|DEBUG' | tail -140 > {SORTIE}/logcat.txt", shell=True)
