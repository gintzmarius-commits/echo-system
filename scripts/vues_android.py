"""Parcourt les applis Android sur un émulateur rempli, comme le ferait un doigt, et photographie chaque page."""
import pathlib, sys, time

from android import Film, adb, capture, ecrire, elements, fluidite, ouvrir, retour, toucher, voir
from pc import attendre


def preparer(apk):
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")  # l'émulateur est lent, ses alertes cachent l'écran
    adb("shell", "settings", "put", "system", "time_12_24", "24")
    adb("install", "-g", apk)
    adb("shell", "cmd", "appops", "set", "fr.echosystem", "WRITE_SMS", "allow")
    adb("shell", "cmd", "deviceidle", "whitelist", "+fr.echosystem")
    ouvrir("EssaiActivity", "--ez", "semer", "true")
    attendre("contacts, messages et appels créés", lambda: b"semis fini" in adb("logcat", "-d", "-s", "Echo:I"), 200)


def parcourir(d):
    c = lambda nom: capture(d, nom)
    ouvrir("MessagesActivity")
    voir("Messages")
    c("01-messages")
    toucher("Inès Martin")
    voir("Parfait, à samedi")
    c("02-conversation")
    toucher("Photo")
    voir("Enregistrer dans la galerie")
    c("03-photo-en-grand")
    toucher("Enregistrer dans la galerie")
    time.sleep(2)
    retour()
    toucher("Ajouter une pièce jointe")
    voir("Photos et vidéos")
    c("04-ajouter")
    retour()
    toucher("Inès Martin")
    voir("ines.martin@example.com")
    c("05-contact")
    toucher("Modifier")
    voir("Ajouter un numéro")
    c("06-modifier")
    retour()
    retour()
    retour()
    toucher("Nouveau message")
    voir("À")
    c("07-nouveau")
    ecrire("lu")
    toucher("Lucas Bernard")
    voir("Je te rappelle*")
    c("08-lien-numero")
    retour()
    retour()

    ouvrir("ContactsActivity")
    voir("Contacts")
    c("10-contacts")
    ouvrir("TelephoneActivity")
    voir("Téléphone")
    c("11-recents")
    toucher("Clavier")
    for t in "4637":
        toucher(t)
    c("12-clavier")
    ouvrir("EchoActivity")
    voir("Echo-system")
    c("13-echo-system")

    adb("shell", "cmd", "uimode", "night", "yes")
    time.sleep(2)
    c("20-nuit-echo-system")
    ouvrir("MessagesActivity")
    c("21-nuit-messages")
    toucher("Inès Martin")
    c("22-nuit-conversation")
    retour()
    ouvrir("TelephoneActivity")
    c("23-nuit-clavier")
    adb("shell", "cmd", "uimode", "night", "no")


def nouveautes(d):
    """Les annonces en goutte de verre, le lecteur intégré, la couleur et le fond d'une conversation."""
    c = lambda nom: capture(d, nom)
    annoncer = lambda nom, texte: adb("shell", f"cmd notification post -S messaging --conversation '{nom}' --message '{nom}:{texte}' essai{time.time()} texte")
    adb("shell", "settings", "put", "global", "heads_up_notifications_enabled", "0")  # celles d'Android cacheraient les nôtres
    adb("shell", "cmd", "notification", "allow_listener", "fr.echosystem/fr.echosystem.Ecoute")
    lent = lambda k: adb("shell", "settings", "put", "global", "animator_duration_scale", str(k))
    ouvrir("MessagesActivity")
    voir("Messages")
    time.sleep(4)
    lent(8)
    with Film(d, "g1-annonce"):
        annoncer("Inès Martin", "On part à 14 h, tu passes me prendre ?")
        time.sleep(20)
    lent(1)
    annoncer("Lucas Bernard", "J ai retrouvé tes écouteurs, ils étaient sous le canapé. Je te les rapporte demain au lycée si tu veux !")
    c("40-annonce")
    time.sleep(7)
    lent(8)
    with Film(d, "g2-annonce-ouvrir"):
        annoncer("Lucas Bernard", "Tu me dis ?")
        time.sleep(3.5)
        t = time.time()
        adb("shell", "input", "tap", "540", "200")
        print(f"toucher la goutte a pris {time.time() - t:.1f} s", flush=True)
        time.sleep(9)
    lent(1)
    if not any(e[0].startswith("Je te rappelle") for e in elements()):  # l'émulateur a touché trop tard
        annoncer("Lucas Bernard", "Alors ?")
        time.sleep(.7)
        adb("shell", "input", "tap", "540", "200")
    voir("Je te rappelle*")
    c("41-annonce-ouverte")
    adb("shell", "appops", "set", "fr.echosystem", "SYSTEM_ALERT_WINDOW", "allow")
    adb("shell", "input", "keyevent", "HOME")
    time.sleep(2)
    lent(8)
    with Film(d, "g3-survol"):
        annoncer("Inès Martin", "Tu as eu mon message ?")
        time.sleep(20)
    lent(1)
    annoncer("Lucas Bernard", "Tu as vu ?")
    c("42-survol")
    time.sleep(7)
    annoncer("Lucas Bernard", "Je suis devant chez toi")
    time.sleep(1.5)
    adb("shell", "input", "tap", "540", "200")
    voir("Je te rappelle*")
    print("ok : la goutte, touchée depuis l'accueil, ouvre la conversation")
    time.sleep(6)

    ouvrir("MessagesActivity")
    while not any(e[0] == "Nouveau message" for e in elements()):
        retour()
    toucher("Sarah Benali")
    voir("Document PDF")
    c("43-pieces")
    toucher("Lire")
    time.sleep(1)
    c("44-vocal")
    lent(6)
    with Film(d, "g4-video"):
        toucher("Vidéo")
        time.sleep(7)
    lent(1)
    adb("shell", "input", "tap", "540", "500")  # ses boutons se cachent pendant la lecture
    c("45-video")
    retour()
    time.sleep(1.5)
    toucher("Document PDF")
    voir("Page 1")
    c("46-pdf")
    toucher("Page 1")
    voir("Fermer")
    c("47-pdf-en-grand")
    retour()
    retour()
    toucher("Texte")
    voir("Courses pour samedi*")
    c("48-texte")
    retour()

    toucher("Sarah Benali")
    toucher("Couleur et fond")
    voir("Dégradé")
    toucher("Couleur 3")
    lent(6)
    with Film(d, "g5-fond"):
        toucher("Gouttes")
        time.sleep(6)
    lent(1)
    c("50-gouttes")
    for i, (couleur, fond) in enumerate([("Couleur 2", "Courbes"), ("Couleur 5", "Dégradé"), ("Couleur 7", "Vagues")]):
        toucher(couleur)
        if fond == "Vagues":
            time.sleep(3)  # un émulateur encore occupé ne verrait que le début et la fin du geste, donc un appui
            adb("shell", "input", "swipe", "950", "2040", "250", "2040", "900")
        toucher(fond)
        time.sleep(1)
        c(f"51-{i}-{fond}")
    retour()
    c("52-conversation-vagues")
    adb("shell", "cmd", "uimode", "night", "yes")
    c("53-nuit-vagues")
    adb("shell", "cmd", "uimode", "night", "no")
    adb("shell", "settings", "put", "global", "heads_up_notifications_enabled", "1")


def mesurer():
    """Vitesse d'ouverture et travail de l'appli à chaque image. L'émulateur est plus lent qu'un téléphone : ce sont des maximums."""
    for nom in ("MessagesActivity", "TelephoneActivity", "ContactsActivity"):
        adb("shell", "am", "force-stop", "fr.echosystem")
        time.sleep(2)
        froid = ouvrir(nom)
        time.sleep(3)
        adb("shell", "input", "keyevent", "HOME")
        time.sleep(1.5)
        print(f"{nom} : {froid} ms à froid, {ouvrir(nom)} ms ensuite", flush=True)
    ouvrir("MessagesActivity")
    time.sleep(2)
    glisser = lambda: [adb("shell", "input", "swipe", "540", "1700", "540", "700", "250") or time.sleep(.3) or adb("shell", "input", "swipe", "540", "700", "540", "1700", "250") for _ in range(4)]
    glisser()  # une fois à vide : Android compile ce qu'il découvre
    print("défilement de la liste :", fluidite(glisser))
    print("ouvrir une conversation :", fluidite(lambda: toucher("Inès Martin") or time.sleep(1)))
    print("défilement de la conversation :", fluidite(glisser))
    retour()


def appels(d):
    """L'émulateur sait se faire appeler. Téléphone devient l'appli d'appel."""
    adb("shell", "cmd", "role", "add-role-holder", "android.app.role.DIALER", "fr.echosystem")
    ouvrir("TelephoneActivity")
    adb("emu", "gsm", "call", "0639981201")
    attendre("l'appel sonne", lambda: b"channel=sonne" in adb("shell", "dumpsys", "notification", "--noredact"))
    time.sleep(3)
    capture(d, "30-notification-appel")
    adb("shell", "input", "tap", "773", "436")  # « Répondre » dans la notification, que uiautomator ne voit pas
    voir("Haut-parleur")
    capture(d, "31-en-appel")
    toucher("Micro")
    toucher("Clavier", 5)
    capture(d, "32-clavier-en-appel")
    toucher("Raccrocher")
    time.sleep(3)
    capture(d, "33-apres")

    adb("shell", "input", "keyevent", "SLEEP")
    time.sleep(2)
    adb("emu", "gsm", "call", "0639981202")
    voir("Répondre par message")
    capture(d, "34-ecran-eteint")
    toucher("Refuser")
    time.sleep(3)

    ouvrir("TelephoneActivity")
    toucher("Clavier")
    for t in "0639981205":
        toucher(t)
    toucher("Appeler")
    voir("Appel…")
    capture(d, "35-appel-sortant")
    adb("emu", "gsm", "accept", "0639981205")
    voir("0:0*")
    adb("emu", "gsm", "call", "0639981203")
    voir("Répondre")
    capture(d, "36-deuxieme-appel")
    toucher("Répondre")
    voir("Permuter")
    capture(d, "37-deux-appels")
    toucher("Raccrocher")
    time.sleep(2)
    toucher("Raccrocher")
    time.sleep(3)
    adb("shell", "cmd", "role", "remove-role-holder", "android.app.role.DIALER", "fr.echosystem")


def films(d):
    """Les animations au ralenti, six fois plus lentes : l'émulateur montre trop peu d'images par seconde pour les juger en vrai."""
    def filmer(nom, secondes, *geste):
        time.sleep(1.5)
        with Film(d, nom):
            adb("shell", *geste)
            time.sleep(secondes)

    place = lambda texte: [str(v) for v in voir(texte)[1:3]]
    adb("shell", "settings", "put", "global", "animator_duration_scale", "6")
    ouvrir("MessagesActivity")
    filmer("f1-ouvrir", 4, "input", "tap", *place("Inès Martin"))
    x, y = place("Inès Martin")
    filmer("f2-tirer", 3, "input", "swipe", x, y, str(int(x) + 260), str(int(y) + 90), "1500")
    if any(e[0] == "Modifier" for e in elements()):
        retour()
        time.sleep(4)
    filmer("f3-menu", 4, "input", "tap", *place("Ajouter une pièce jointe"))
    retour()
    time.sleep(3)
    toucher("SMS")
    ecrire("Coucou")
    filmer("f4-envoi", 6, "input", "tap", *place("Envoyer"))
    retour()
    time.sleep(3)
    filmer("f5-retour", 4, "input", "keyevent", "BACK")
    filmer("f9-bout", 3, "input", "swipe", "540", "700", "540", "1500", "250")
    filmer("f6-nouveau", 4, "input", "tap", *place("Nouveau message"))
    retour()
    retour()
    ouvrir("TelephoneActivity")
    toucher("Clavier")
    time.sleep(3)
    filmer("f7-onglets", 4, "input", "tap", *place("Récents"))
    adb("shell", "am", "force-stop", "fr.echosystem")
    filmer("f8-echo", 14, "am", "start", "-n", "fr.echosystem/.EchoActivity")
    adb("shell", "settings", "put", "global", "animator_duration_scale", "1")


if __name__ == "__main__":
    d = pathlib.Path("vues")
    d.mkdir(exist_ok=True)
    try:
        preparer(sys.argv[1])
        quoi = sys.argv[2:] or ["parcourir", "nouveautes", "appels", "films", "mesurer"]
        if "parcourir" in quoi: parcourir(d)
        if "nouveautes" in quoi: nouveautes(d)
        if "appels" in quoi: appels(d)
        if "films" in quoi: films(d)
        if "mesurer" in quoi: mesurer()
        print("TOUT EST BON")
    finally:
        capture(d, "99-fin")
        (d / "android.txt").write_bytes(adb("logcat", "-d", "-s", "Echo:*", "AndroidRuntime:E", "ActivityManager:E")[-60000:])
