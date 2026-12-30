"""Echo-maps sur un émulateur : la recherche, la fiche d'un lieu, l'itinéraire et le guidage, avec les faux services de faux_carte.py. Puis ce que le PC lui demande."""
import os, pathlib, subprocess, sys, time

from android import adb, capture, ecrire, elements, ouvrir, toucher, voir
from faux_carte import ROUTE
from pc import api, attendre

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)


def aller(lon, lat, secondes=2.5):
    adb("emu", "geo", "fix", str(lon), str(lat))
    time.sleep(secondes)


def journal():
    return adb("logcat", "-d", "-s", "Echo:*").decode(errors="replace")


def filmer(nom, geste, planche="6x6", ips=8):
    film = subprocess.Popen(["adb", "shell", "screenrecord", "--bit-rate", "12000000", "--time-limit", "6", "/sdcard/f.mp4"])
    time.sleep(1.2)
    geste()
    film.wait()
    adb("pull", "/sdcard/f.mp4", str(SORTIE / f"{nom}.mp4"))
    subprocess.run(f"cd {SORTIE} && ffmpeg -loglevel error -y -i {nom}.mp4 -vf 'fps={ips},scale=270:-1,tile={planche}' -frames:v 1 {nom}.png", shell=True)


services = subprocess.Popen([sys.executable, "scripts/faux_carte.py", "47820"])
noyau = subprocess.Popen([os.path.abspath("pc/echo-system"), "--noyau"], env=dict(os.environ, ECHO_BT="0.0.0.0:47810"))
try:
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    adb("install", "-g", sys.argv[1])
    adb("shell", "cmd", "location", "set-location-enabled", "true")
    ouvrir("EssaiActivity", "--es", "carte", "http://10.0.2.2:47820")
    aller(13.3779, 52.5163)

    # Une autre appli montre un point.
    for _ in range(3):  # le réseau de l'émulateur n'est parfois pas prêt à la première demande
        print("ouverture :", ouvrir("MapsActivity", "-a", "android.intent.action.VIEW", "-d", "geo:52.51705,13.3869"), "ms")
        time.sleep(12)
        if any(e[0] == "Café Einstein" for e in elements()):
            break
    voir("Café Einstein")
    voir("Itinéraire")
    time.sleep(9)  # l'émulateur dessine la carte lentement
    capture(SORTIE, "1-lieu")
    l = [e[0] for e in elements()]
    assert "lun. à ven. 08:00 à 22:00\nsam., dim. 10:00 à 22:00" in l and "einstein-udl.com" in l, l
    print("ok : horaires et site")

    # Chercher.
    toucher("Effacer")
    time.sleep(1.5)
    ecrire("fernseh")
    voir("Fernsehturm")
    time.sleep(1)
    capture(SORTIE, "2-recherche")
    toucher("Fernsehturm")
    voir("Partager ce lieu")
    time.sleep(8)
    capture(SORTIE, "3-fiche")

    # Y aller.
    toucher("Itinéraire")
    voir("Démarrer", 30)
    time.sleep(2)
    capture(SORTIE, "4-itineraire")
    toucher("À pied")
    time.sleep(1.5)
    voir("Démarrer")
    capture(SORTIE, "5-a-pied")
    toucher("En voiture")
    time.sleep(1.5)
    toucher("Démarrer")
    time.sleep(4)
    capture(SORTIE, "6-depart")
    # on roule d'un point à l'autre du trajet, en s'arrêtant tous les cent mètres
    for (a, b), n in zip(zip(ROUTE[:6], ROUTE[1:6]), (2, 5, 5, 4, 4)):
        for i in range(1, n + 1):
            aller(a[0] + (b[0] - a[0]) * i / n, a[1] + (b[1] - a[1]) * i / n, 1.6)
    capture(SORTIE, "7-en-route")
    j = journal()
    assert "voix : Conduisez vers l'est sur Unter den Linden." in j and "ontinuez sur Karl-Liebknecht-Straße." in j, j[-3000:]  # l'émulateur saute parfois une position
    print("ok : la voix annonce les manœuvres")
    # se tromper de rue
    for i in range(1, 6):
        aller(ROUTE[5][0] + .0002 * i, ROUTE[5][1] + .0009 * i / 2, 1.6)
    attendre("un nouveau chemin quand on se trompe", lambda: "voix : Nouvel itinéraire." in journal(), 20)
    capture(SORTIE, "8-nouveau-chemin")
    aller(13.40945, 52.52082, 5)
    voir("Terminer", 40)
    capture(SORTIE, "9-arrive")
    toucher("Terminer")
    time.sleep(2)

    # Autour de soi, et la carte de nuit.
    for _ in range(5):
        y = str(voir("Essence")[2])
        adb("shell", "input", "swipe", "900", y, "200", y, "400")
        time.sleep(1.5)
        if any(e[0] == "Pharmacies" for e in elements()):
            break
    toucher("Pharmacies")
    voir("Pharmacie Dorotheen")
    time.sleep(2)
    capture(SORTIE, "10-pharmacies")
    adb("shell", "cmd", "uimode", "night", "yes")
    time.sleep(6)
    capture(SORTIE, "11-nuit")
    toucher("Retour")
    time.sleep(1.5)
    toucher("Ma position")
    time.sleep(3)
    capture(SORTIE, "12-ma-position")
    filmer("13-glisser", lambda: [adb("shell", "input", "swipe", "540", "1500", "540", "500", "900"), time.sleep(.6), adb("shell", "input", "swipe", "200", "1200", "900", "1200", "700")])
    adb("shell", "cmd", "uimode", "night", "no")

    # Le PC : où est le téléphone, et un lieu à lui envoyer.
    attendre("le noyau répond", lambda: api("etat")["pc"])
    ouvrir("EssaiActivity", "--es", "code", api("associer", {})["code"], "--es", "bt", "10.0.2.2:47810")
    attendre("téléphone relié", lambda: api("etat")["connecte"])
    p = attendre("le PC sait où est le téléphone", lambda: (lambda r: "lon" in r and r)(api("tel/position", {})))
    assert abs(p["lon"] - 13.40945) < .002 and abs(p["lat"] - 52.52082) < .002, p
    ouvrir("MapsActivity")
    time.sleep(4)
    adb("shell", "input", "keyevent", "HOME")
    time.sleep(25)  # la position d'avant ne compte plus
    # Android la refuserait à une appli en arrière-plan. Ses capteurs immobiles, l'émulateur redonne l'ancienne : l'endroit ne prouve rien.
    attendre("même quand Echo-maps n'est plus à l'écran", lambda: "lon" in api("tel/position", {}), 40)
    assert api("tel/carte", {"nom": "Staatsoper", "lon": 13.3947, "lat": 52.51672, "adresse": "Unter den Linden 7"}) is True
    time.sleep(2.4)
    capture(SORTIE, "14-goutte")
    adb("shell", "input", "tap", "540", "190")
    voir("Staatsoper", 30)
    voir("Itinéraire")
    time.sleep(2)
    capture(SORTIE, "15-envoye")
    print("TOUT EST BON")
finally:
    capture(SORTIE, "99-fin")
    (SORTIE / "maps-android.txt").write_bytes(adb("logcat", "-d", "-s", "Echo:*", "AndroidRuntime:E", "Mbgl:*", "MapLibre:*", "Mbgl-HttpRequest:*", "libc:F", "DEBUG:*")[-40000:])
    services.kill()
    noyau.kill()
