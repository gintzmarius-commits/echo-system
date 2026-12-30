"""Fichiers et Galerie : un vrai Android (émulateur) et le noyau du PC, chacun avec ses fichiers."""
import os, pathlib, shutil, subprocess, sys, time, urllib.parse, urllib.request

from android import Film, adb, capture, ecrire, elements, fluidite, ouvrir, retour, toucher, voir
from pc import URL, api, attendre, jeton
from photos import remplir

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)
PC = pathlib.Path("/tmp/pc-essai")
MEMOIRE = "/storage/emulated/0"


def preparer_pc():
    shutil.rmtree(PC, ignore_errors=True)
    for d in "Bureau Documents Images Musique Téléchargements Vidéos".split():
        (PC / d).mkdir(parents=True)
    remplir(PC / "Images" / "Été 2026", 9, 500, pas=40 * 3600)
    (PC / "Documents" / "Révisions.txt").write_text("La mer, les canaux et le port de Sète.\n" * 40)


def fichiers(ou, m, **p):
    r = api(f"fichiers/{ou}/{m}", p)
    return r


def ok(r):
    if isinstance(r, dict) and "erreur" in r:
        raise SystemExit(f"ÉCHEC : {r['erreur']}")
    return r


def lire(ou, chemin, morceau=None):
    q = urllib.request.Request(f"{URL}/api/fichier/{ou}?chemin=" + urllib.parse.quote(chemin), headers={"Cookie": "echo=" + jeton(), **({"Range": morceau} if morceau else {})})
    r = urllib.request.urlopen(q, timeout=60)
    return r.status, r.headers, r.read()


def sur_tel(chemin):
    return subprocess.run(["adb", "shell", f"ls '{chemin}'"], capture_output=True).returncode == 0


def pousser(f, dossier):
    for i in range(6):  # juste après le démarrage, la mémoire du téléphone refuse parfois
        if subprocess.run(["adb", "push", "-a", str(f), f"{MEMOIRE}/{dossier}/"], capture_output=True).returncode == 0:
            return
        time.sleep(4)
    raise SystemExit(f"ÉCHEC : {f} n'est pas arrivé")


preparer_pc()
noyau = subprocess.Popen([os.path.abspath("pc/echo-system"), "--noyau"], env=dict(os.environ, ECHO_BT="0.0.0.0:47810", ECHO_FICHIERS=str(PC)))
try:
    attendre("le noyau répond", lambda: api("etat")["pc"])
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    tel = pathlib.Path("/tmp/tel-essai")
    remplir(tel, 40, 0)
    (tel / "notes.txt").write_text("Pain, lait, oranges.\n")
    (tel / "film.bin").write_bytes(os.urandom(3 << 20))
    adb("shell", f"mkdir -p {MEMOIRE}/DCIM/Camera {MEMOIRE}/Download {MEMOIRE}/Pictures/Screenshots {MEMOIRE}/Documents")
    for f in tel.iterdir():
        pousser(f, "DCIM/Camera" if f.suffix in (".jpg", ".mp4") else "Download")
    remplir("/tmp/tel-captures", 5, 900, pas=50 * 3600)
    for f in pathlib.Path("/tmp/tel-captures").glob("*.jpg"):
        pousser(f, "Pictures/Screenshots")
    adb("shell", "content", "call", "--uri", "content://media", "--method", "scan_volume", "--arg", "external_primary")
    adb("install", sys.argv[1])
    for p in "READ_SMS SEND_SMS READ_CONTACTS WRITE_CONTACTS POST_NOTIFICATIONS".split():
        adb("shell", "pm", "grant", "fr.echosystem", f"android.permission.{p}")
    code = api("associer", {})["code"]
    ouvrir("EssaiActivity", "--es", "code", code)
    attendre("téléphone relié", lambda: api("etat")["connecte"])

    # Rien sans autorisation, et on dit quoi faire.
    r = fichiers("tel", "racines")
    assert "autorise" in r.get("erreur", ""), r
    ouvrir("FichiersActivity")
    voir("Autoriser")
    capture(SORTIE, "1-autoriser")
    adb("shell", "appops", "set", "--uid", "fr.echosystem", "MANAGE_EXTERNAL_STORAGE", "allow")
    time.sleep(1)
    ouvrir("EssaiActivity", "--es", "code", code)
    attendre("fichiers accessibles", lambda: "lieux" in fichiers("tel", "racines"))
    r = fichiers("tel", "racines")
    print(r)
    assert r["total"] > r["libre"] > 0 and {"telephone", "images", "telechargements"} <= {x["genre"] for x in r["lieux"]}, r

    # ---- Depuis le PC
    l = ok(fichiers("tel", "lister", chemin=f"{MEMOIRE}/DCIM/Camera"))
    assert len(l) == 41, [e["nom"] for e in l]
    ok(fichiers("tel", "creer", dossier=MEMOIRE + "/Documents", nom="Vacances"))
    c = ok(fichiers("tel", "renommer", chemin=f"{MEMOIRE}/Documents/Vacances", nom="Été à Sète"))
    ok(fichiers("tel", "deplacer", chemins=[f"{MEMOIRE}/Download/notes.txt"], dossier=c, garder=True))
    assert [e["nom"] for e in ok(fichiers("tel", "lister", chemin=c))] == ["notes.txt"]
    s, h, b = lire("tel", c + "/notes.txt")
    assert b == b"Pain, lait, oranges.\n" and h["Content-Type"] == "application/octet-stream", (h, b)
    s, h, b = lire("tel", f"{MEMOIRE}/DCIM/Camera/VID_vagues.mp4", "bytes=100-199")
    assert s == 206 and len(b) == 100 and h["Content-Type"] == "video/mp4", (s, h)
    ok(fichiers("tel", "supprimer", chemins=[c]))
    assert not sur_tel(c) and "erreur" in fichiers("tel", "lister", chemin="/data/data/fr.echosystem"), "corbeille ou dossier interdit"
    print("ok : créer, renommer, copier, lire, supprimer depuis le PC")
    r = attendre("la recherche du PC trouve sur le téléphone", lambda: ok(fichiers("tel", "chercher", chemin=MEMOIRE, q="film")))
    assert r[0]["nom"] == "film.bin", r
    g = attendre("la galerie du téléphone sur le PC", lambda: [e for e in ok(fichiers("tel", "galerie", de=0, n=400))])
    assert len(g) == 46 and g == sorted(g, key=lambda e: -e["date"]) and any(e.get("duree", 0) > 4000 for e in g), (len(g), g[:2])
    t = time.time()
    for e in g[:20]:
        q = urllib.request.Request(f"{URL}/api/vignette/tel?cote=320&chemin=" + urllib.parse.quote(e["chemin"]), headers={"Cookie": "echo=" + jeton()})
        assert len(urllib.request.urlopen(q).read()) > 2000
    print(f"vingt vignettes en {time.time() - t:.1f} s")
    t = time.time()
    a = ok(api("transferer", {"de": "tel", "vers": "pc", "chemins": [f"{MEMOIRE}/Download/film.bin", f"{MEMOIRE}/Pictures/Screenshots"]}))
    assert (PC / "Téléchargements/film.bin").read_bytes() == (tel / "film.bin").read_bytes() and len(list((PC / "Téléchargements/Screenshots").iterdir())) == 5, a
    print(f"ok : du téléphone au PC, {a['total'] / 1e6:.1f} Mo en {time.time() - t:.1f} s")
    a = ok(api("transferer", {"de": "pc", "vers": "tel", "chemins": [str(PC / "Images/Été 2026")], "dossier": MEMOIRE + "/Pictures"}))
    attendre("les photos du PC arrivent dans la galerie du téléphone", lambda: len(ok(fichiers("tel", "galerie", de=0, n=400))) == 56)

    # ---- Sur le téléphone
    api("ouvert", False)
    ouvrir("FichiersActivity")
    voir("Récents")
    voir("Fermé pour l'instant")
    capture(SORTIE, "2-accueil")
    api("ouvert", True)
    adb("shell", "input", "keyevent", "HOME")
    ouvrir("FichiersActivity")
    attendre("la place du PC", lambda: any("118 Go libres" in e[0] or "127 Go libres" in e[0] for e in elements()), 20)
    with Film(SORTIE, "eau"):
        capture(SORTIE, "3-accueil-pc")
        toucher("Téléchargements")
        time.sleep(1)
    voir("film.bin")
    capture(SORTIE, "4-dossier")
    toucher("film.bin", tenir=True)
    voir("1 choisi")
    capture(SORTIE, "5-choisi")
    (PC / "Téléchargements/film.bin").unlink()
    toucher("Vers le PC")
    attendre("envoyé depuis le téléphone", lambda: (PC / "Téléchargements/film.bin").stat().st_size == 3 << 20)
    # déplacer, d'un appareil à l'autre
    toucher("notes.txt", tenir=True)
    toucher("Déplacer")
    voir("Poser ici*")
    retour()
    x = next(e for e in elements() if "Go libres" in e[0] and e[1] > 540)
    adb("shell", "input", "tap", str(x[1]), str(x[2]))
    toucher("Documents")
    voir("Révisions.txt")
    capture(SORTIE, "6-pc")
    toucher("Poser ici*")
    attendre("déplacé sur le PC", lambda: (PC / "Documents/notes.txt").read_text() == "Pain, lait, oranges.\n" and not sur_tel(f"{MEMOIRE}/Download/notes.txt"))
    toucher("Révisions.txt")
    voir("La mer, les canaux*")
    capture(SORTIE, "7-texte-du-pc")
    retour()
    retour()
    retour()
    toucher("Corbeille")
    voir("Été à Sète")
    capture(SORTIE, "8-corbeille")
    toucher("Été à Sète")
    toucher("Remettre à sa place")
    attendre("remis à sa place", lambda: sur_tel(f"{MEMOIRE}/Documents/Été à Sète/notes.txt"))

    ouvrir("GalerieActivity")
    voir("Galerie")
    attendre("les photos sont là", lambda: sum(e[0].startswith("Photo, ") for e in elements()) > 8, 20)
    capture(SORTIE, "9-galerie")
    print("fluidité, galerie :", fluidite(lambda: [adb("shell", "input", "swipe", "540", "1800", "540", "500", "180") for _ in range(3)]))
    capture(SORTIE, "10-galerie-bas")
    ouvrir("GalerieActivity")
    p = next(e for e in elements() if e[0].startswith("Photo, ") and 900 < e[2] < 1600)
    with Film(SORTIE, "photo"):
        adb("shell", "input", "tap", str(p[1]), str(p[2]))
        time.sleep(2)
        adb("shell", "input", "swipe", "900", "1100", "150", "1100", "160")
        time.sleep(1.5)
        adb("shell", "input", "swipe", "900", "1100", "150", "1100", "160")
        time.sleep(1.5)
    capture(SORTIE, "11-photo")
    voir("Envoyer sur le PC")
    retour()
    toucher("Albums")
    voir("Appareil photo")
    voir("Captures d'écran")
    capture(SORTIE, "12-albums")
    toucher("Appareil photo")
    time.sleep(2)
    capture(SORTIE, "13-album")
    retour()
    toucher("Photos")
    toucher("Voir les photos du PC")
    voir("Sur ton PC")
    attendre("les photos du PC sur le téléphone", lambda: sum(e[0].startswith(("Photo, ", "Vidéo, ")) for e in elements()) > 3, 30)
    capture(SORTIE, "14-galerie-pc")
    ouvrir("EchoActivity")
    voir("Fichiers")
    capture(SORTIE, "15-echo")
    for n in ("eau", "photo"):
        subprocess.run(f"cd {SORTIE} && ffmpeg -loglevel error -i {n}.mp4 -vf 'fps=10,scale=216:-1,tile=9x5' -frames:v 1 film-{n}.png", shell=True)
    print("TOUT EST BON")
finally:
    subprocess.run(f"adb logcat -d -v time | grep -E 'AndroidRuntime|Echo ' | tail -60 > {SORTIE}/logcat.txt", shell=True)
    capture(SORTIE, "fin")
    noyau.kill()
