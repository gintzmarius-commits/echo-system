"""Essai de la version installée sur un vrai Windows, avec un faux téléphone."""
import ctypes, pathlib, subprocess, sys, tempfile, time

from PIL import ImageGrab

from pc import api, attendre, dossier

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

for i, app in enumerate(("messages", "contacts", "telephone")):
    assert api("ouvrir", {"app": app}) is True
    time.sleep(10)
    capture(f"win-{4 + i}-{app}")


api("bluetooth", {})
time.sleep(8)
capture("win-7-bluetooth")
print("réglages Bluetooth :", b"SystemSettings" in subprocess.run(["tasklist"], capture_output=True).stdout)
subprocess.run(["taskkill", "/F", "/IM", "SystemSettings.exe"], capture_output=True)


def fenetres():
    t = subprocess.run(["powershell", "-c", "Get-Process echo-system,messages,contacts,telephone | Where MainWindowTitle | Select -Expand MainWindowTitle"], capture_output=True, text=True).stdout
    return sorted(t.split("\n"))


avant = fenetres()
assert all(any(t in f for f in avant) for t in ("Messages for Windows", "Contacts for Windows", "Téléphone for Windows")), avant
subprocess.run([APPLI / "messages.exe"], timeout=20)
assert fenetres() == avant, "une deuxième fenêtre s'est ouverte"
print("ok : relancer Messages remet la fenêtre devant")

# Si Windows refuse le paquet, on le dit, et le programme nu s'occupe quand même des écouteurs.
subprocess.run(["powershell", "-c", "Get-AppxPackage EchoSystem.MainsLibres | Remove-AppxPackage"])
attendre("sans son paquet, la raison s'affiche", lambda: api("etat")["mains"]["etat"].startswith("non installé"), 60)
attendre("et les écouteurs marchent encore", lambda: b"echo-mains-libres" in subprocess.run(["tasklist"], capture_output=True).stdout)

subprocess.run(f'"{APPLI}\\desinstaller.exe" /S _?={APPLI}', timeout=60)  # _? sans guillemets, exigé par NSIS
assert not (APPLI / "echo-system.exe").exists()
assert not subprocess.run(["powershell", "-c", "Get-AppxPackage EchoSystem.MainsLibres"], capture_output=True, text=True).stdout.strip()
print("ok : désinstallation propre")
print("TOUT EST BON")
