"""Navigateur for Windows, installé sur un vrai Windows, avec trois petits sites inventés et un faux téléphone."""
import ctypes, ctypes.wintypes, os, pathlib, shutil, subprocess, sys, time, winreg

from PIL import ImageGrab

import faux_site
from pc import api, attendre, dossier

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)
APPLI = pathlib.Path(r"C:\Program Files\Echo-system")
SITE = "http://localhost:8099"
u = ctypes.windll.user32
CTRL, MAJ, ALT, ENTREE, ECHAP, TAB = 0x11, 0x10, 0x12, 0x0D, 0x1B, 0x09


def capture(nom):
    time.sleep(1.5)
    ImageGrab.grab().save(SORTIE / f"nav-{nom}.png")
    print("capture", nom, flush=True)


def touches(*codes, pause=.8):
    for haut in (0, 2):
        for t in codes[:: -1 if haut else 1]:
            u.keybd_event(ord(t) if isinstance(t, str) else t, 0, haut, 0)
            time.sleep(.03)
    time.sleep(pause)


def ecrire(texte):
    for c in texte:
        for haut in (4, 6):  # le caractère lui-même, quel que soit le clavier
            e = (ctypes.c_ulong * 10)()  # INPUT : 40 octets
            e[0] = 1
            ctypes.c_ushort.from_address(ctypes.addressof(e) + 10).value = ord(c)
            ctypes.c_ulong.from_address(ctypes.addressof(e) + 12).value = haut
            u.SendInput(1, ctypes.byref(e), 40)
        time.sleep(.03)
    time.sleep(.6)


def nav(m, **p):
    r = api("nav/" + m, p)
    assert not isinstance(r, dict) or "erreur" not in r, (m, r)
    return r


session = lambda: [o["titre"] for o in nav("etat")["session"]]
fenetre = lambda: u.FindWindowW(None, "Navigateur for Windows")

faux_site.servir()
noyau = subprocess.Popen([APPLI / "echo-system.exe", "--noyau"])
attendre("le noyau démarre", lambda: api("etat")["pc"])
tel = subprocess.Popen([sys.executable, "-u", "scripts/faux_tel.py", api("associer", {})["code"], "pousse"], stdout=open(SORTIE / "nav-tel.txt", "w"))
attendre("téléphone relié", lambda: api("etat")["connecte"])
try:
    fen = subprocess.Popen([APPLI / "navigateur.exe", SITE + "/mer"], stderr=open(SORTIE / "nav-erreurs.txt", "w"))
    attendre("la page s'ouvre et le noyau la retient", lambda: session() == ["La Criée"], 60)
    assert fenetre()
    capture("1-page")
    # une deuxième fois : dans la même fenêtre
    subprocess.run([APPLI / "navigateur.exe", SITE + "/nuit"], timeout=30)
    attendre("un lien s'ouvre dans la même fenêtre", lambda: session() == ["La Criée", "Observatoire"], 30)
    capture("2-nuit")
    touches(CTRL, "L")
    time.sleep(1)
    ecrire("localhost:8099/v")
    capture("3-palette")
    ecrire("elo")
    touches(ENTREE)
    attendre("aller à une adresse", lambda: session() == ["La Criée", "Pignon"], 30)
    capture("4-velo")
    touches(ALT, 0x25)
    attendre("page précédente", lambda: session() == ["La Criée", "Observatoire"], 30)
    touches(CTRL, "D")
    attendre("favori", lambda: [f["titre"] for f in nav("etat")["favoris"]] == ["Observatoire"])
    assert nav("etat")["favoris"][0].get("icone", "").startswith("data:image/"), nav("etat")["favoris"]
    touches(CTRL, "T")
    time.sleep(1)
    capture("5-nouvel-onglet")
    touches(ECHAP)
    capture("6-accueil")
    touches(CTRL, TAB)
    capture("7-onglet-suivant")
    touches(0x7A)  # F11
    capture("8-plein")
    touches(0x7A)
    # une page de résultats : la barre du site n'y est plus
    with open(r"C:\Windows\System32\drivers\etc\hosts", "a") as h:
        h.write("\n127.0.0.1 www.google.test\n")
    touches(CTRL, "L")
    time.sleep(1)
    ecrire("http://www.google.test:8099/search?q=marees")
    touches(ENTREE)
    attendre("des résultats", lambda: "marees - Recherche" in session(), 30)
    capture("9-resultats")
    touches(ALT, 0x25)
    attendre("retour", lambda: "marees - Recherche" not in session(), 30)
    # une page qui en ouvre une autre : un onglet de plus, à côté
    nav("ouvrir", url=SITE + "/ailleurs")
    attendre("ouverte par le noyau", lambda: "Ailleurs" in session(), 30)
    time.sleep(2)
    r = ctypes.wintypes.RECT()
    u.GetWindowRect(fenetre(), ctypes.byref(r))
    u.SetCursorPos((r.left + r.right) // 2 + 100, (r.top + r.bottom) // 2)
    for e in (2, 4):
        u.mouse_event(e, 0, 0, 0, 0)
        time.sleep(.1)
    attendre("un lien vers une autre fenêtre ouvre un onglet", lambda: session()[-2:] == ["Ailleurs", "Pignon"], 30)
    capture("9b-ailleurs")
    touches(CTRL, "W")
    touches(CTRL, "W")
    attendre("fermés", lambda: session() == ["La Criée", "Observatoire"], 30)
    touches(CTRL, "1")
    # le téléphone et le PC
    nav("envoyer", url=SITE + "/mer", titre="La Criée")
    attendre("la page part sur le téléphone", lambda: "/mer" in (SORTIE / "nav-tel.txt").read_text())
    assert [o["titre"] for o in nav("etat")["lointain"]] == ["Pignon"]
    # fermée puis rouverte : les onglets sont là
    u.PostMessageW(fenetre(), 0x10, 0, 0)
    attendre("la fenêtre se ferme", lambda: not fenetre())
    subprocess.Popen([APPLI / "navigateur.exe"])
    attendre("la fenêtre revient", fenetre)
    time.sleep(6)
    assert session() == ["La Criée", "Observatoire"], session()
    capture("10-retrouve")
    # Windows le propose comme navigateur par défaut
    with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"Software\RegisteredApplications") as k:
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, winreg.QueryValueEx(k, "Echo-navigateur")[0] + r"\URLAssociations") as a:
            assert winreg.QueryValueEx(a, "https")[0] == "EchoNavigateur"
    print("TOUT EST BON")
finally:
    capture("fin")
    print("fenêtre :", fen.poll())
    print(subprocess.run(["powershell", "-c", "Get-WinEvent -FilterHashtable @{LogName='Application'; Level=2} -MaxEvents 4 | Format-List TimeCreated, Message"], capture_output=True, text=True).stdout[:3000])
    for f in ("navigateur.exe", "echo-system.exe"):
        subprocess.run(["taskkill", "/F", "/T", "/IM", f], capture_output=True)
    tel.kill()
    time.sleep(2)
    for f in ("journal.txt", "navigateur.txt"):
        if (dossier() / f).exists():
            shutil.copy(dossier() / f, SORTIE / f"nav-{f}")
    shutil.rmtree(dossier(), ignore_errors=True)
