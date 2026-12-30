"""Pilote l'émulateur : toucher un texte affiché, attendre, capturer."""
import re, subprocess, time
import xml.etree.ElementTree as ET


def adb(*a, **k):
    try:
        return subprocess.run(["adb", *a], check=True, capture_output=True, timeout=120, **k).stdout
    except subprocess.CalledProcessError as e:
        print("adb :", (e.stderr or e.stdout).decode(errors="replace").strip()[:300], flush=True)
        raise


def elements():
    """Tout ce qui est affiché : (texte ou description, x, y, haut, bas)."""
    for _ in range(4):
        adb("shell", "rm -f /sdcard/e.xml; uiautomator dump /sdcard/e.xml >/dev/null 2>&1; true")
        b = subprocess.run(["adb", "exec-out", "cat", "/sdcard/e.xml"], capture_output=True, timeout=120).stdout
        if b.startswith(b"<?xml"):
            break
        time.sleep(1)
    else:
        return []
    l = []
    for n in ET.fromstring(b).iter("node"):
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds")))
        for t in {n.get("text"), n.get("content-desc")} - {"", None}:
            l.append((t, (x1 + x2) // 2, (y1 + y2) // 2, y1, y2))
    return l


def voir(texte, secondes=20):
    """Attend qu'un texte soit à l'écran et renvoie sa place. « texte* » : début de texte."""
    fin = time.time() + secondes
    while True:
        l = elements()
        # l'émulateur, trop lent au démarrage, accuse parfois une autre appli
        fermer = next((e for e in l if e[0] == "Close app"), None)
        if fermer and texte != "Close app":
            print("alerte de l'émulateur :", l[0][0], flush=True)
            adb("shell", "input", "tap", str(fermer[1]), str(fermer[2]))
            time.sleep(1)
            continue
        for e in l:
            if e[0] == texte or texte.endswith("*") and e[0].startswith(texte[:-1]):
                return e
        if time.time() > fin:
            raise SystemExit(f"ÉCHEC : « {texte} » n'est pas à l'écran. Il y a : {[e[0] for e in l]}")
        time.sleep(.5)


def toucher(texte, secondes=20, tenir=False):
    _, x, y, *_ = voir(texte, secondes)
    if tenir:
        adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), "900")
    else:
        adb("shell", "input", "tap", str(x), str(y))
    print("ok : touché", texte, flush=True)


def ecrire(texte):
    adb("shell", "input", "text", texte.replace(" ", "%s"))


def retour():
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(2.5)  # le temps qu'un émulateur lent finisse de fermer : un appui trop tôt se perd


def ouvrir(activite, *extras):
    """Lance une activité (d'Echo-system, ou « appli/.Activite ») et renvoie le temps qu'Android a mis à l'afficher, en ms."""
    s = adb("shell", "am", "start", "-W", "-n", activite if "/" in activite else f"fr.echosystem/.{activite}", *extras).decode()
    t = re.search(r"TotalTime: (\d+)", s)
    return int(t[1]) if t else 0


class Film:
    """Filme l'écran pendant le bloc « with »."""

    def __init__(self, dossier, nom):
        self.f = dossier / f"{nom}.mp4"

    def __enter__(self):
        self.p = subprocess.Popen(["adb", "shell", "screenrecord", "--bit-rate", "12000000", "/sdcard/f.mp4"])
        time.sleep(1.5)

    def __exit__(self, *_):
        time.sleep(1)
        subprocess.run(["adb", "shell", "pkill", "-INT", "screenrecord"])
        self.p.wait(20)
        time.sleep(1)
        adb("pull", "/sdcard/f.mp4", str(self.f))


def fluidite(geste):
    """Le temps que l'appli prend pour préparer chaque image pendant un geste (médiane, 95e centile, pire), en ms."""
    adb("shell", "dumpsys", "gfxinfo", "fr.echosystem", "reset")
    geste()
    time.sleep(.5)
    s = adb("shell", "dumpsys", "gfxinfo", "fr.echosystem", "framestats").decode()
    l = []
    for bloc in s.split("---PROFILEDATA---")[1::2]:
        lignes = bloc.strip().splitlines()
        cols = lignes[0].split(",")
        debut, fin = cols.index("HandleInputStart"), cols.index("SyncQueued")
        for x in lignes[1:]:
            v = x.split(",")
            if v[0] == "0":
                l.append((int(v[fin]) - int(v[debut])) / 1e6)
    l.sort()
    return f"{len(l)} images, médiane {l[len(l) // 2]:.1f}, 95 % {l[int(len(l) * .95)]:.1f}, pire {l[-1]:.1f}" if l else "aucune image"


def capture(dossier, nom):
    time.sleep(1.2)
    (dossier / f"{nom}.png").write_bytes(adb("exec-out", "screencap", "-p"))
    print("capture", nom, flush=True)
