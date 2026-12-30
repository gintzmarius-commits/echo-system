"""Joue les quatre services de la carte pour les essais automatiques, sans rien demander aux vrais : les carreaux, la recherche, les itinéraires et les fiches des lieux.
Le centre de Berlin vient des données d'essai de VersaTiles (© les contributeurs d'OpenStreetMap, ODbL), les lettres de Noto Sans (OFL)."""
import gzip, http.server, json, math, pathlib, struct, sys, urllib.parse, zipfile, zlib

CARTE = zipfile.ZipFile(pathlib.Path(__file__).parent / "carte" / "berlin.zip")
STYLE = (pathlib.Path(__file__).parent.parent / "pc/ui/carte/jour.json").read_text("utf-8")
LIEUX = [  # nom, clé, valeur, rue, numéro, longitude, latitude, renseignements
    ("Porte de Brandebourg", "tourism", "attraction", "Pariser Platz", "", 13.37772, 52.51628, {"website": "https://www.berlin.de"}),
    ("Café Einstein", "amenity", "cafe", "Unter den Linden", "42", 13.38690, 52.51705, {"opening_hours": "Mo-Fr 08:00-22:00; Sa,Su 10:00-22:00", "phone": "+49 30 2043632", "website": "https://einstein-udl.com"}),
    ("Pharmacie Dorotheen", "amenity", "pharmacy", "Friedrichstraße", "154", 13.38903, 52.51800, {"opening_hours": "24/7", "phone": "+49 30 123456"}),
    ("Restaurant Nante-Eck", "amenity", "restaurant", "Unter den Linden", "35", 13.38830, 52.51666, {"opening_hours": "Mo-Su 09:00-23:00", "cuisine": "german"}),
    ("Staatsoper", "amenity", "theatre", "Unter den Linden", "7", 13.39470, 52.51672, {}),
    ("Alexanderplatz", "place", "square", "", "", 13.41320, 52.52190, {}),
    ("Fernsehturm", "tourism", "attraction", "Panoramastraße", "1A", 13.40945, 52.52082, {"opening_hours": "Mo-Su 10:00-23:00"}),
]
ROUTE = [(13.37790, 52.51630, "Pariser Platz"), (13.38050, 52.51660, "Unter den Linden"), (13.38880, 52.51704, "Unter den Linden"), (13.39640, 52.51772, "Unter den Linden"),
         (13.40100, 52.51850, "Karl-Liebknecht-Straße"), (13.40530, 52.52000, "Karl-Liebknecht-Straße"), (13.40980, 52.52150, "Karl-Liebknecht-Straße"), (13.41100, 52.52230, "Dircksenstraße"), (13.41320, 52.52190, "Alexanderplatz")]


def metres(a, b):
    k = math.cos(math.radians(a[1]))
    return math.hypot((a[0] - b[0]) * k, a[1] - b[1]) * 111_195


def trace(points):
    """Le format compact des tracés de Valhalla : des différences, à six décimales."""
    s, avant = "", (0, 0)
    for lon, lat, *_ in points:
        ici = (round(lat * 1e6), round(lon * 1e6))
        for v in (ici[0] - avant[0], ici[1] - avant[1]):
            v = ~(v << 1) if v < 0 else v << 1
            while v >= 32:
                s += chr((32 | v & 31) + 63)
                v >>= 5
            s += chr(v + 63)
        avant = ici
    return s


def lieu(l, n):
    p = {"osm_type": "N", "osm_id": 1000 + n, "osm_key": l[1], "osm_value": l[2], "type": "other", "name": l[0], "city": "Berlin", "postcode": "10117", "country": "Allemagne", "countrycode": "DE"}
    if l[3]:
        p["street"] = l[3]
    if l[4]:
        p["housenumber"] = l[4]
    return {"type": "Feature", "properties": p, "geometry": {"type": "Point", "coordinates": [l[5], l[6]]}}


def chercher(q):
    mot, tag = q.get("q", [""])[0].lower(), q.get("osm_tag", [""])[0]
    ou = (float(q["lon"][0]), float(q["lat"][0])) if "lon" in q else (13.39, 52.517)
    l = [(metres(ou, (x[5], x[6])), n, x) for n, x in enumerate(LIEUX) if mot in x[0].lower() and (not tag or tag == f"{x[1]}:{x[2]}")]
    return {"type": "FeatureCollection", "features": [lieu(x, n) for _, n, x in sorted(l, key=lambda t: t[0])[:int(q.get("limit", ["10"])[0])]]}


def itineraire(d):
    a, b = d["locations"][0], d["locations"][-1]
    vite = {"auto": 7.0, "bicycle": 4.4, "pedestrian": 1.35}[d["costing"]]
    pts = [(a["lon"], a["lat"], "Pariser Platz")] + [p for p in ROUTE[1:-1] if p[0] < b["lon"]] + [(b["lon"], b["lat"], "")]
    long = [metres(x, y) for x, y in zip(pts, pts[1:])] + [0]
    etapes, tourne = [], {0: (1, "Conduisez vers l'est sur Unter den Linden.", 1), 4: (8, "Continuez sur Karl-Liebknecht-Straße.", 4), 7: (10, "Tournez à droite sur Dircksenstraße.", 7)}
    tourne[len(pts) - 1] = (4, "Vous êtes arrivé à destination.", 0)
    rangs = sorted(r for r in tourne if r < len(pts) - 1) + [len(pts) - 1]
    for r, suite in zip(rangs, rangs[1:] + [len(pts) - 1]):
        km = sum(long[r:suite]) / 1000
        typ, dit, _ = tourne[r]
        etapes.append({"type": typ, "instruction": dit, "verbal_pre_transition_instruction": dit, "street_names": [pts[r][2]] if pts[r][2] else [], "time": km * 1000 / vite, "length": km, "begin_shape_index": r, "end_shape_index": suite})
    s = {"time": sum(long) / vite, "length": sum(long) / 1000}
    return {"trip": {"status": 0, "units": "kilometers", "language": "fr-FR", "summary": s, "legs": [{"maneuvers": etapes, "summary": s, "shape": trace(pts)}]}}


def planche():
    """Toutes les icônes de la carte sont ici le même rond : 20 points, en distance au bord comme les vraies."""
    noms = set()

    def lire(x):
        if isinstance(x, str):
            noms.add(x)
        for y in x if isinstance(x, list) else x.values() if isinstance(x, dict) else ():
            lire(y)
    lire([[l.get("layout", {}).get("icon-image"), l.get("paint", {}).get("fill-pattern")] for l in json.loads(STYLE)["layers"]])
    c = 40
    lignes = b"".join(b"\0" + b"".join(bytes((0, 0, 0, max(0, min(255, int(191 - 16 * (math.hypot(x - 19.5, y - 19.5) - 9)))))) for x in range(c)) for y in range(c))
    bloc = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    png = b"\x89PNG\r\n\x1a\n" + bloc(b"IHDR", struct.pack(">IIBBBBB", c, c, 8, 6, 0, 0, 0)) + bloc(b"IDAT", zlib.compress(lignes)) + bloc(b"IEND", b"")
    return png, json.dumps({n: {"x": 0, "y": 0, "width": c, "height": c, "pixelRatio": 2, "sdf": True} for n in noms}).encode()


def carreau(chemin):
    """Certains carreaux d'essai taisent leur résolution, facultative dans la norme mais exigée par le moteur d'Android : on l'écrit."""
    b, o, i = gzip.decompress(CARTE.read(chemin)), b"", 0

    def entier(i):
        v = pas = 0
        while True:
            v |= (b[i] & 127) << pas
            pas, i = pas + 7, i + 1
            if b[i - 1] < 128:
                return v, i

    def ecrire(v):
        return bytes([v & 127 | 128]) + ecrire(v >> 7) if v > 127 else bytes([v])
    while i < len(b):  # une suite de calques : 0x1a, longueur, contenu
        n, j = entier(i + 1)
        o += b"\x1a" + ecrire(n + 3) + b"\x28\x80\x20" + b[j:j + n]  # si elle y est déjà, la dernière écrite l'emporte
        i = j + n
    return gzip.compress(o)


PNG, ICONES = planche()


class Service(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def repondre(self, b, typ="application/json", code=200, **entetes):
        self.send_response(code)
        for k, v in {"Content-Type": typ, "Content-Length": str(len(b)), "Access-Control-Allow-Origin": "*", **entetes}.items():
            self.send_header(k.replace("_", "-"), v)
        self.end_headers()
        self.wfile.write(b)

    def do_GET(self):
        u = urllib.parse.urlparse(self.path)
        q, m = urllib.parse.parse_qs(u.query), urllib.parse.unquote(u.path).strip("/").split("/")
        try:
            if m[:2] == ["tiles", "osm-vector"]:
                return self.repondre(carreau("/".join(m[2:])), "application/x-protobuf", Content_Encoding="gzip")
            if m[:2] == ["assets", "glyphs"]:
                return self.repondre(CARTE.read("/".join(m[2:])), "application/x-protobuf", Content_Encoding="gzip")
        except KeyError:
            return self.repondre(b"", code=204) if m[0] == "tiles" else self.repondre(b"", "application/x-protobuf")  # le vrai service a toutes les lettres
        if m[:2] == ["assets", "sprites"]:
            return self.repondre(*((PNG, "image/png") if m[-1].endswith("png") else (ICONES,)))
        print("carte :", self.path, self.headers.get("User-Agent"), flush=True)
        if m[-1] in ("api", "reverse"):
            return self.repondre(json.dumps(chercher(q)).encode())
        self.repondre(b"{}", code=404)

    def do_POST(self):
        d = self.rfile.read(int(self.headers["Content-Length"])).decode()
        print("carte :", self.path, d[:200], self.headers.get("User-Agent"), flush=True)
        if self.path.endswith("/route"):
            return self.repondre(json.dumps(itineraire(json.loads(d))).encode())
        n = int(urllib.parse.parse_qs(d)["data"][0].split("(")[1].split(")")[0])
        self.repondre(json.dumps({"elements": [{"type": "node", "id": n, "tags": LIEUX[n - 1000][7]}]}).encode())

    def log_message(self, *a):
        pass


if __name__ == "__main__":
    http.server.ThreadingHTTPServer(("0.0.0.0", int(sys.argv[1]) if len(sys.argv) > 1 else 47820), Service).serve_forever()
