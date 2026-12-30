"""Trois petits sites inventés, pour essayer Navigateur sans Internet."""
import http.server, io, sys, threading, time, urllib.parse

from PIL import Image, ImageDraw

SITES = {
    "mer": ("La Criée", "#0b4f6c", "#e8f3f7", "🐟", "Les bateaux rentrent à quinze heures", "Le quai se remplit d'un coup : les glacières claquent, les mouettes tournent, et la criée commence avant que le dernier bateau soit amarré."),
    "velo": ("Pignon", "#c4491d", "#fff4ec", "🚲", "Le tour de l'étang en trois heures", "On part de la gare avec le vent dans le dos. La piste longe les parcs à huîtres, puis file droit entre les vignes et l'eau."),
    "nuit": ("Observatoire", "#14152b", "#1b1d3a", "🔭", "Ce soir, Jupiter se lève à l'est", "Sans lune et sans nuages, on distingue ses quatre grandes lunes avec de simples jumelles posées sur un muret."),
}


def page(nom):
    titre, vive, pale, _, phrase, texte = SITES[nom]
    clair = nom == "nuit"
    liens = "".join(f'<a href="/{n}">{s[0]}</a>' for n, s in SITES.items() if n != nom)
    corps = "".join(f"<h2>{t}</h2><div class=image style='--a:{a}deg'></div><p>{texte} {texte}</p>" for t, a in (("Le matin", 160), ("À midi", 40), ("Le soir", 280), ("La nuit", 110)))
    return f"""<!doctype html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><meta name="theme-color" content="{vive}">
<title>{titre}</title><link rel="icon" href="/icone/{nom}.png">
<style>body{{margin:0;background:{pale};color:{'#e9eaff' if clair else '#1c2430'};font:18px/1.6 system-ui}}header{{background:{vive};color:#fff;padding:26px 22px 34px}}header nav{{display:flex;gap:18px;font-size:15px}}
a{{color:inherit}}h1{{font-size:38px;line-height:1.08;margin:34px 0 0;max-width:14ch}}main{{padding:8px 22px 40px;max-width:680px;margin:auto}}.image{{height:210px;border-radius:18px;background:conic-gradient(from var(--a) at 30% 80%,{vive},#ffd08a,{vive},#7fd1d8,{vive})}}
#choix{{position:fixed;left:0;right:0;bottom:0;background:#fff;color:#1c2430;padding:14px 20px;box-shadow:0 -1px 0 #0002;display:flex;align-items:center;gap:14px;font-size:15px}}button,input{{font:inherit;padding:10px 16px;border-radius:10px;border:1px solid #0003;background:#fff;color:#1c2430}}</style>
<header><nav><b>{titre}</b>{liens}</nav><h1>{phrase}</h1></header><main>{corps}
<p><a href="/{nom}" target="_blank">Ouvrir à part</a> · <a href="/horaires.pdf" download>Télécharger les horaires</a> · <button onclick="document.title=confirm('Garder ta place sur le quai ?')?'Place gardée':'Place rendue'">Réserver</button> <input placeholder="Ton prénom"></p></main>
{'<div id=choix><span>Ce site garde ton choix de port.</span><button onclick="this.parentNode.remove()">Compris</button></div>' if nom == 'mer' else ''}"""


def recherche(q):
    """La page de résultats de Google, réduite à ce qui compte : où est sa barre."""
    return f"""<!doctype html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>{q} - Recherche</title><style>body{{font:17px/1.5 system-ui;margin:0}}header{{height:107px;background:#eee}}form{{margin:0 16px;padding:12px 20px;border-radius:24px;background:#fff}}p{{margin:18px 16px}}</style>
<header><b>Logo</b><div id="sfcnt"><form id="tsf" role="search" action="/search"><textarea name="q">{q}</textarea></form></div></header><nav>Tous Images Vidéos</nav>""" + "".join(f"<p><a href='/mer'>Résultat {i} pour {q}</a><br>Une ligne qui en dit un peu plus.</p>" for i in range(1, 12))


def lourde():
    """Comme un site de presse : des images, des programmes qui prennent leur temps, et des bandeaux qui bougent sans arrêt."""
    imgs = "".join(f'<img src="/image/{i}.png" width=96 height=96>' for i in range(60))
    scripts = "".join(f'<script src="/calcul/{i}.js"></script>' for i in range(20))
    pubs = "".join(f"<div class=pub style='animation-delay:-{i * .3}s'></div>" for i in range(6))
    texte = "".join(f"<p>{SITES['mer'][5]}</p>" for _ in range(120))
    return f"""<!doctype html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Page lourde</title>
<style>body{{font:17px/1.5 system-ui;margin:16px}}.pub{{height:70px;margin:8px 0;border-radius:12px;background:linear-gradient(90deg,#f4a259,#5b8e7d,#bc4b51);background-size:300% 100%;animation:va 2s linear infinite alternate}}@keyframes va{{to{{background-position:100% 0}}}}</style>
<h1>Page lourde</h1>{pubs}{imgs}{scripts}{texte}<script>
setInterval(()=>{{const t=performance.now();while(performance.now()-t<6);}},50);
addEventListener('load',()=>setTimeout(()=>{{const t=Math.round(performance.timing.loadEventEnd-performance.timing.navigationStart);document.title='Finie en '+t;fetch('/mesure?ms='+t)}},50))</script>"""


def icone(nom):
    i = Image.new("RGB", (192, 192), SITES[nom][1])
    d = ImageDraw.Draw(i)
    d.ellipse((38, 38, 154, 154), fill="#ffffff")
    d.pieslice((38, 38, 154, 154), {"mer": 0, "velo": 90, "nuit": 200}[nom], {"mer": 180, "velo": 330, "nuit": 420}[nom], fill="#ffb347")
    s = io.BytesIO()
    i.save(s, "PNG")
    return s.getvalue()


class Site(http.server.BaseHTTPRequestHandler):
    mesures = []  # quand une page lourde finit : (l'heure, ce qu'elle a mis)

    def do_GET(self):
        n = self.path.strip("/").split("?")[0]
        if n in SITES:
            c, t = page(n).encode(), "text/html; charset=utf-8"
        elif n.startswith("icone/") and n[6:-4] in SITES:
            c, t = icone(n[6:-4]), "image/png"
        elif n == "ailleurs":  # toute la page est un lien qui ouvre une autre fenêtre
            c, t = b'<!doctype html><title>Ailleurs</title><a href="/velo" target="_blank" style="position:fixed;inset:0;background:#dff">Ouvrir Pignon</a>', "text/html; charset=utf-8"
        elif n == "search":
            c, t = recherche(urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)["q"][0]).encode(), "text/html; charset=utf-8"
        elif n == "regie":  # une page qui charge un programme publicitaire : son titre dit s'il est passé
            c, t = b"<!doctype html><title>Page avec pub</title><script src='https://ad.doubleclick.net/essai.js' onload=\"document.title='Pub vide'\" onerror=\"document.title='Pub demandee'\"></script><p>Une page", "text/html; charset=utf-8"
        elif n == "lourde":
            c, t = lourde().encode(), "text/html; charset=utf-8"
        elif n.startswith("image/"):
            time.sleep(.03)
            c, t = icone(list(SITES)[int(n[6:-4]) % 3]), "image/png"
        elif n.startswith("calcul/"):
            time.sleep(.03)
            c, t = b"(()=>{const t=performance.now();while(performance.now()-t<8);})()", "text/javascript"
        elif n == "mesure":
            Site.mesures.append((time.time(), int(self.path.split("=")[1])))
            c, t = b"ok", "text/plain"
        elif n == "questions":  # elle pose trois questions, et son titre dit ce qu'on a répondu
            c, t = """<!doctype html><title>Questions</title><h1>Questions</h1><script>setTimeout(async () => {
document.title = confirm("Prendre le bateau de 9 h ?") ? "Bateau pris" : "Pas de bateau";
document.title = "Bonjour " + prompt("Quel est ton prénom ?", "Marin");
document.title = "Avis " + await Notification.requestPermission(); }, 900)</script>""".encode(), "text/html; charset=utf-8"
        elif n == "prive":
            if self.headers.get("Authorization") != "Basic bWFyaW46YmxldQ==":  # marin:bleu
                self.send_response(401)
                self.send_header("WWW-Authenticate", 'Basic realm="Port"')
                self.send_header("Content-Length", "0")
                return self.end_headers()
            c, t = b"<!doctype html><title>Prive</title>Entre donc", "text/html; charset=utf-8"
        elif n == "carte.zip":  # quatre secondes à venir
            self.send_response(200)
            self.send_header("Content-Type", "application/zip")
            self.send_header("Content-Length", str(8 << 20))
            self.end_headers()
            for _ in range(16):
                self.wfile.write(b"0" * (1 << 19))
                time.sleep(.25)
            return
        elif n == "horaires.pdf":
            c, t = b"%PDF-1.4\n" + b"0" * 40000, "application/pdf"
        elif n == "lent":
            time.sleep(4)
            c, t = page("mer").encode(), "text/html; charset=utf-8"
        else:
            return self.send_error(404)
        self.send_response(200)
        self.send_header("Content-Type", t)
        self.send_header("Content-Length", str(len(c)))
        if n == "horaires.pdf":
            self.send_header("Content-Disposition", 'attachment; filename="horaires.pdf"')
        self.end_headers()
        self.wfile.write(c)

    def log_message(self, *_): pass


def servir(port=8099):
    s = http.server.ThreadingHTTPServer(("0.0.0.0", port), Site)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    return s


if __name__ == "__main__":
    servir(int(sys.argv[1]) if len(sys.argv) > 1 else 8099)
    threading.Event().wait()
