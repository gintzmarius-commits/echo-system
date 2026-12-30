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


def importance(canal):
    """4 : Android fait surgir sa bulle ; 3 : non."""
    t = adb_encore("shell", "dumpsys", "notification", "--noredact").decode(errors="replace").split("Ranking Config")[1].split("Notification listeners")[0]
    return int(re.search(rf"mId='{canal}'.*?mImportance=(-?\d+)", t)[1])


def importances(paquet):
    """Celle de chaque canal d'une appli."""
    t = adb_encore("shell", "dumpsys", "notification", "--noredact").decode(errors="replace").split("Ranking Config")[1].split("Notification listeners")[0]
    bloc = re.split(r"AppSettings: ", t.split(f"AppSettings: {paquet} ")[1])[0]
    return dict(re.findall(r"NotificationChannel\{mId='(.*?)'.*?mImportance=(-?\d+)", bloc))


def autre(canal, titre, texte, *plus):
    adb("shell", f"am start -n fr.echosystem/.EssaiActivity --es autre '{canal}|{titre}|{texte}' " + " ".join(plus))


goutte = lambda: b"ty=APPLICATION_OVERLAY" in adb_encore("shell", "dumpsys window windows | grep -A4 fr.echosystem")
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
    attendre("une seule par discussion, avec son vrai numéro", lambda: len(nous()) == 1 + (not eux()) and not any("-" in n[1] for n in nous()), 30)
    noms = lambda: {n[1] for n in nous()}
    deja = noms()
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
    else:
        print("boutons introuvables :", [e[0] for e in elements()])
    adb("shell", "cmd", "statusbar", "collapse")
    time.sleep(1)
    adb("shell", "cmd notification post -S messaging --conversation 'Ines RCS' --message 'Ines RCS:Coucou en RCS' essai texte")
    rcs = attendre("un RCS aussi", lambda: noms() - deja)
    attendre("et sa notification d'origine est partie", lambda: not [n for n in eux() if n[0] != GOOGLE])
    adb("shell", "cmd", "statusbar", "expand-notifications")
    time.sleep(3)
    capture(SORTIE, "2-volet")
    for e in elements():
        if e[0] == "Marquer comme lu":
            adb("shell", "input", "tap", str(e[1]), str(e[2]))
            attendre("marqué comme lu, elle s'en va", lambda: not noms() & rcs, 15)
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

    # Toutes les autres applis : leur notification reste, la goutte remplace la bulle d'Android.
    def a_l_accueil():
        adb("shell", "wm", "dismiss-keyguard")
        adb("shell", "input", "keyevent", "HOME")
        time.sleep(2)
        return b"launcher" in adb_encore("shell", "dumpsys activity activities | grep -i resumedactivity")
    attendre("retour à l'écran d'accueil", a_l_accueil)
    autre("colis", "Avant", "Pas encore associé")
    time.sleep(3)
    assert importance("colis") == 4 and not goutte(), "sans l'association, on ne touche à rien"
    adb("shell", "cmd", "companiondevice", "associate", "0", "fr.echosystem", "02:00:00:44:55:66")
    time.sleep(8)  # la bulle d'avant s'en va
    print("canaux de Google Messages, avant :", importances(GOOGLE))
    for faire in ("disallow_listener", "allow_listener"):  # l'appli relit tout après l'accord d'Android, et chaque fois que son écoute démarre
        adb("shell", "cmd", "notification", faire, "fr.echosystem/fr.echosystem.Ecoute")
        time.sleep(2)
    muets = lambda: "4" not in importances(GOOGLE).values()
    try:
        attendre("Google Messages ne fait plus surgir de bulle", muets, 20)
    finally:
        print(importances(GOOGLE))
    adb("emu", "sms", "send", "0639981299", "Un nouveau numero")  # une nouvelle discussion a son propre canal
    attendre("ni pour une nouvelle discussion", lambda: len(nous()) > 1 and muets(), 20)
    time.sleep(9)
    autre("colis", "Colis", "Livré dans la boîte aux lettres")
    attendre("le canal ne fait plus surgir de bulle", lambda: importance("colis") == 3)
    time.sleep(8)
    film = subprocess.Popen(["adb", "shell", "screenrecord", "--bit-rate", "8000000", "--time-limit", "8", "/sdcard/g.mp4"])
    time.sleep(2)
    autre("colis", "Colis au point relais", "Il est arrivé, tu as sept jours pour venir le chercher")
    attendre("la goutte de verre arrive", goutte)
    time.sleep(1.6)
    capture(SORTIE, "5-autre")
    adb("shell", "input", "tap", "500", "220")
    attendre("la toucher ouvre ce que la notification ouvrait", lambda: b"com.android.settings" in adb_encore("shell", "dumpsys activity activities | grep -i resumedactivity"))
    time.sleep(1)
    assert "Colis au point relais" not in adb_encore("shell", "dumpsys", "notification", "--noredact").decode(errors="replace").split("Notification List:")[1].split("\n  \n")[0], "elle devait partir avec l'appui"
    film.wait()
    adb("pull", "/sdcard/g.mp4", str(SORTIE / "autre.mp4"))
    subprocess.run(f"cd {SORTIE} && ffmpeg -loglevel error -i autre.mp4 -vf 'fps=20,scale=270:-1,crop=270:150:0:0,tile=10x8' -frames:v 2 autre-%d.png", shell=True)
    adb("shell", "input", "keyevent", "HOME")
    attendre("elle est remontée", lambda: not goutte())
    adb("shell", "cmd notification post -t 'Mise à jour' majs 'Trois applis sont à jour'")
    attendre("une notification qui sonne sans bulle a aussi sa goutte", goutte)
    attendre("puis elle remonte", lambda: not goutte())

    # Les appels gardent l'écran d'Android.
    autre("appels", "Inès", "Appel entrant", "--ez", "appel", "true")
    time.sleep(3)
    assert importance("appels") == 4 and not goutte(), "un appel ne doit pas être touché"
    time.sleep(6)
    autre("colis", "Le livreur", "Appel entrant", "--ez", "appel", "true")
    attendre("un appel sur un canal baissé se voit quand même", goutte)
    attendre("et son canal est remis", lambda: importance("colis") == 4)

    # Tout remettre.
    autre("banque", "Banque", "Virement reçu")
    attendre("un autre canal est baissé", lambda: importance("banque") == 3)
    time.sleep(8)
    ouvrir("EchoActivity")
    time.sleep(3)
    capture(SORTIE, "6-accueil")
    for _ in range(4):
        if any(e[0] == "Remettre les bulles d'Android" for e in elements()):
            break
        adb("shell", "input", "swipe", "540", "1900", "540", "700", "300")
        time.sleep(1.5)
    toucher("Remettre les bulles d'Android")
    time.sleep(1.5)
    capture(SORTIE, "7-remettre")
    toucher("Remettre")
    attendre("les bulles d'Android sont remises", lambda: importance("banque") == 4)
    time.sleep(1)
    capture(SORTIE, "8-etape")
    print("TOUT EST BON")
finally:
    print(notifs())
    capture(SORTIE, "9-fin")
    (SORTIE / "notifs-android.txt").write_bytes(adb("logcat", "-d", "-s", "Echo:*", "AndroidRuntime:E")[-30000:])
