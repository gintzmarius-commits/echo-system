"""Ce que coûte Navigateur, comparé à la même page toute seule : temps de chargement, processeur, mémoire."""
import pathlib, re, subprocess, sys, time

import faux_site
from android import adb, fluidite

SITE = "http://10.0.2.2:8099"
faux_site.servir()
pathlib.Path("captures").mkdir(exist_ok=True)


def emulateur():
    """Le temps de processeur pris par le téléphone simulé, dessin compris, en secondes."""
    for p in pathlib.Path("/proc").glob("[0-9]*"):
        try:
            if "qemu-system" in (p / "cmdline").read_text():
                f = (p / "stat").read_text().rsplit(")", 1)[1].split()
                return (int(f[11]) + int(f[12])) / 100
        except OSError:
            pass
    return 0


def ouvrir(activite, page):
    n = len(faux_site.Site.mesures)
    t = time.time()
    adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-n", f"fr.echosystem/.{activite}", "-d", SITE + page)
    while len(faux_site.Site.mesures) == n and time.time() - t < 90:
        time.sleep(.05)
    fin, ms = faux_site.Site.mesures[-1] if len(faux_site.Site.mesures) > n else (0, 0)
    return round(fin - t, 1), ms


def pendant(s, f=None):
    a = emulateur()
    f() if f else time.sleep(s)
    return round(emulateur() - a, 1)


def memoire():
    s = adb("shell", "dumpsys", "meminfo", "-s", "fr.echosystem").decode()
    l = [int(x) // 1024 for x in re.findall(r"TOTAL PSS:\s+(\d+)", s)]
    r = subprocess.run("adb shell 'ps -A -o PID,NAME | grep -i sandboxed'", shell=True, capture_output=True, text=True).stdout.split()
    for pid in r[::2]:
        l += [int(x) // 1024 for x in re.findall(r"TOTAL PSS:\s+(\d+)", adb("shell", "dumpsys", "meminfo", "-s", pid).decode())]
    return l


def glisser():
    for _ in range(6):
        adb("shell", "input", "swipe", "540", "1700", "540", "700", "250")
        time.sleep(.6)


adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
adb("install", sys.argv[1])
adb("shell", "pm", "grant", "fr.echosystem", "android.permission.POST_NOTIFICATIONS")
time.sleep(20)
print("repos du téléphone :", pendant(10), "s de processeur en 10 s", flush=True)
for a in sys.argv[3].split(",") if len(sys.argv) > 3 else ("ToileNue", "NavigateurActivity"):
    adb("shell", "am", "force-stop", "fr.echosystem")
    time.sleep(3)
    print(f"\n{a}", flush=True)
    for i in range(4):
        c = emulateur()
        t = ouvrir(a, f"/lourde?{a}{i}")
        print(f"  ouverture {i + 1} : {t[0]} s en tout, {t[1]} ms pour la page, {emulateur() - c:.1f} s de processeur", flush=True)
        time.sleep(4)
    print("  immobile :", pendant(10), "s de processeur en 10 s", flush=True)
    print("  défilement :", fluidite(glisser), flush=True)
    print("  défilement :", pendant(0, glisser), "s de processeur", flush=True)
    print("  mémoire :", memoire(), "Mo", flush=True)
    (pathlib.Path("captures") / f"mesure-{a}.png").write_bytes(adb("exec-out", "screencap", "-p"))
print("TOUT EST BON")
