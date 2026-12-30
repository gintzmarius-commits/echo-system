"""Navigateur for Windows, installé sur un vrai Windows, avec trois petits sites inventés et un faux téléphone."""
import base64, ctypes, ctypes.wintypes, hashlib, http.server, json, os, pathlib, shutil, ssl, subprocess, sys, threading, time, winreg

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


def cliquer(dx=100, dy=0, droit=False):
    """Au milieu de la fenêtre, à peu près."""
    r = ctypes.wintypes.RECT()
    u.GetWindowRect(fenetre(), ctypes.byref(r))
    u.SetCursorPos((r.left + r.right) // 2 + dx, (r.top + r.bottom) // 2 + dy)
    for e in (8, 16) if droit else (2, 4):
        u.mouse_event(e, 0, 0, 0, 0)
        time.sleep(.1)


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
    cliquer()
    attendre("un lien vers une autre fenêtre ouvre un onglet", lambda: session()[-2:] == ["Ailleurs", "Pignon"], 30)
    capture("9b-ailleurs")
    touches(CTRL, "W")
    # le clic droit : notre menu, avec les lignes d'un lien
    cliquer(droit=True)
    capture("clic-droit")
    touches(0x28)
    touches(ENTREE)
    attendre("« Ouvrir dans un nouvel onglet »", lambda: session()[-2:] == ["Ailleurs", "Pignon"], 30)
    cliquer(droit=True)
    time.sleep(1.5)
    touches(ECHAP)
    touches(CTRL, 0x22)  # l'onglet du lien
    touches(CTRL, "W")
    touches(CTRL, "W")
    attendre("fermés", lambda: session() == ["La Criée", "Observatoire"], 30)
    touches(CTRL, "1")
    # chercher dans la page
    touches(CTRL, "F")
    time.sleep(.6)
    ecrire("quai")
    capture("trouver")
    touches(ECHAP)
    # ce que demandent les pages
    nav("ouvrir", url=SITE + "/questions")
    time.sleep(4)
    capture("question-choix")
    touches(ENTREE)
    attendre("oui", lambda: "Bateau pris" in session(), 20)
    time.sleep(1.5)
    ecrire("Lina")
    capture("question-saisie")
    touches(ENTREE)
    attendre("un texte", lambda: "Bonjour Lina" in session(), 20)
    capture("question-droit")
    touches(ENTREE)
    attendre("une autorisation", lambda: "Avis granted" in session(), 20)
    nav("ouvrir", url=SITE + "/prive")
    time.sleep(4)
    ecrire("marin")
    touches(TAB)
    ecrire("bleu")
    capture("question-compte")
    touches(ENTREE)
    attendre("un compte", lambda: "Prive" in session(), 20)
    touches(CTRL, "W")
    touches(CTRL, "W")
    # un certificat que personne ne garantit
    subprocess.run([r"C:\Program Files\Git\usr\bin\openssl.exe", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", "cle.pem", "-out", "cert.pem", "-subj", "/CN=localhost"], check=True, capture_output=True, env={**os.environ, "MSYS_NO_PATHCONV": "1"})
    faux = http.server.ThreadingHTTPServer(("127.0.0.1", 8443), faux_site.Site)
    c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    c.load_cert_chain("cert.pem", "cle.pem")
    faux.socket = c.wrap_socket(faux.socket, server_side=True)
    threading.Thread(target=faux.serve_forever, daemon=True).start()
    nav("ouvrir", url="https://localhost:8443/mer")
    time.sleep(4)
    capture("certificat")
    touches(CTRL, "W")
    # un téléchargement
    ici = pathlib.Path.home() / "Downloads" / "carte.zip"
    ici.unlink(missing_ok=True)
    nav("ouvrir", url=SITE + "/carte.zip")
    time.sleep(1.8)
    capture("telechargement")
    touches(CTRL, "J")
    capture("telechargements")
    u.PostMessageW(fenetre(), 0x10, 0, 0)  # fermer maintenant l'arrêterait : on nous le demande
    capture("fermer-quand-meme")
    touches(ECHAP)
    touches(CTRL, "J")
    attendre("le fichier est là", lambda: ici.exists() and ici.stat().st_size == 8 << 20, 30)
    assert session() == ["La Criée", "Observatoire"], session()
    capture("telecharge")
    touches(ECHAP)
    # une extension, rangée comme si on l'avait ajoutée : elle change le titre des pages
    cle = hashlib.sha512(b"essai").digest() * 4
    ext = dossier() / "extensions" / "".join(chr(97 + x) for b in hashlib.sha256(cle).digest()[:16] for x in (b >> 4, b & 15))
    ext.mkdir(parents=True)
    (ext / "manifest.json").write_text(json.dumps({"manifest_version": 3, "name": "Majuscules", "description": "Met les titres en capitales.", "version": "1.0", "key": base64.b64encode(cle).decode(),
                                                   "content_scripts": [{"matches": ["http://*/*"], "js": ["a.js"]}], "options_page": "o.html"}))
    (ext / "a.js").write_text("document.title = document.title.toUpperCase()")
    (ext / "o.html").write_text("<title>Reglages</title>Les réglages de Majuscules")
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
    assert [t.title() for t in session()] == ["La Criée", "Observatoire"], session()
    capture("10-retrouve")
    touches(0x74)  # F5
    attendre("l'extension est à l'œuvre", lambda: "OBSERVATOIRE" in session(), 30)
    r = ctypes.wintypes.RECT()
    u.GetWindowRect(fenetre(), ctypes.byref(r))
    u.SetCursorPos(r.right - 36, r.top + 60)
    for e in (2, 4):
        u.mouse_event(e, 0, 0, 0, 0)
    capture("menu")
    touches(TAB)  # Extensions
    touches(ENTREE)
    capture("extensions")
    touches(ECHAP)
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
