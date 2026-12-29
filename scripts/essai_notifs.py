"""Les notifications de messages : celle de Google Messages s'en va, la nôtre la remplace. Sur un émulateur, avec de vrais SMS."""
import pathlib, re, subprocess, sys, time

from android import adb, capture, ecrire, elements, ouvrir, toucher
from pc import attendre

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)
GOOGLE = "com.google.android.apps.messaging"


def notifs():
    """Les notifications en place : (paquet, étiquette, canal)."""
    t = adb_encore("shell", "dumpsys", "notification", "--noredact").decode(errors="replace").split("Notification List:")[1].split("\n  \n")[0]
    return [(m[1], m[2], m[3]) for m in re.finditer(r"NotificationRecord\(\S+ pkg=(\S+) .*?tag=(\S+) .*?Notification\(channel=(\S+)", t)]


def adb_encore(*a):  # l'émulateur se tait parfois un instant
    for _ in range(5):
        try:
            return adb(*a)
        except subprocess.CalledProcessError:
            time.sleep(4)
    return adb(*a)


nous = lambda: [n for n in notifs() if n[0] == "fr.echosystem" and n[1].startswith("fil")]
eux = lambda: [n for n in notifs() if n[0] in (GOOGLE, "com.android.shell") and "group" not in n[1]]
try:
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    adb("install", "-g", sys.argv[1])
    adb("shell", "cmd", "notification", "allow_listener", "fr.echosystem/fr.echosystem.Ecoute")
    adb("shell", "appops", "set", "fr.echosystem", "SYSTEM_ALERT_WINDOW", "deny")
    ouvrir("EchoActivity")
    time.sleep(6)
    adb("shell", "input", "keyevent", "HOME")

    # Sans le droit d'afficher par-dessus, on ne touche pas à celle de Google.
    adb("emu", "sms", "send", "0639981204", "Avant l autorisation")
    attendre("Google Messages prévient", eux)
    time.sleep(5)
    assert eux() and not nous(), notifs()

    adb("shell", "appops", "set", "fr.echosystem", "SYSTEM_ALERT_WINDOW", "allow")
    time.sleep(2)
    film = subprocess.Popen(["adb", "shell", "screenrecord", "--bit-rate", "8000000", "--time-limit", "8", "/sdcard/f.mp4"])
    time.sleep(2)
    adb("emu", "sms", "send", "0639981203", "Coucou en verre")
    time.sleep(2.2)
    capture(SORTIE, "1-goutte")
    attendre("la nôtre est là", nous, 15)
    time.sleep(4)
    assert len(nous()) == 1 + (not eux()) and not any("-" in n[1] for n in nous()), notifs()  # une seule par discussion, avec son vrai numéro
    deja = len(nous())
    attendre("celle de Google est partie", lambda: len(eux()) <= 1, 15)  # il reste celle d'avant l'autorisation
    print(notifs())
    film.wait()
    adb("pull", "/sdcard/f.mp4", str(SORTIE / "goutte.mp4"))
    subprocess.run(f"cd {SORTIE} && ffmpeg -loglevel error -i goutte.mp4 -vf 'fps=20,scale=270:-1,crop=270:150:0:0,tile=10x8' -frames:v 2 film-%d.png", shell=True)
    # Répondre depuis la notification.
    adb("shell", "cmd", "statusbar", "expand-notifications")
    time.sleep(2)
    for e in elements():
        if e[0] == "Expand":
            adb("shell", "input", "tap", str(e[1]), str(e[2]))
            time.sleep(1.5)
            if any(x[0] == "Marquer comme lu" for x in elements()):
                break
    capture(SORTIE, "2-boutons")
    if any(x[0] == "Répondre" for x in elements()):
        toucher("Répondre")
        time.sleep(2)
        ecrire("Bien recu")
        toucher("Send")
        attendre("la réponse part en SMS", lambda: b"Bien recu" in adb("shell", "content query --uri content://sms/sent --projection body"))
        time.sleep(3)  # Android 15 la garde avec la réponse, les autres la laissent partir
        deja = len(nous())
    else:
        print("boutons introuvables :", [e[0] for e in elements()])
    adb("shell", "cmd", "statusbar", "collapse")
    time.sleep(1)
    adb("shell", "cmd notification post -S messaging --conversation 'Ines RCS' --message 'Ines RCS:Coucou en RCS' essai texte")
    attendre("un RCS aussi", lambda: len(nous()) == deja + 1)
    attendre("et sa notification d'origine est partie", lambda: not [n for n in eux() if n[0] != GOOGLE])
    adb("shell", "cmd", "statusbar", "expand-notifications")
    time.sleep(3)
    capture(SORTIE, "2-volet")
    for e in elements():
        if e[0] == "Marquer comme lu":
            adb("shell", "input", "tap", str(e[1]), str(e[2]))
            attendre("marqué comme lu, elle s'en va", lambda: len(nous()) == deja, 15)
            break
    adb("shell", "cmd", "statusbar", "collapse")
    # Lire la discussion la retire aussi.
    ouvrir("MessagesActivity")
    time.sleep(3)
    capture(SORTIE, "3-messages")
    adb("shell", "locksettings", "set-disabled", "false")
    adb("shell", "input", "keyevent", "SLEEP")
    time.sleep(2)
    avant = len(nous())
    adb("emu", "sms", "send", "0639981205", "Ecran verrouille")
    attendre("écran éteint, elle est là aussi", lambda: len(nous()) > avant, 20)
    adb("shell", "input", "keyevent", "WAKEUP")
    time.sleep(2)
    capture(SORTIE, "4-verrouille")
    print("TOUT EST BON")
finally:
    print(notifs())
    capture(SORTIE, "9-fin")
    (SORTIE / "notifs-android.txt").write_bytes(adb("logcat", "-d", "-s", "Echo:*", "AndroidRuntime:E")[-30000:])
