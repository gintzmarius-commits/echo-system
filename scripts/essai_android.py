"""Essai complet : un vrai Android (émulateur) relié au noyau du PC."""
import os, pathlib, subprocess, sys, time

from playwright.sync_api import sync_playwright

from pc import URL, api, attendre, jeton

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)


def adb(*a, **k):
    return subprocess.run(["adb", *a], check=True, capture_output=True, **k).stdout


def capture(nom):
    (SORTIE / f"{nom}.png").write_bytes(adb("exec-out", "screencap", "-p"))


def fil(texte):
    return next((f for f in api("tel/fils", {}) if f["extrait"] == texte), None)


def messages(f):
    return api("tel/messages", {"fil": f["id"], "avant": 0})["liste"]


noyau = subprocess.Popen([os.path.abspath("pc/echo-system"), "--noyau"])
try:
    attendre("le noyau répond", lambda: api("etat")["pc"])
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")  # l'émulateur est lent, ses alertes cachent l'écran
    adb("install", "-g", sys.argv[1])
    adb("shell", "am", "start", "-n", "fr.echosystem/.EchoActivity")
    time.sleep(20)
    capture("1-echo-android")
    adb("shell", "cmd", "notification", "allow_listener", "fr.echosystem/fr.echosystem.Ecoute")
    adb("emu", "sms", "send", "0639981204", "Avant la liaison")
    time.sleep(3)

    code = api("associer", {})["code"]
    adb("shell", "am", "start", "-n", "fr.echosystem/.EssaiActivity", "--es", "code", code)
    attendre("téléphone relié", lambda: api("etat")["connecte"])
    f = attendre("un SMS d'avant la liaison est là", lambda: fil("Avant la liaison"))
    assert f["nums"][0].endswith("639981204"), f  # l'émulateur, américain, écrit +1…

    adb("emu", "sms", "send", "0639981204", "On y va demain ?")
    attendre("un SMS reçu arrive sur le PC", lambda: fil("On y va demain ?"))

    print("envoi :", api("tel/envoyer", {"a": "0639981204", "texte": "Oui, 14 h !", "fil": f["id"]}))
    attendre("le SMS envoyé du PC est dans le téléphone",
             lambda: any(m["texte"] == "Oui, 14 h !" and m["sens"] == "envoye" for m in messages(f)))

    # Un RCS n'existe que dans sa notification. Le shell en publie une du même genre.
    adb("shell", "cmd notification post -S messaging --conversation 'Ines RCS' --message 'Ines RCS:Coucou en RCS' essai texte")
    r = attendre("un RCS reçu arrive sur le PC", lambda: fil("Coucou en RCS"))
    assert r["id"] < 0 and r["rep"], r
    e = api("tel/envoyer", {"a": r["nums"][0], "texte": "x", "fil": r["id"]})
    assert "Google Messages" in e.get("erreur", ""), e
    print("ok : réponse impossible bien expliquée")

    # La même personne écrit en RCS : une seule conversation, et la réponse repart en RCS.
    adb("shell", "am", "start", "-n", "fr.echosystem/.EssaiActivity", "--es", "num", f["nums"][0], "--es", "rcs", "'Et en RCS ?'")
    r = attendre("le RCS rejoint la conversation des SMS", lambda: fil("Et en RCS ?"))
    assert r["id"] == f["id"], r
    assert api("tel/envoyer", {"a": f["nums"][0], "texte": "Je reponds en RCS", "fil": f["id"]}) is True
    attendre("la réponse part par le bouton Répondre", lambda: "RCS envoyé : Je reponds en RCS" in adb("logcat", "-d", "-s", "Echo:I").decode())
    assert [m["texte"] for m in messages(f)][:2] == ["Je reponds en RCS", "Et en RCS ?"], messages(f)
    assert not fil("Je reponds en RCS")["nonlus"], "une réponse ne doit pas être marquée non lue"

    time.sleep(5)  # la notification du SMS a été triée entre-temps
    n = [m["texte"] for m in messages(f)].count("On y va demain ?")
    assert n == 1, f"SMS en double : {n}"
    print("ok : pas de doublon entre SMS et notifications")

    contacts = api("tel/contacts", {})
    assert isinstance(contacts, list), contacts

    adb("shell", "am", "start", "-n", "fr.echosystem/.MessagesActivity")
    time.sleep(7)
    capture("2-messages-android")
    l, h = 1080, 2400
    adb("shell", "input", "tap", str(l // 2), str(int(h * .17)))
    time.sleep(3)
    capture("3-conversation-android")
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(2)
    capture("4-retour-android")
    adb("shell", "am", "start", "-n", "fr.echosystem/.EchoActivity")
    time.sleep(3)
    capture("5-echo-relie")

    with sync_playwright() as p:
        page = p.chromium.launch(channel="chrome").new_page(viewport={"width": 1060, "height": 690})
        page.goto(f"{URL}/entrer?jeton={jeton()}&app=messages&fil={f['id']}")
        page.wait_for_selector(".bulle")
        time.sleep(2)
        page.screenshot(path=SORTIE / "6-messages-pc.png")

    noyau.kill()
    noyau.wait()
    noyau = subprocess.Popen([os.path.abspath("pc/echo-system"), "--noyau"])
    attendre("la liaison revient toute seule", lambda: api("etat")["connecte"], 90)
    print("TOUT EST BON")
finally:
    capture("9-fin")
    (SORTIE / "android.txt").write_bytes(adb("logcat", "-d", "-s", "Echo:*", "AndroidRuntime:E", "chromium:*")[-60000:])
    noyau.kill()
