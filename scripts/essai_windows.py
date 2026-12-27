"""Essai de la version installée sur un vrai Windows, avec un faux téléphone."""
import pathlib, subprocess, sys, tempfile, time

from PIL import ImageGrab

from pc import api, attendre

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

pousse = pathlib.Path(tempfile.mkdtemp()) / "pousse"
subprocess.Popen([sys.executable, "scripts/faux_tel.py", api("associer", {})["code"], str(pousse)])
attendre("téléphone relié", lambda: api("etat")["connecte"])
time.sleep(4)
capture("win-2-relie")
pousse.write_text("")
time.sleep(1.5)
capture("win-3-notification")

assert api("ouvrir", {}) is True
time.sleep(10)
capture("win-4-messages")


def fenetres():
    t = subprocess.run(["powershell", "-c", "Get-Process echo-system,messages | Where MainWindowTitle | Select -Expand MainWindowTitle"], capture_output=True, text=True).stdout
    return sorted(t.split("\n"))


avant = fenetres()
assert any("Messages for Windows" in f for f in avant), avant
subprocess.run([APPLI / "messages.exe"], timeout=20)
assert fenetres() == avant, "une deuxième fenêtre s'est ouverte"
print("ok : relancer Messages remet la fenêtre devant")

subprocess.run([APPLI / "desinstaller.exe", "/S", f"_?={APPLI}"], timeout=60)
assert not (APPLI / "echo-system.exe").exists()
print("ok : désinstallation propre")
print("TOUT EST BON")
