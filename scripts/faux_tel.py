"""Faux téléphone pour essayer l'interface du PC : noms et messages inventés.

    python scripts/faux_tel.py <code du QR> <fichier>   chaque fois que <fichier> apparaît, un message arrive, ou un appel s'il contient « appel »
"""
import asyncio, base64, io, json, math, os, pathlib, struct, sys, time, wave

import websockets
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from PIL import Image, ImageDraw, ImageFont

import faux_fichiers

CODE = json.loads(base64.urlsafe_b64decode(sys.argv[1][6:] + "=="))
POUSSE = sys.argv[2]
H, J = 3600e3, 24 * 3600e3
maintenant = lambda: int(time.time() * 1000)
T0 = maintenant()


def image(l, h, haut, bas):
    im = Image.linear_gradient("L").resize((l, h))
    im = Image.composite(Image.new("RGB", (l, h), bas), Image.new("RGB", (l, h), haut), im)
    d = ImageDraw.Draw(im)
    d.ellipse((l * .62, h * .14, l * .8, h * .14 + l * .18), fill="white")
    b = io.BytesIO()
    im.save(b, "JPEG", quality=90)
    return b.getvalue()


def vocal(secondes):
    b = io.BytesIO()
    with wave.open(b, "wb") as w:
        w.setparams((1, 2, 8000, 0, "NONE", ""))
        w.writeframes(b"".join(struct.pack("<h", int(14000 * math.sin(1200 * t) * abs(math.sin(5.1 * t)) * (.25 + .75 * abs(math.sin(.9 * t))))) for t in (i / 8000 for i in range(8000 * secondes))))
    return b.getvalue()


ICI = pathlib.Path(__file__).parent.parent
ESSAIS = ICI / "android/app/src/essai/assets"


def feuille(n):
    im = Image.new("RGB", (1190, 1684), "white")
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((100, 160, 1090, 380), 44, fill="#0B63E5")
    d.text((156, 225), ("Sortie au musée", "Le trajet", "Le questionnaire")[n], "white", ImageFont.truetype(ICI / "pc/fonte/titre.ttf", 68))
    for i in range(6 - n):
        d.text((120, 470 + i * 64), ("Rendez-vous à 8 h 15 devant le lycée.", "Retour prévu vers 17 h 30.", "À prévoir :", "un pique-nique", "un carnet et un stylo", "la carte de lycéen")[i], "#12151B", ImageFont.truetype(ICI / "pc/fonte/texte.ttf", 34))
    b = io.BytesIO()
    im.save(b, "JPEG", quality=90)
    return b.getvalue()


PIECES = {"p7": ("image/jpeg", image(1280, 860, (45, 123, 216), (255, 199, 154))), "p8": ("application/pdf", b"%PDF-1.4 essai"), "c2": ("image/jpeg", image(400, 400, (255, 179, 107), (224, 86, 122)))}
PIECES["C2"] = PIECES["c2"]
PIECES.update({f"p8#{n}": ("image/jpeg", feuille(n)) for n in range(3)}, p20=("video/mp4", (ESSAIS / "vue.mp4").read_bytes()), p21=("audio/wav", vocal(9)))


def m(cle, sens, age, texte, pieces=(), de=""):
    return dict(cle=cle, sens=sens, date=int(T0 - age), texte=texte, pieces=list(pieces), de=de)


def fil(nom, nums, nonlus=0, photo="", app="", rep=False):
    return dict(nom=nom, nums=nums, nonlus=nonlus, photo=photo, app=app, rep=rep, couleur=0, fond="")


FILS = {1: fil("Inès Martin", ["0639981201"], 1), 2: fil("Lucas Bernard", ["0639981202"], photo="c2"), 3: fil("Chronopost", ["Chronopost"], 1), 4: fil("Hugo, Léa, Sam", ["0639981207", "0639981210", "0639981214"]),
        5: fil("06 39 98 77 60", ["0639987760"]), 6: fil("Maman", ["0639981203"]), 7: fil("Zoé Laurent", ["0639981208"]), -5: fil("Yanis", ["Yanis"], app="Instagram", rep=True)}
VUE = dict(id="p7", type="image/jpeg", nom="vue.jpg", l=1280, h=860)
MESSAGES = {
    1: [m("s1", "recu", 3.2 * H, "Tu viens au ciné samedi ?"), m("s2", "envoye", 3.1 * H, "Oui ! C'est à quelle heure ?"), m("s3", "recu", 3.05 * H, "20 h 15, on se retrouve devant"), m("s4", "recu", 3.04 * H, "Et prends les billets ici : https://example.com/seance"),
        m("s5", "envoye", 3 * H, "Parfait, à samedi"), m("s6", "envoye", 2.99 * H, "😄"), m("m1", "recu", .4 * H, "Regarde la vue", [VUE]), m("s7", "echec", .3 * H, "Trop beau"), m("m2", "recu", .02 * H, "", [dict(id="p8", type="application/pdf", nom="programme.pdf", l=0, h=0)])],
    2: [m("s8", "recu", 2 * J, "Tu rentres à quelle heure ?"), m("s9", "envoye", 2 * J - 6e5, "Vers 19 h")],
    3: [m("s10", "recu", 7 * H, "Votre colis sera livré demain entre 9 h et 12 h.")],
    4: [m("m3", "recu", 3 * J, "Ciné samedi ?", de="Hugo"), m("m4", "recu", 3 * J - 6e4, "Je suis partante", de="Léa")],
    5: [m(f"s{100 + i}", "recu" if i % 3 else "envoye", 20 * J - i * H, f"Message numéro {i}") for i in range(130)],
    6: [m("s11", "recu", 9 * H, "N'oublie pas le pain en rentrant")],
    7: [m("s12", "envoye", 6 * J, "Ok ça marche"), m("m5", "recu", 5 * J, "", [dict(id="p21", type="audio/amr", nom="vocal.amr", l=0, h=0)]), m("m6", "envoye", 5 * J - 1e5, "", [dict(id="p21", type="audio/amr", nom="vocal.amr", l=0, h=0)]),
        m("m7", "recu", 5 * J - 2e5, "La liste", [dict(id="p22", type="text/x-log", nom="liste.txt", l=0, h=0)]), m("m8", "recu", 5 * J - 3e5, "", [dict(id="p20", type="video/mp4", nom="vue.mp4", l=540, h=960)])],
    -5: [m("r1", "recu", 5 * H, "On joue ce soir ?")],
}


def personne(i, nom, nums, photo="", favori=False, **k):
    prenom, _, famille = nom.partition(" ")
    return dict(dict(id=i, nom=nom, prenom=prenom, famille=famille, entreprise="", poste="", photo=photo, favori=favori, modifiable=True, compte="", anniversaire="", note="", mails=[], adresses=[],
                     nums=[dict(id=i * 10 + n, valeur=v, etiquette=("Mobile", "Domicile")[n], modifiable=True) for n, v in enumerate(nums)]), **k)


FICHES = {p["id"]: p for p in [
    personne(1, "Inès Martin", ["0639981201"], favori=True, entreprise="Lycée Paul-Valéry", anniversaire="2008-05-12", mails=[dict(id=12, valeur="ines.martin@example.com", etiquette="Personnel", modifiable=True)]),
    personne(2, "Lucas Bernard", ["0639981202"], "c2", True), personne(3, "Maman", ["0639981203", "0465000011"], favori=True), personne(8, "Mamie", ["0465712208"]), personne(9, "Maxime", ["0639985112", "0465000001"]),
    personne(10, "Yanis Petit", ["0639981205"]), personne(11, "Chloé Robert", ["0639981206"]), personne(12, "Hugo Durand", ["0639981207"]), personne(13, "Zoé Laurent", ["0639981208"]), personne(14, "Adam Faure", ["0639981209"]),
    personne(15, "Léa Moreau", ["0639981210"]), personne(16, "Nathan Girard", ["0639981211"]), personne(17, "Sarah Benali", ["0639981212"]), personne(18, "Élodie Blanc", ["0639981215"]), personne(19, "Tom Rousseau", ["0639981213"], modifiable=False)]}
JOURNAL = [dict(id=100 + i, num=n, type=t, date=int(T0 - a), duree=d, nombre=k) for i, (n, t, a, d, k) in enumerate([
    ("0639981203", 3, .6 * H, 0, 2), ("0639981201", 2, 2.2 * H, 312, 1), ("0467000000", 1, 5 * H, 45, 1), ("", 3, 7 * H, 0, 1), ("0639981202", 1, 1.1 * J, 1260, 1), ("0639981205", 2, 1.3 * J, 0, 1),
    ("0639981203", 1, 2 * J, 4020, 3), ("0465712208", 2, 4 * J, 1920, 1), ("0639981208", 5, 9 * J, 0, 1)])]
CASQUE = dict(ici=["80C3BA489310"], joue=False, noms={"A4C6F0112233": "Galaxy Buds4 Pro", "80C3BA489310": "ACCENTUM", "001122334455": "JBL T460BT"})
APPELS = dict(defaut=True, pc=False, muet=False, hautparleur=False, liste=[])


def qui(num):
    return next((p for p in FICHES.values() if any(x["valeur"][-9:] == num[-9:] for x in p["nums"])), None) if num else None


def resume(i):
    d = max(MESSAGES[i], key=lambda x: x["date"])
    return dict(id=i, **FILS[i], extrait=d["texte"] or "Document PDF", date=d["date"])


async def main():
    async with websockets.connect(f"ws://127.0.0.1:{sys.argv[3] if len(sys.argv) > 3 else 47800}/lien", max_size=None) as ws:
        n = os.urandom(16)
        await ws.send(json.dumps({"id": CODE["i"], "n": base64.b64encode(n).decode()}))
        r = json.loads(await ws.recv())
        cles = HKDF(hashes.SHA256(), 64, n + base64.b64decode(r["n"]), b"echo-system v1").derive(base64.b64decode(CODE["k"]))
        sortie, entree = AESGCM(cles[:32]), AESGCM(cles[32:])
        compteurs = [0, 0]

        async def envoyer(o):
            c = compteurs[0]
            compteurs[0] += 1
            await ws.send(sortie.encrypt(c.to_bytes(12, "big"), json.dumps(o).encode(), None))

        async def recevoir():
            b = await ws.recv()
            c = compteurs[1]
            compteurs[1] += 1
            return json.loads(entree.decrypt(c.to_bytes(12, "big"), b, None))

        def sonner(num, etat):
            p = qui(num) or dict(nom=num, photo="")
            APPELS["liste"].append(dict(etat=etat, nom=p["nom"], num=num, photo=p["photo"], debut=0))

        def appels():
            return dict(APPELS, liste=[dict(x, depuis=int((time.time() - x["debut"]) * 1000) if x["debut"] else 0) for x in APPELS["liste"]])

        async def decrocher():
            await envoyer({"ev": "appels", "p": appels()})
            await asyncio.sleep(2)
            if APPELS["liste"]:
                APPELS["liste"][0].update(etat="actif", debut=time.time())
                await envoyer({"ev": "appels", "p": appels()})

        def repondre(q, a):
            if q in ("transfert", "reponse"):
                return True
            if q == "nav":
                if a.get("ouvrir"):
                    print("page reçue :", a["ouvrir"]["url"], flush=True)
                return dict(favoris=[], onglets=[dict(url="http://localhost:8099/velo", titre="Pignon")])
            if q.startswith("fichiers."):
                return faux_fichiers.repondre(q[9:], a)
            if q == "fils":
                return sorted((resume(i) for i in FILS), key=lambda f: -f["date"])
            if q == "messages":
                l = [x for x in sorted(MESSAGES[a["fil"]], key=lambda x: -x["date"]) if not a["avant"] or x["date"] <= a["avant"]]
                return dict(liste=l[:50], suite=len(l) >= 50)
            if q == "image":
                t, b = PIECES[a["id"]]
                return dict(type=t, b=base64.b64encode(b).decode())
            if q == "feuilles":
                return [[595, 842]] * 3
            if q == "texte":
                return (ESSAIS / "liste.txt").read_text()
            if q == "apparence":
                if a.get("b"):
                    PIECES["f1.1"] = ("image/jpeg", base64.b64decode(a["b"]))
                    a["fond"] = "photo:f1.1"
                FILS[a["fil"]].update(couleur=a["couleur"], fond=a["fond"])
                return True
            if q == "contacts":
                simple = lambda s: s.lower().replace("é", "e")
                return [dict(id=p["id"], nom=p["nom"], nums=[x["valeur"] for x in p["nums"]], photo=p["photo"], favori=p["favori"]) for p in sorted(FICHES.values(), key=lambda p: simple(p["nom"]))]
            if q == "chercher":
                return [dict(x, fil=i) for i, l in MESSAGES.items() for x in l if a["q"].lower() in x["texte"].lower()][:20]
            if q == "fiche":
                return FICHES.get(a.get("id")) or qui(a.get("num")) or dict(id=0)
            if q == "favori":
                FICHES[a["id"]]["favori"] = a["oui"]
                return True
            if q == "supprimer":
                del FICHES[a["id"]]
                return True
            if q == "journal":
                return [dict(x, nom=(qui(x["num"]) or {}).get("nom", ""), photo=(qui(x["num"]) or {}).get("photo", "")) for x in JOURNAL]
            if q == "enregistrer":
                f = FICHES.setdefault(a["id"] or max(FICHES) + 1, personne(a["id"] or max(FICHES) + 1, "", []))
                f.update({k: a[k] for k in ("prenom", "famille", "entreprise", "note")}, nom=f"{a['prenom']} {a['famille']}".strip())
                f["nums"] = [dict(id=x["id"] or 90 + i, valeur=x["valeur"], etiquette="Mobile", modifiable=True) for i, x in enumerate(a["nums"])]
                f["mails"], f["adresses"] = ([dict(id=x["id"] or 70 + i, valeur=x["valeur"], etiquette="Personnel", modifiable=True) for i, x in enumerate(a[k])] for k in ("mails", "adresses"))
                return f
            if q in ("appels", "repondre", "raccrocher", "reprendre", "micro", "hautparleur", "touche"):
                if q == "repondre":
                    APPELS["liste"][0].update(etat="actif", debut=time.time())
                    APPELS["pc"] = True
                elif q == "reprendre":
                    APPELS["pc"] = False
                elif q == "raccrocher":
                    APPELS["liste"].clear()
                    APPELS.update(muet=False, hautparleur=False)
                elif q == "micro":
                    APPELS["muet"] = a["coupe"]
                elif q == "hautparleur":
                    APPELS["hautparleur"] = a["oui"]
                elif q == "touche":
                    print("TOUCHE", a["t"], flush=True)
                return appels()
            if q == "lu":
                FILS[a["fil"]]["nonlus"] = 0
                return True
            if q == "casque":
                print("CASQUE", a, flush=True)
                if a["faire"].split("-")[0] in ("lacher", "ecarter", "prendre"):
                    CASQUE["ici"] = [a["adresse"]] * (a["faire"] == "prendre") + [c for c in CASQUE["ici"] if c != a["adresse"]]
                    asyncio.create_task(envoyer({"ev": "casque", "p": CASQUE}))
                return True
            if q == "position":
                return {"lon": 13.3779, "lat": 52.5163, "precision": 12}
            if q == "carte":
                print("CARTE", a, flush=True)
                return True
            if q == "effacer":
                print("EFFACE", a["fil"], a["partout"], flush=True)
                del FILS[a["fil"]]
                return True
            if q == "appeler":
                print("APPEL", a["num"], flush=True)
                APPELS["pc"] = True
                sonner(a["num"], "appelle")
                asyncio.create_task(decrocher())
                return True
            raise KeyError(q)

        async def traiter(p):
            q, a = p["m"], p.get("p") or {}
            if q != "envoyer":
                await envoyer({"id": p["id"], "r": repondre(q, a)})
                if q in ("apparence", "favori", "supprimer", "enregistrer", "effacer"):
                    await envoyer({"ev": "change"})
                if q in ("repondre", "raccrocher", "reprendre", "micro", "hautparleur"):
                    await envoyer({"ev": "appels", "p": appels()})
                return
            await asyncio.sleep(1)
            if "rate" in a["texte"]:
                return await envoyer({"id": p["id"], "e": "Pas de réseau mobile."})
            i = next((i for i, f in FILS.items() if [x[-9:] for x in f["nums"]] == [x[-9:] for x in a["a"]]), None)
            if i is None:
                i = max(FILS) + 1
                FILS[i] = fil(a["a"][0], a["a"])
                MESSAGES[i] = []
            pieces = []
            for x in a.get("pieces", []):
                k = f"p{len(PIECES) + 100}"
                PIECES[k] = (x["type"], base64.b64decode(x["b"]))
                l, h = Image.open(io.BytesIO(PIECES[k][1])).size if x["type"].startswith("image/") else (0, 0)
                pieces.append(dict(id=k, type=x["type"], nom=x["nom"], l=l, h=h))
            MESSAGES[i].append(dict(m(f"x{time.time_ns()}", "envoye", 0, a["texte"], pieces), date=maintenant()))
            await envoyer({"id": p["id"], "r": True})
            await envoyer({"ev": "change"})

        async def pousser():
            while True:
                while not os.path.exists(POUSSE):
                    await asyncio.sleep(.2)
                await asyncio.sleep(.1)  # le temps qu'il soit écrit
                quoi = open(POUSSE).read()
                os.remove(POUSSE)
                if quoi == "appel":
                    sonner("0639981203", "sonne")
                    APPELS["pc"] = False
                    await envoyer({"ev": "appels", "p": appels()})
                    continue
                if quoi == "musique":  # elle démarre sur le téléphone
                    await envoyer({"ev": "casque", "p": dict(CASQUE, joue=True)})
                    continue
                if quoi == "ailleurs":  # l'appel se mène sur le téléphone
                    APPELS["liste"] or sonner("0639981203", "actif")
                    APPELS["liste"][0].update(etat="actif", debut=time.time())
                    APPELS["pc"] = False
                    await envoyer({"ev": "appels", "p": appels()})
                    continue
                MESSAGES[6].append(dict(m(f"s{time.time_ns()}", "recu", 0, "Tu passes prendre le pain ?"), date=maintenant()))
                FILS[6]["nonlus"] = 1
                await envoyer({"ev": "recu", "p": {"fil": 6, "nom": "Maman", "texte": "Tu passes prendre le pain ?"}})
                await envoyer({"ev": "change"})

        await envoyer({"ev": "bonjour", "p": {"nom": "Xiaomi 14T"}})
        print("PC", await recevoir(), flush=True)
        await envoyer({"ev": "casque", "p": CASQUE})
        asyncio.create_task(pousser())
        while True:
            asyncio.create_task(traiter(await recevoir()))


asyncio.run(main())
