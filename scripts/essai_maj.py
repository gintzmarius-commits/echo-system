"""Installe la version publiée, puis la nouvelle par-dessus, comme le fait l'utilisateur. Rien ne doit se perdre ni planter."""
import pathlib, sys, time

from android import adb, capture, ouvrir, retour, toucher, voir

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)
BASE = "/data/data/fr.echosystem/databases"
avant, apres, maps = sys.argv[1:]

adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
adb("shell", "settings", "put", "global", "heads_up_notifications_enabled", "0")  # une notification cacherait la liste
adb("install", "-g", avant)
adb("emu", "sms", "send", "0639981204", "Avant la mise a jour")
adb("root")
adb("wait-for-device")
time.sleep(3)
ouvrir("MessagesActivity")
time.sleep(12)
capture(SORTIE, "1-avant")
adb("shell", "am", "force-stop", "fr.echosystem")
# un message RCS noté par l'ancienne version
adb("shell", "sqlite3", f"{BASE}/notes.db", input=b"insert into notes(cle,app,nom,num,groupe,de,texte,date,moi,lu) values('essai','','Ines RCS','',0,'Ines RCS','Coucou en RCS',strftime('%s','now')*1000,0,0);")
adb("shell", f"chown $(stat -c %U:%G {BASE}) {BASE}/*; restorecon -R {BASE}")

try:
    adb("install", "-r", "-g", apres)
    ouvrir("MessagesActivity")
    voir("Avant la mise a jour", 60)
    capture(SORTIE, "2-messages")
    toucher("Ines RCS")
    voir("Coucou en RCS")
    capture(SORTIE, "3-conversation")
    retour()
    for i, (activite, titre) in enumerate((("TelephoneActivity", "Téléphone"), ("ContactsActivity", "Contacts"), ("EchoActivity", "Echo-system"))):
        ouvrir(activite)
        voir(titre)
        capture(SORTIE, f"{i + 4}-{titre.lower()}")
    # l'appli publiée ne connaît pas les faux services : coupée du réseau, elle ne demande rien aux vrais. On regarde seulement qu'elle s'ouvre.
    adb("shell", "cmd", "connectivity", "airplane-mode", "enable")
    adb("install", "-g", maps)
    ouvrir("fr.echosystem.maps/.MapsActivity")
    voir("Chercher un lieu, une adresse", 40)
    capture(SORTIE, "7-maps")
    print("version :", adb("shell", "dumpsys package fr.echosystem | grep versionName").decode().strip())
    plante = adb("shell", "logcat", "-d", "-b", "crash").decode()
    assert "fr.echosystem" not in plante, plante
    print("TOUT EST BON")
finally:
    capture(SORTIE, "9-fin")
    (SORTIE / "android.txt").write_bytes(adb("logcat", "-d", "-s", "Echo:*", "AndroidRuntime:E", "SQLiteLog:E")[-60000:])
