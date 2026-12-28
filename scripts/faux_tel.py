"""Faux téléphone pour essayer l'interface du PC : noms et messages inventés.

    python scripts/faux_tel.py <code du QR> <fichier>   chaque fois que <fichier> apparaît, un message arrive
"""
import asyncio, base64, io, json, math, os, pathlib, struct, sys, time, wave

import websockets
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from PIL import Image, ImageDraw, ImageFont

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
        5: fil("06 39 98 77 60", ["0639987760"]), 6: fil("Maman", ["0639981203"]), 7: fil("Zoé Laurent", ["0639981208"]), -5: fil("Yanis", ["Yanis"], app="WhatsApp", rep=True)}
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
FICHES = {1: dict(id=1, nom="Inès Martin", prenom="Inès", famille="Martin", entreprise="Lycée Paul-Valéry", poste="", photo="", favori=True, modifiable=True, compte="", anniversaire="2008-05-12", note="",
                  nums=[dict(id=11, valeur="0639981201", etiquette="Mobile", modifiable=True)], mails=[dict(id=12, valeur="ines.martin@example.com", etiquette="Personnel", modifiable=True)], adresses=[])}


def resume(i):
    d = max(MESSAGES[i], key=lambda x: x["date"])
    return dict(id=i, **FILS[i], extrait=d["texte"] or "Document PDF", date=d["date"])


async def main():
    async with websockets.connect("ws://127.0.0.1:47800/lien", max_size=None) as ws:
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

        def repondre(q, a):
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
                return [dict(id=i, nom=n, nums=x, photo=p, favori=False) for i, n, x, p in [(1, "Inès Martin", ["0639981201"], ""), (2, "Lucas Bernard", ["0639981202"], "c2"), (8, "Mamie", ["0465712208"], ""), (9, "Maxime", ["0639985112", "0465000001"], "")]]
            if q == "chercher":
                return [dict(x, fil=i) for i, l in MESSAGES.items() for x in l if a["q"].lower() in x["texte"].lower()][:20]
            if q == "fiche":
                return FICHES[1] if a.get("num", "").endswith("981201") else dict(id=0)
            if q == "enregistrer":
                f = FICHES[1]
                f.update({k: a[k] for k in ("prenom", "famille", "entreprise", "note")}, nom=f"{a['prenom']} {a['famille']}".strip())
                f["nums"] = [dict(id=x["id"] or 90 + i, valeur=x["valeur"], etiquette="Mobile", modifiable=True) for i, x in enumerate(a["nums"])]
                return f
            if q == "lu":
                FILS[a["fil"]]["nonlus"] = 0
                return True
            if q == "appeler":
                print("APPEL", a["num"], flush=True)
                return True
            raise KeyError(q)

        async def traiter(p):
            q, a = p["m"], p.get("p") or {}
            if q != "envoyer":
                await envoyer({"id": p["id"], "r": repondre(q, a)})
                return await envoyer({"ev": "change"}) if q == "apparence" else None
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
                os.remove(POUSSE)
                MESSAGES[6].append(dict(m(f"s{time.time_ns()}", "recu", 0, "Tu passes prendre le pain ?"), date=maintenant()))
                FILS[6]["nonlus"] = 1
                await envoyer({"ev": "recu", "p": {"fil": 6, "nom": "Maman", "texte": "Tu passes prendre le pain ?"}})
                await envoyer({"ev": "change"})

        await envoyer({"ev": "bonjour", "p": {"nom": "Xiaomi 14T"}})
        print("PC", await recevoir(), flush=True)
        asyncio.create_task(pousser())
        while True:
            asyncio.create_task(traiter(await recevoir()))


asyncio.run(main())
