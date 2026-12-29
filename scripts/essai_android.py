"""Essai complet : un vrai Android (émulateur) relié au noyau du PC, avec la version qui sera publiée."""
import base64, io, os, pathlib, re, subprocess, sys, time

from PIL import Image
from playwright.sync_api import sync_playwright

from android import adb, capture, ecrire, elements, ouvrir, toucher, voir
from operateur import PORT, ouvrir_operateur, recus
from pc import URL, api, attendre, jeton
from vues_android import appels, mesurer, parcourir, pay, preparer

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)


def fil(texte):
    return next((f for f in api("tel/fils", {}) if f["extrait"] == texte), None)


def messages(f):
    return api("tel/messages", {"fil": f["id"], "avant": 0})["liste"]


def base(uri, *a):
    return adb("shell", "content", "query", "--uri", uri, *a).decode()


noyau = subprocess.Popen([os.path.abspath("pc/echo-system"), "--noyau"], env=dict(os.environ, ECHO_BT="0.0.0.0:47810"))
try:
    attendre("le noyau répond", lambda: api("etat")["pc"])
    preparer(sys.argv[1])
    adb("shell", "cmd", "notification", "allow_listener", "fr.echosystem/fr.echosystem.Ecoute")
    adb("emu", "sms", "send", "0639981204", "Avant la liaison")
    time.sleep(3)

    code = api("associer", {})["code"]
    # L'émulateur n'a pas de PC en Bluetooth : une prise réseau remplace le canal, tout le reste est le vrai code.
    ouvrir("EssaiActivity", "--es", "code", code, "--es", "bt", "10.0.2.2:47810")
    attendre("téléphone relié", lambda: api("etat")["connecte"])
    attendre("relié en Bluetooth", lambda: api("etat")["voie"] == "bt")
    f = attendre("un SMS d'avant la liaison est là", lambda: fil("Avant la liaison"))
    assert f["nums"][0].endswith("639981204"), f  # l'émulateur, américain, écrit +1…

    adb("emu", "sms", "send", "0639981204", "On y va demain ?")
    attendre("un SMS reçu arrive sur le PC", lambda: fil("On y va demain ?"))
    assert api("tel/lu", {"fil": f["id"]}) is True
    attendre("lire sur le PC vaut lecture sur le téléphone", lambda: not fil("On y va demain ?")["nonlus"])

    print("envoi :", api("tel/envoyer", {"a": ["0639981204"], "texte": "Oui, 14 h !", "fil": f["id"]}))
    attendre("le SMS envoyé du PC est dans le téléphone",
             lambda: any(m["texte"] == "Oui, 14 h !" and m["sens"] == "envoye" for m in messages(f)))

    # Un RCS n'existe que dans sa notification. Le shell en publie une du même genre.
    adb("shell", "cmd notification post -S messaging --conversation 'Ines RCS' --message 'Ines RCS:Coucou en RCS' essai texte")
    r = attendre("un RCS reçu arrive sur le PC", lambda: fil("Coucou en RCS"))
    assert r["id"] < 0 and r["rep"], r
    e = api("tel/envoyer", {"a": r["nums"], "texte": "x", "fil": r["id"]})
    assert "Google Messages" in e.get("erreur", ""), e
    print("ok : réponse impossible bien expliquée")

    # La même personne écrit en RCS : une seule conversation, et la réponse repart en RCS.
    ouvrir("EssaiActivity", "--es", "num", f["nums"][0], "--es", "rcs", "'Et en RCS ?'")
    r = attendre("le RCS rejoint la conversation des SMS", lambda: fil("Et en RCS ?"))
    assert r["id"] == f["id"], r
    p = attendre("la photo du RCS est gardée", lambda: [p for m in messages(f) for p in m["pieces"] if p["id"][0] == "n"])[0]
    assert (p["l"], p["h"]) == (800, 600) and len(base64.b64decode(api("tel/image", {"id": p["id"]})["b"])) > 5000, p
    assert api("tel/envoyer", {"a": f["nums"], "texte": "Je reponds en RCS", "fil": f["id"]}) is True
    attendre("la réponse part par le bouton Répondre", lambda: "RCS envoyé : Je reponds en RCS" in adb("logcat", "-d", "-s", "Echo:I").decode())
    assert messages(f)[0]["texte"] == "Je reponds en RCS", messages(f)
    assert not fil("Je reponds en RCS")["nonlus"], "une réponse ne doit pas être marquée non lue"

    time.sleep(5)  # la notification du SMS a été triée entre-temps
    n = [m["texte"] for m in messages(f)].count("On y va demain ?")
    assert n == 1, f"SMS en double : {n}"
    print("ok : pas de doublon entre SMS et notifications")

    # Le contact, modifié depuis le PC. Ce que le PC ne montre pas doit rester intact.
    c = api("tel/fiche", {"num": "0639981201"})
    assert c["nom"] == "Inès Martin" and c["mails"][0]["valeur"] == "ines.martin@example.com" and c["anniversaire"] == "2008-05-12", c
    c = api("tel/enregistrer", {"id": c["id"], "prenom": "Inès", "famille": "Martinez", "entreprise": "", "note": "Reliure", "nums": c["nums"] + [{"id": 0, "valeur": "0467000000"}], "mails": c["mails"]})
    assert c["nom"] == "Inès Martinez" and [n["valeur"] for n in c["nums"]] == ["0639981201", "0467000000"] and c["anniversaire"] == "2008-05-12" and not c["entreprise"] and c["note"] == "Reliure", c
    lignes = base("content://com.android.contacts/data", "--projection", "mimetype:data1", "--where", f"contact_id={c['id']}")
    assert "Inès Martinez" in lignes and "2008-05-12" in lignes and "Lycée" not in lignes, lignes
    print("ok : contact modifié depuis le PC, dans le répertoire d'Android")
    api("tel/enregistrer", {"id": c["id"], "famille": "Martin", "entreprise": "Lycée Paul-Valéry", "note": "", "nums": c["nums"][:1]})
    x = api("tel/enregistrer", {"id": 0, "prenom": "Neuf", "famille": "Contact", "nums": [{"id": 0, "valeur": "0639981299"}]})
    assert x["id"] and x["nom"] == "Neuf Contact", x
    attendre("le nouveau contact est dans la liste", lambda: any(p["nom"] == "Neuf Contact" for p in api("tel/contacts", {})))
    assert "nom ou un numéro" in api("tel/enregistrer", {"id": 0, "prenom": ""})["erreur"]
    assert api("tel/favori", {"id": x["id"], "oui": True}) is True and api("tel/fiche", {"id": x["id"]})["favori"] is True
    assert api("tel/supprimer", {"id": x["id"]}) is True
    attendre("supprimé du PC, il n'est plus dans la liste", lambda: all(p["nom"] != "Neuf Contact" for p in api("tel/contacts", {})))

    assert any(x["fil"] == f["id"] for x in api("tel/chercher", {"q": "va demain"}))
    print("ok : recherche dans les messages")

    # Sans que Téléphone soit l'appli d'appel : le PC montre quand même qui on appelle, et raccroche.
    assert api("tel/appeler", {"num": "0639981201"}) is True
    a = attendre("le PC lance un appel sur le téléphone et le suit", lambda: (lambda e: e["liste"] and e)(api("tel/appels", {})))
    assert a["pc"] and not a["defaut"] and a["liste"][0]["nom"] == "Inès Martin" and a["liste"][0]["etat"] == "ligne", a
    assert api("tel/raccrocher", {}) is True
    attendre("raccroché du PC, sans être l'appli d'appel", lambda: not api("tel/appels", {})["liste"])
    time.sleep(3)

    with sync_playwright() as p:
        page = p.chromium.launch(channel="chrome").new_page(viewport={"width": 1060, "height": 690})
        page.goto(f"{URL}/entrer?jeton={jeton()}&app=messages&fil={f['id']}")
        page.wait_for_selector(".image img")
        time.sleep(2)
        page.screenshot(path=SORTIE / "40-messages-pc.png")

    noyau.kill()
    noyau.wait()
    noyau = subprocess.Popen([os.path.abspath("pc/echo-system"), "--noyau"], env=dict(os.environ, ECHO_BT="0.0.0.0:47810"))
    attendre("la liaison revient toute seule", lambda: api("etat")["connecte"], 90)

    parcourir(SORTIE)
    pay(SORTIE)
    appels(SORTIE)
    mesurer()

    # Un appel mené depuis le PC. Téléphone doit être l'appli d'appel.
    adb("shell", "cmd", "role", "add-role-holder", "android.app.role.DIALER", "fr.echosystem")
    en_cours = lambda: api("tel/appels", {})["liste"]
    adb("emu", "gsm", "call", "0639981203")
    a = attendre("le PC voit le téléphone sonner", en_cours)[0]
    assert a["etat"] == "sonne" and a["nom"] == "Maman", a
    assert api("tel/repondre", {}) is True
    attendre("décroché depuis le PC", lambda: en_cours()[0]["etat"] == "actif" and api("tel/appels", {})["pc"])
    assert api("tel/micro", {"coupe": True}) is True and api("tel/touche", {"t": "5"}) is True and api("tel/hautparleur", {"oui": True}) is True
    attendre("micro coupé et haut-parleur mis depuis le PC", lambda: (lambda e: e["muet"] and e["hautparleur"])(api("tel/appels", {})))
    capture(SORTIE, "38-appel-pris-du-pc")
    assert api("tel/raccrocher", {}) is True
    attendre("raccroché depuis le PC", lambda: not en_cours())
    attendre("l'appel est dans le journal du PC", lambda: api("tel/journal", {})[0]["nom"] == "Maman")
    # Ce qu'on fait sur un appareil ne s'ouvre pas sur l'autre.
    adb("shell", "input", "keyevent", "HOME")
    devant = lambda: re.search(r"topResumedActivity=.*", adb("shell", "dumpsys", "activity", "activities").decode())[0]
    assert api("tel/appeler", {"num": "0639981201"}) is True
    attendre("le PC appelle", en_cours)
    time.sleep(3)
    assert "echosystem" not in devant() and api("tel/appels", {})["pc"], devant()
    capture(SORTIE, "39-appel-du-pc-vu-du-telephone")
    api("tel/raccrocher", {})
    attendre("raccroché", lambda: not en_cours())
    ouvrir("TelephoneActivity", "-a", "android.intent.action.DIAL", "-d", "tel:0639981202")
    toucher("Appeler")
    attendre("le téléphone appelle", en_cours)
    assert not api("tel/appels", {})["pc"]
    toucher("Raccrocher")
    attendre("raccroché", lambda: not en_cours())
    print("ok : chaque appel reste sur l'appareil qui le mène")
    adb("shell", "cmd", "role", "remove-role-holder", "android.app.role.DIALER", "fr.echosystem")
    time.sleep(5)  # Android arrête l'appli qui perd ce rôle
    attendre("la liaison revient d'elle-même", lambda: api("etat")["connecte"], 90)

    # Une photo part en MMS, vers un faux opérateur. Android relit et range le message envoyé : son format est bon.
    galerie = re.findall(r"_id=(\d+)", base("content://media/external/images/media", "--projection", "_id"))[-1]  # la photo que parcourir() a enregistrée
    ouvrir_operateur()
    adb("root")
    adb("wait-for-device")
    time.sleep(3)
    adb("shell", "cmd phone cc set-value enabledMMS true")  # coupé par l'opérateur simulé
    adb("shell", f"sqlite3 /data/user_de/0/com.android.providers.telephony/databases/telephony.db \"update or replace carriers set mmsc='http://10.0.2.2:{PORT}/' where mmsc!=''\"")
    time.sleep(8)
    b = io.BytesIO()
    Image.effect_noise((1600, 1200), 80).convert("RGB").save(b, "PNG")
    e = api("tel/envoyer", {"a": ["0639981204"], "texte": "Avec l'été ☀️", "fil": f["id"], "pieces": [{"nom": "vue du phare.png", "type": "image/png", "b": base64.b64encode(b.getvalue()).decode()}]})
    print("MMS :", e, f"({len(b.getvalue()) // 1024} Ko au départ, {[len(x) // 1024 for x in recus]} Ko chez l'opérateur)")
    assert e is True and len(recus) == 1, e
    m = attendre("la photo envoyée est dans la conversation", lambda: next((m for m in messages(f) if m["texte"] == "Avec l'été ☀️"), None))
    assert m["sens"] == "envoye" and m["pieces"][0]["type"] == "image/jpeg" and m["pieces"][0]["l"] > 300, m
    assert len(base64.b64decode(api("tel/image", {"id": m["pieces"][0]["id"]})["b"])) > 50_000 and len(recus[0]) < 1 << 20, len(recus[0])
    assert "0639981204" in base(f"content://mms/{m['cle'][1:]}/addr", "--projection", "address:type")

    # Pareil au doigt : une photo de la galerie, envoyée depuis le téléphone.
    ouvrir("MessagesActivity", "-a", "android.intent.action.SEND", "-t", "image/jpeg", "--eu", "android.intent.extra.STREAM", f"content://media/external/images/media/{galerie}")
    voir("À")
    ecrire("lu")
    toucher("Lucas Bernard")
    voir("Pièce jointe")
    capture(SORTIE, "41-piece-jointe")
    toucher("Envoyer")
    attendre("la photo envoyée du téléphone est chez l'opérateur", lambda: len(recus) == 2)
    capture(SORTIE, "42-photo-envoyee")
    m = messages(next(x for x in api("tel/fils", {}) if x["nom"] == "Lucas Bernard"))[0]
    assert m["sens"] == "envoye" and m["pieces"][0]["type"] == "image/jpeg", m

    # Supprimer une discussion : d'abord du PC seulement, puis du téléphone, puis des deux.
    nommee = lambda nom: next((x for x in api("tel/fils", {}) if x["nom"] == nom), None)
    ines = nommee("Ines RCS")
    assert api("tel/effacer", {"fil": ines["id"], "partout": False}) is True
    assert not nommee("Ines RCS")
    ouvrir("MessagesActivity")
    for _ in range(3):
        if any(e[0] == "Retour" for e in elements()):
            toucher("Retour")
            time.sleep(2)
    voir("Messages")
    toucher("Ines RCS", tenir=True)
    voir("Supprimer")
    capture(SORTIE, "43-options")
    toucher("Supprimer")
    voir("Supprimer de ce téléphone")
    capture(SORTIE, "44-supprimer")
    toucher("Supprimer de ce téléphone")
    time.sleep(3)
    assert all(e[0] != "Ines RCS" for e in elements()), elements()
    capture(SORTIE, "45-supprimee")
    toucher("Lucas Bernard", tenir=True)
    toucher("Supprimer")
    toucher("Supprimer aussi sur*")
    attendre("supprimée du téléphone, elle disparaît aussi du PC", lambda: not nommee("Lucas Bernard"))
    assert api("tel/effacer", {"fil": f["id"], "partout": True}) is True
    assert all(x["id"] != f["id"] for x in api("tel/fils", {})) and not messages(f)
    adb("emu", "sms", "send", "0639981204", "Me revoila")
    try:
        attendre("elle revient avec un nouveau message", lambda: fil("Me revoila"), 30)
    except SystemExit:
        print(adb("shell", "date", "+%s").decode(), adb("shell", "content query --uri content://sms --projection _id:thread_id:date:date_sent:address:body").decode()[-900:], adb("shell", "content query --uri 'content://mms-sms/conversations?simple=true' --projection _id:date:snippet").decode(), f, api("tel/fils", {}))
        raise
    assert [m["texte"] for m in messages(f)] == ["Me revoila"], messages(f)
    print("TOUT EST BON")
finally:
    capture(SORTIE, "99-fin")
    (SORTIE / "android.txt").write_bytes(adb("logcat", "-d", "-s", "Echo:*", "AndroidRuntime:E", "ActivityManager:E")[-60000:])
    noyau.kill()
