"""Ce que coûte Navigateur for Windows : temps de chargement, processeur, mémoire et nombre de programmes."""
import ctypes, json, pathlib, subprocess, sys, time

from PIL import Image, ImageGrab

import faux_site
from pc import api, attendre, dossier

SITE = "http://localhost:8099"
APPLI = pathlib.Path(r"C:\Program Files\Echo-system")


def programmes():
    """navigateur.exe et tout ce qu'il a lancé : (nombre, mémoire en Mo, processeur en s)."""
    l = json.loads(subprocess.run(["powershell", "-NoProfile", "-c", "Get-CimInstance Win32_Process | Select ProcessId,ParentProcessId,Name,PrivatePageCount,KernelModeTime,UserModeTime | ConvertTo-Json -Compress"], capture_output=True, text=True).stdout)
    garde = {p["ProcessId"] for p in l if p["Name"] == "navigateur.exe"}
    while True:
        plus = {p["ProcessId"] for p in l if p["ParentProcessId"] in garde} - garde
        if not plus:
            break
        garde |= plus
    l = [p for p in l if p["ProcessId"] in garde]
    return len(l), sum(p["PrivatePageCount"] for p in l) // 2**20, sum(p["KernelModeTime"] + p["UserModeTime"] for p in l) / 1e7


def ouvrir(i):
    n, t = len(faux_site.Site.mesures), time.time()
    subprocess.Popen([APPLI / "navigateur.exe", f"{SITE}/lourde?{i}"])
    while len(faux_site.Site.mesures) == n and time.time() - t < 60:
        time.sleep(.02)
    fin, ms = faux_site.Site.mesures[-1] if len(faux_site.Site.mesures) > n else (0, 0)
    return round(fin - t, 1), ms


faux_site.servir()
noyau = subprocess.Popen([APPLI / "echo-system.exe", "--noyau"])
attendre("le noyau démarre", lambda: api("etat")["pc"])
time.sleep(5)
for i in range(6):
    c = programmes()[2]
    t = ouvrir(i)
    time.sleep(3)
    print(f"  ouverture {i + 1} : {t[0]} s en tout, {t[1]} ms pour la page, {programmes()[2] - c:.1f} s de processeur", flush=True)
c = programmes()
time.sleep(10)
d = programmes()
print(f"  immobile : {d[2] - c[2]:.1f} s de processeur en 10 s\n  {d[0]} programmes, {d[1]} Mo", flush=True)
time.sleep(90)
print(f"  une minute et demie plus tard : {programmes()[1]} Mo", flush=True)
c = programmes()
time.sleep(10)
print(f"  immobile : {programmes()[2] - c[2]:.1f} s de processeur en 10 s", flush=True)

u = ctypes.windll.user32


def touches(*codes):
    for haut in (0, 2):
        for t in codes[:: -1 if haut else 1]:
            u.keybd_event(ord(t) if isinstance(t, str) else t, 0, haut, 0)
            time.sleep(.01)


def film(nom, *codes):
    """Tout ce que montre l'écran pendant une seconde, image par image."""
    l, debut = [], time.time()
    touches(*codes)
    while time.time() - debut < 1.1:
        l.append((time.time() - debut, ImageGrab.grab()))
    vues = [l[0][1]] + [b for (_, a), (_, b) in zip(l, l[1:]) if a.tobytes() != b.tobytes()]
    print(f"  {nom} : {len(l)} prises, {len(vues)} images différentes", flush=True)
    p = Image.new("RGB", (6 * 330, 5 * 250))
    for i, v in enumerate(vues[:30]):
        v.thumbnail((326, 246))
        p.paste(v, (i % 6 * 330, i // 6 * 250))
    pathlib.Path("captures").mkdir(exist_ok=True)
    p.save(f"captures/film-{nom}.png")


for page in ("mer", "nuit", "velo"):
    subprocess.run([APPLI / "navigateur.exe", f"{SITE}/{page}"], timeout=30)
    time.sleep(3)
film("store", 0x11, "L")
film("ferme-store", 0x1B)
film("onglet", 0x11, 0x10, 0x09)
film("onglet-2", 0x11, 0x09)
film("ferme-onglet", 0x11, "W")
u.PostMessageW(u.FindWindowW(None, "Navigateur for Windows"), 0x10, 0, 0)
time.sleep(5)
print("  rouvert :", ouvrir("encore"), flush=True)
for l in (dossier() / "navigateur.txt").read_text().splitlines():
    print("   ", l, flush=True)
print("TOUT EST BON")
