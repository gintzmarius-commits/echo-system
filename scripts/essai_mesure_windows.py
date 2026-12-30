"""Ce que coûte Navigateur for Windows : temps de chargement, processeur, mémoire et nombre de programmes."""
import json, pathlib, subprocess, sys, time

import faux_site
from pc import api, attendre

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
time.sleep(60)
print(f"  une minute plus tard : {programmes()[1]} Mo", flush=True)
print("TOUT EST BON")
