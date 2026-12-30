"""Essai de la version installée sur un vrai Windows, avec un faux téléphone."""
import ctypes, ctypes.wintypes, os, pathlib, subprocess, sys, tempfile, time, urllib.parse, urllib.request, winreg

from PIL import ImageGrab

from pc import URL, api, attendre, dossier, jeton
from photos import remplir

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)
APPLI = pathlib.Path(r"C:\Program Files\Echo-system")


def capture(nom):
    ImageGrab.grab().save(SORTIE / f"{nom}.png")


regle = subprocess.run('netsh advfirewall firewall show rule name="Echo-system" verbose', capture_output=True, shell=True).stdout
assert b"LocalSubnet" in regle, regle
print("ok : pare-feu ouvert au réseau local seulement")

subprocess.Popen([APPLI / "echo-system.exe"])
attendre("le noyau démarre avec la fenêtre", lambda: api("etat")["pc"])
time.sleep(12)
capture("win-1-qr")

# Le programme du son des appels : posé, lancé avec son identité, et plus rien de son certificat.
attendre("le programme mains libres répond", lambda: api("etat")["mains"]["etat"] == "libre", 40)
certificats = subprocess.run(["powershell", "-c", "Get-ChildItem Cert:\\LocalMachine\\TrustedPeople | Select -Expand Subject"], capture_output=True, text=True).stdout
assert "Echo-system" not in certificats, certificats
print((APPLI / "pose.txt").read_text("utf-8"))
assert api("etat")["radio"] is False  # ce Windows n'a pas de Bluetooth

# Les écouteurs : une vidéo qui démarre dans une autre appli est remarquée.
video = pathlib.Path("android/app/src/essai/assets/vue.mp4").resolve().as_uri()
lecteur = subprocess.Popen(["powershell", "-c", f"""
[void][Windows.Media.Playback.MediaPlayer,Windows.Media.Playback,ContentType=WindowsRuntime]
[void][Windows.Media.Core.MediaSource,Windows.Media.Core,ContentType=WindowsRuntime]
$p = [Windows.Media.Playback.MediaPlayer]::new()
$p.IsLoopingEnabled = $true
$p.Source = [Windows.Media.Core.MediaSource]::CreateFromUri('{video}')
$p.Play()
Start-Sleep 90"""])
attendre("la lecture d'une autre appli est remarquée", lambda: "une lecture démarre sur le PC" in (dossier() / "journal.txt").read_text("utf-8", "replace"), 40)
lecteur.kill()

pousse = pathlib.Path(tempfile.mkdtemp()) / "pousse"
os.environ["ECHO_TEL"] = str(TEL := pathlib.Path(tempfile.mkdtemp()).resolve())  # ce que le faux téléphone a en mémoire
for d in "DCIM Pictures Download Documents Music".split():
    (TEL / d).mkdir()
remplir(TEL / "DCIM" / "Camera", 14)
(TEL / "Download" / "Liste de courses.txt").write_text("Pain, lait, oranges.")
subprocess.Popen([sys.executable, "scripts/faux_tel.py", api("associer", {})["code"], str(pousse)])
attendre("téléphone relié", lambda: api("etat")["connecte"])
time.sleep(4)
capture("win-2-relie")


def touches(*codes):
    for haut in (0, 2):
        for t in codes[:: -1 if haut else 1]:
            ctypes.windll.user32.keybd_event(t, 0, haut, 0)
    time.sleep(2)


goutte = lambda: ctypes.windll.user32.FindWindowW("EchoGoutte", None)

# Le Windows d'essai démarre en « Ne pas déranger » : pas de goutte, la notification va dans le centre de Windows.
pousse.write_text("")
time.sleep(3)
print("en « Ne pas déranger » :", "une goutte" if goutte() else "pas de goutte")
# Win+N met le curseur sur la cloche, Espace la réactive.
for essai in range(3):  # la première frappe se perd parfois
    touches(0x5B, 0x4E)
    capture("win-3-centre")
    touches(0x20)
    touches(0x1B)
    pousse.write_text("")
    fin = time.time() + 12
    while time.time() < fin and not (la := goutte()):
        time.sleep(.3)
    if la:
        break
attendre("la goutte de verre arrive", goutte)  # les captures d'écran ne la voient pas : goutte_windows_test.go la photographie
attendre("elle repart d'elle-même", lambda: not goutte())

# Un appel : elle reste tant que le téléphone sonne.
pousse.write_text("appel")
attendre("la goutte de l'appel arrive", goutte)
time.sleep(9)
assert goutte(), "la goutte est partie alors que le téléphone sonne encore"
api("tel/raccrocher", {})
attendre("elle repart quand il s'arrête", lambda: not goutte())

# Toutes les notifications : celles des autres applis passent aussi en goutte de verre.
APPLI_TOAST = r"{1AC14E77-02E7-4E5D-B744-2EB1AE5198B7}\WindowsPowerShell\v1.0\powershell.exe"


def toast(titre):
    subprocess.run(["powershell", "-NoProfile", "-c", f"""
[void][Windows.UI.Notifications.ToastNotificationManager,Windows.UI.Notifications,ContentType=WindowsRuntime]
[void][Windows.Data.Xml.Dom.XmlDocument,Windows.Data.Xml.Dom,ContentType=WindowsRuntime]
$x = [Windows.Data.Xml.Dom.XmlDocument]::new()
$x.LoadXml('<toast><visual><binding template="ToastGeneric"><text>{titre}</text><text>Le texte de {titre}</text></binding></visual></toast>')
[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('{APPLI_TOAST}').Show([Windows.UI.Notifications.ToastNotification]::new($x))"""], check=True)


def reglage(chemin, valeur, mettre=None):
    """Lit un réglage de Windows, ou le change."""
    with winreg.CreateKey(winreg.HKEY_CURRENT_USER, chemin) as k:
        if mettre is not None:
            winreg.SetValueEx(k, valeur, 0, winreg.REG_SZ, mettre)
        try:
            return winreg.QueryValueEx(k, valeur)[0]
        except OSError:
            return None


banniere = lambda: reglage(r"Software\Microsoft\Windows\CurrentVersion\Notifications\Settings" + "\\" + APPLI_TOAST, "ShowBanner")
CONSENTEMENT = r"Software\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\userNotificationListener"
attendre("le programme sait si les notifications se lisent", lambda: api("etat")["verre"] == "non", 40)
if reglage(CONSENTEMENT, "Value") == "Deny":  # ce Windows d'essai refuse d'origine : c'est à l'utilisateur d'accepter
    api("notifs", True)
    attendre("sans accord, on le demande et on ne touche à rien", lambda: api("etat")["verre"] == "accord")
    time.sleep(6)
    capture("win-8-accord")
    subprocess.run(["taskkill", "/F", "/IM", "SystemSettings.exe"], capture_output=True)
    toast("Refus")
    time.sleep(8)
    assert banniere() is None, banniere()
    for cle in (CONSENTEMENT, CONSENTEMENT + r"\NonPackaged"):
        reglage(cle, "Value", "Allow")
    for p in subprocess.run(["powershell", "-c", "Get-AppxPackage EchoSystem.MainsLibres | Select -Expand PackageFamilyName"], capture_output=True, text=True).stdout.split():
        reglage(CONSENTEMENT + "\\" + p, "Value", "Allow")
else:
    api("notifs", True)
attendre("les notifications passent en verre", lambda: api("etat")["verre"] == "oui")
time.sleep(4)
toast("La première")  # si Windows la montre encore, la suivante est pour nous
attendre("sa bannière est coupée", lambda: banniere() == 0)
attendre("rien à l'écran", lambda: not goutte())
time.sleep(8)
toast("Une autre appli")
attendre("sa goutte de verre arrive", goutte)
time.sleep(1.5)
capture("win-9-verre")  # la goutte ne se laisse pas photographier : ici, on vérifie que Windows n'a rien montré
r = ctypes.wintypes.RECT()
ctypes.windll.user32.GetWindowRect(goutte(), ctypes.byref(r))
avant = subprocess.run(["tasklist"], capture_output=True).stdout.count(b"powershell.exe")
ctypes.windll.user32.SetCursorPos((r.left + r.right) // 2 + 40, r.bottom - 60)
time.sleep(.3)
for e in (2, 4):
    ctypes.windll.user32.mouse_event(e, 0, 0, 0, 0)
    time.sleep(.1)
attendre("un clic ouvre l'appli", lambda: subprocess.run(["tasklist"], capture_output=True).stdout.count(b"powershell.exe") > avant, 30)
capture("win-10-ouverte")
api("notifs", False)
attendre("la bannière de Windows est remise", lambda: banniere() is None)
api("notifs", True)
attendre("puis coupée de nouveau", lambda: banniere() == 0)

# Un essai ne demande rien au vrai serveur de cartes : la fenêtre s'ouvre, sa carte reste vide. Le reste d'Echo-maps est essayé avec faux_carte.py.
with open(r"C:\Windows\System32\drivers\etc\hosts", "a") as h:
    h.write("\n127.0.0.1 tiles.versatiles.org\n")
# Go suit les types de fichiers déclarés dans Windows : une fenêtre dont un module part comme du texte reste vide.
for m in ("messages.js", "outils.js"):
    t = urllib.request.urlopen(urllib.request.Request(f"{URL}/{m}", headers={"Cookie": "echo=" + jeton()})).headers["Content-Type"]
    assert "javascript" in t, (m, t)
for i, app in enumerate(("messages", "contacts", "telephone", "maps")):
    assert api("ouvrir", {"app": app}) is True
    time.sleep(10)
    capture(f"win-{4 + i if i < 3 else 11}-{app}")


# Fichiers et Galerie : les vrais dossiers de Windows d'un côté, ceux du faux téléphone de l'autre.
def gere(ou, m, **p):
    r = api(f"fichiers/{ou}/{m}", p)
    assert not isinstance(r, dict) or "erreur" not in r, (m, r)
    return r


ici = {l["genre"]: pathlib.Path(l["chemin"]) for l in gere("pc", "racines")["lieux"]}
print(ici)
remplir(ici["images"] / "Été 2026", 9, 500, pas=40 * 3600)
(ici["telechargements"] / "Notes de cours.txt").write_text("La mer, les canaux et le port de Sète.", "utf-8")
d = pathlib.Path(gere("pc", "creer", dossier=str(ici["telechargements"]), nom="Lycée")["chemin"])
a = api("transferer", {"de": "tel", "vers": "pc", "chemins": [str(TEL / "DCIM" / "Camera")], "dossier": str(d)})
assert a["n"] == len(list((d / "Camera").iterdir())) == 14 and not a.get("erreur"), a
api("transferer", {"de": "pc", "vers": "tel", "chemins": [str(ici["telechargements"] / "Notes de cours.txt")]})
assert (TEL / "Download" / "Notes de cours.txt").exists()
v = urllib.request.urlopen(urllib.request.Request(f"{URL}/api/vignette/pc?cote=256&chemin=" + urllib.parse.quote(str(next((d / "Camera").glob("*.jpg")))), headers={"Cookie": "echo=" + jeton()})).read()
assert v[:2] == b"\xff\xd8" and len(v) > 2000
for i, app in enumerate(("fichiers", "galerie")):
    assert api("ouvrir", {"app": app}) is True
    time.sleep(10)
    capture(f"win-{12 + i}-{app}")
gere("pc", "supprimer", chemins=[str(d)])
assert not d.exists()
corbeille = subprocess.run(["powershell", "-c", "(New-Object -ComObject Shell.Application).NameSpace(10).Items() | Select -Expand Name"], capture_output=True).stdout
assert b"Lyc" in corbeille, corbeille
print("ok : fichiers des deux côtés, vignettes et corbeille")

api("bluetooth", {})
time.sleep(8)
capture("win-7-bluetooth")
print("réglages Bluetooth :", b"SystemSettings" in subprocess.run(["tasklist"], capture_output=True).stdout)
subprocess.run(["taskkill", "/F", "/IM", "SystemSettings.exe"], capture_output=True)


def fenetres():
    t = subprocess.run(["powershell", "-c", "Get-Process echo-system,messages,contacts,telephone,fichiers,galerie,echo-maps | Where MainWindowTitle | Select -Expand MainWindowTitle"], capture_output=True, text=True).stdout
    return sorted(t.split("\n"))


avant = fenetres()
assert all(any(t in f for f in avant) for t in ("Messages for Windows", "Contacts for Windows", "Téléphone for Windows", "Fichiers for Windows", "Galerie for Windows", "Echo-maps")), avant
subprocess.run([APPLI / "messages.exe"], timeout=20)
assert fenetres() == avant, "une deuxième fenêtre s'est ouverte"
print("ok : relancer Messages remet la fenêtre devant")

# Si Windows refuse le paquet, on le dit, et le programme nu s'occupe quand même des écouteurs.
subprocess.run(["powershell", "-c", "Get-AppxPackage EchoSystem.MainsLibres | Remove-AppxPackage"])
attendre("sans son paquet, la raison s'affiche", lambda: api("etat")["mains"]["etat"].startswith("non installé"), 60)
attendre("et les écouteurs marchent encore", lambda: b"echo-mains-libres" in subprocess.run(["tasklist"], capture_output=True).stdout)

subprocess.run(f'"{APPLI}\\desinstaller.exe" /S _?={APPLI}', timeout=60)  # _? sans guillemets, exigé par NSIS
assert not (APPLI / "echo-system.exe").exists()
assert banniere() is None, "la désinstallation doit rendre les bannières de Windows"
assert not subprocess.run(["powershell", "-c", "Get-AppxPackage EchoSystem.MainsLibres"], capture_output=True, text=True).stdout.strip()
MAPS = pathlib.Path(r"C:\Program Files\Echo-maps")
assert (MAPS / "echo-maps.exe").exists(), "Echo-maps est une appli à part : elle reste"
subprocess.run(f'"{MAPS}\\desinstaller.exe" /S _?={MAPS}', timeout=60)
assert not (MAPS / "echo-maps.exe").exists()
print("ok : désinstallation propre")
print("TOUT EST BON")
