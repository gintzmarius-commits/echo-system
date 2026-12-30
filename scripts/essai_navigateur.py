"""Navigateur : un vrai Android (émulateur) et le noyau du PC, sur trois petits sites inventés."""
import os, pathlib, subprocess, sys, time

from PIL import Image

import faux_site
from android import Film, adb, capture, ecrire, elements, fluidite, ouvrir, retour, toucher, voir
from pc import api, attendre

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)
SITE = "http://10.0.2.2:8099"  # ce PC, vu de l'émulateur

faux_site.servir()
noyau = subprocess.Popen([os.path.abspath("pc/echo-system"), "--noyau"], env=dict(os.environ, ECHO_BT="0.0.0.0:47810"))


def taper(texte):
    """Par petits bouts : ce téléphone simulé dessine si lentement qu'Android jette les touches qui attendent trop."""
    for i in range(0, len(texte), 4):
        ecrire(texte[i:i + 4])
        time.sleep(1)


class Ralenti(Film):
    """Filme avec des animations dix fois plus lentes : ce téléphone simulé a le temps d'en dessiner chaque étape."""

    def __enter__(self):
        adb("shell", "settings", "put", "global", "animator_duration_scale", "10")
        time.sleep(1)
        super().__enter__()

    def __exit__(self, *a):
        super().__exit__(*a)
        adb("shell", "settings", "put", "global", "animator_duration_scale", "1")
        time.sleep(1)


def nav(m, **p):
    r = api("nav/" + m, p)
    if isinstance(r, dict) and "erreur" in r:
        raise SystemExit(f"ÉCHEC : {r['erreur']}")
    return r


try:
    attendre("le noyau répond", lambda: api("etat")["pc"])
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    adb("install", sys.argv[1])
    for p in "READ_SMS SEND_SMS READ_CONTACTS WRITE_CONTACTS POST_NOTIFICATIONS".split():
        adb("shell", "pm", "grant", "fr.echosystem", f"android.permission.{p}")
    ouvrir("NavigateurActivity")
    voir("On va où ?", 40)
    capture(SORTIE, "01-vide")
    ouvrir("EssaiActivity", "--es", "code", api("associer", {})["code"])
    attendre("téléphone relié", lambda: api("etat")["connecte"])

    # Une page, et rien de caché sous la barre.
    ouvrir("NavigateurActivity")
    toucher("Chercher sur le web")
    time.sleep(2)
    taper("10.0.2.2:8099/mer")
    voir("10.0.2.2:8099/mer")
    capture(SORTIE, "02-palette")
    adb("shell", "input", "keyevent", "ENTER")
    voir("Les bateaux rentrent*", 40)
    time.sleep(3)
    capture(SORTIE, "03-page")
    toucher("Compris")
    attendre("le bandeau du site se touche au-dessus de la barre", lambda: not any(e[0] == "Compris" for e in elements()))
    attendre("le PC voit cet onglet", lambda: any(o["url"] == SITE + "/mer" for o in nav("etat")["lointain"]))

    # On lit : la barre se ramasse. On remonte : elle revient.
    with Film(SORTIE, "repli"):
        for _ in range(2):
            adb("shell", "input", "swipe", "540", "1700", "540", "900", "250")
            time.sleep(.8)
        capture(SORTIE, "04-repliee")
        adb("shell", "input", "swipe", "540", "900", "540", "1500", "250")
        time.sleep(1)
    print("fluidité, page :", fluidite(lambda: [adb("shell", "input", "swipe", "540", "1700", "540", "700", "160") for _ in range(4)]))
    adb("shell", "input", "swipe", "540", "900", "540", "1500", "250")
    toucher("Menu")
    voir("Sur ton PC")
    capture(SORTIE, "05-menu")
    toucher("Favoris")
    attendre("le favori est aussi sur le PC", lambda: [f["titre"] for f in nav("etat")["favoris"]] == ["La Criée"])
    retour()

    # Le PC continue cette page, et l'inverse.
    nav("onglets", l=[{"url": SITE + "/velo", "titre": "Pignon"}, {"url": SITE + "/nuit", "titre": "Observatoire"}])
    nav("favori", url=SITE + "/velo", titre="Pignon", oui=True)
    nav("envoyer", url=SITE + "/nuit", titre="Observatoire")
    voir("Ce soir, Jupiter*", 40)
    capture(SORTIE, "06-du-pc")
    time.sleep(5)
    print(elements()[-6:])
    toucher("Menu")
    voir("Sur ton PC")
    retour()

    # Les onglets : un carrousel. La page devient une carte ; on fait glisser vers la droite ; vers le haut, on ferme.
    onglets = voir("Onglets")
    with Ralenti(SORTIE, "ouvre"):
        adb("shell", "input", "tap", str(onglets[1]), str(onglets[2]))
        time.sleep(8)
    voir("Onglet La Criée")
    capture(SORTIE, "07-cartes")
    adb("shell", "input", "swipe", "400", "1100", "760", "1100", "260")
    time.sleep(1.5)
    capture(SORTIE, "08-cartes-glissees")
    with Ralenti(SORTIE, "ferme"):
        adb("shell", "input", "tap", "600", "1100")
        time.sleep(8)
    voir("Les bateaux rentrent*")
    capture(SORTIE, "08-revenue")
    n = voir("10.0.2.2")
    with Ralenti(SORTIE, "glisse"):
        adb("shell", "input", "swipe", "760", str(n[2]), "380", str(n[2]), "420")
        time.sleep(7)
    voir("Ce soir, Jupiter*")
    with Film(SORTIE, "tire"):
        adb("shell", "input", "swipe", "540", str(n[2]), "540", "1200", "500")
        time.sleep(2)
    voir("Onglet Observatoire")
    toucher("Nouvel onglet")
    voir("Ouvert sur*")
    capture(SORTIE, "09-accueil")
    toucher("Pignon")
    voir("Le tour de l'étang*", 40)
    time.sleep(2)
    capture(SORTIE, "10-velo")
    toucher("Onglets")
    voir("Onglet Pignon")
    time.sleep(1)
    capture(SORTIE, "10b-trois")
    with Ralenti(SORTIE, "jette"):
        adb("shell", "input", "swipe", "600", "1200", "600", "560", "250")
        time.sleep(12)
    attendre("la carte jetée vers le haut est fermée", lambda: not any(e[0] == "Onglet Pignon" for e in elements()))
    capture(SORTIE, "10c-jetee")
    toucher("Onglets du PC")
    time.sleep(2)
    p = [e for e in elements() if e[0] == "Pignon"][-1]  # celui de la liste, pas ceux de la page derrière
    adb("shell", "input", "tap", str(p[1]), str(p[2]))
    voir("On part de la gare*", 40)

    # Des résultats de recherche : la barre du site a disparu, la nôtre montre les mots et les modifie
    toucher("10.0.2.2")
    time.sleep(2)
    taper("10.0.2.2:8099/search?q=marees")
    adb("shell", "input", "keyevent", "ENTER")
    voir("Résultat 1 pour marees", 40)
    capture(SORTIE, "10d-recherche")
    assert not any(e[0] == "Logo" for e in elements()), "la barre du site est encore là"
    retour()
    capture(SORTIE, "10e-retour")
    r, _, b, *_ = Image.open(SORTIE / "10e-retour.png").getpixel((540, 200))
    assert r > 150 and b < 90, "la page d'avant n'est pas revenue"
    toucher("Menu")  # uiautomator, lui, verrait encore l'autre page tant qu'elle n'est pas rechargée
    toucher("Recharger")
    voir("Le tour de l'étang*", 40)

    # Les régies publicitaires ne sont pas appelées
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-n", "fr.echosystem/.NavigateurActivity", "-d", SITE + "/regie")
    attendre("la pub n'a pas été demandée", lambda: any(o["titre"] == "Pub vide" for o in nav("etat")["lointain"]))
    retour()
    adb("shell", "am", "start", "-W", "-n", "fr.echosystem/.NavigateurActivity")
    voir("Le tour de l'étang*", 40)

    # Ce que demandent les pages
    toucher("Menu")
    toucher("Dans la page")
    time.sleep(1)
    taper("vent")
    attendre("trouvé dans la page", lambda: any(e[0].endswith("sur 8") for e in elements()))
    capture(SORTIE, "11-trouver")
    toucher("Fermer la recherche")
    for _ in range(12):  # jusqu'en bas : une page donne aussi la liste de ce qu'on n'y voit pas
        if any(e[0] == "Réserver" and 300 < e[2] < 2000 and e[4] - e[3] > 40 for e in elements()):
            break
        adb("shell", "input", "swipe", "540", "1700", "540", "700", "300")
        time.sleep(1.5)
    adb("shell", "input", "swipe", "540", "1100", "540", "1250", "300")
    time.sleep(1.5)
    toucher("Réserver")
    voir("Garder ta place sur le quai ?")
    capture(SORTIE, "12-question")
    toucher("D'accord")
    toucher("Télécharger les horaires")
    toucher("Télécharger")
    attendre("téléchargé", lambda: subprocess.run(["adb", "shell", "ls /storage/emulated/0/Download/horaires.pdf"], capture_output=True).returncode == 0)
    # Un fichier plus long à venir : la barre de verre montre où il en est, puis une goutte dit qu'il est là. Aucune notification d'Android.
    avant = len(nav("etat")["lointain"])
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-n", "fr.echosystem/.NavigateurActivity", "-d", SITE + "/carte.zip")
    voir("Télécharger ce fichier ?", 30)
    toucher("Télécharger")
    attendre("son avancée se voit", lambda: any(e[0].startswith("10.0.2.2, ") for e in elements()), 15)
    capture(SORTIE, "12b-arrivage")
    assert "com.android.providers.downloads" not in subprocess.run(["adb", "shell", "dumpsys notification --noredact | grep NotificationRecord"], capture_output=True, text=True).stdout
    attendre("la goutte le dit", lambda: any(e[0] == "Téléchargé" for e in elements()), 40)
    capture(SORTIE, "12c-arrive")
    attendre("l'onglet du fichier s'est refermé", lambda: len(nav("etat")["lointain"]) == avant)
    # Le reste du menu
    adb("shell", "am", "start", "-W", "-n", "fr.echosystem/.NavigateurActivity")
    toucher("Menu")
    toucher("Taille du texte")
    toucher("Plus grand")
    voir("110 %")
    capture(SORTIE, "12d-lettres")
    toucher("110 %")
    retour()
    toucher("Menu")
    toucher("Tes favoris")
    time.sleep(4)
    capture(SORTIE, "12e-favoris")
    retour()
    toucher("Ouvrir à part")
    voir("Le tour de l'étang*", 40)
    retour()
    attendre("l'onglet ouvert par la page se referme", lambda: any(e[0] == "Réserver" for e in elements()))

    # Un lien d'une autre appli, une adresse qui n'existe pas, l'historique
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-n", "fr.echosystem/.NavigateurActivity", "-d", "http://10.0.2.2:1/rien")
    voir("Pas de réponse", 40)
    capture(SORTIE, "13-faute")
    toucher("Menu")
    toucher("Historique")
    voir("Aujourd'hui")
    capture(SORTIE, "14-historique")
    retour()
    ouvrir("EchoActivity")
    voir("Navigateur")
    capture(SORTIE, "15-echo")
    for n in ("repli", "ouvre", "ferme", "glisse", "tire", "jette"):
        subprocess.run(f"cd {SORTIE} && ffmpeg -loglevel error -i {n}.mp4 -vf 'fps=30,mpdecimate=hi=1500:lo=600:frac=.02,scale=216:-1,tile=9x4' -fps_mode vfr -frames:v 1 film-{n}.png", shell=True)
    print("TOUT EST BON")
finally:
    subprocess.run(f"adb logcat -d -v time | grep -vE 'InitDefault|uid 2000|main entry|Shutting down|boot image|profiling' | grep -E 'E.AndroidRuntime|Echo |chromium|DEBUG|libc ' | tail -140 > {SORTIE}/logcat.txt", shell=True)
    capture(SORTIE, "fin")
    noyau.kill()
