"""Les fichiers du faux téléphone : les mêmes gestes que Fichiers.kt, sur un dossier de cet ordinateur."""
import base64, io, mimetypes, os, pathlib, shutil

from PIL import Image

RACINE = pathlib.Path(os.environ.get("ECHO_TEL", "/tmp/tel-essai"))


def decrire(f, album=False):
    s = f.stat()
    return dict(chemin=str(f), nom=f.name, dossier=f.is_dir(), taille=0 if f.is_dir() else s.st_size, date=int(s.st_mtime * 1000),
                type="" if f.is_dir() else mimetypes.guess_type(f.name)[0] or "application/octet-stream", **(dict(album=f.parent.name, duree=6000 if f.suffix == ".mp4" else 0) if album else {}))


def libre(d, nom):
    f, i = d / nom, 2
    while f.exists():
        f, i = d / f"{pathlib.Path(nom).stem} ({i}){pathlib.Path(nom).suffix}", i + 1
    return f


def repondre(m, p):
    c = pathlib.Path(p.get("chemin") or RACINE)
    if RACINE not in [c, *c.parents]:
        raise ValueError("Ce dossier n'est pas accessible.")
    if m == "racines":
        l = [("Mémoire du téléphone", "", "telephone"), ("Photos", "DCIM", "images"), ("Images", "Pictures", "images"), ("Téléchargements", "Download", "telechargements"), ("Documents", "Documents", "documents"), ("Musique", "Music", "musique")]
        return dict(nom="Téléphone", lieux=[dict(nom=n, chemin=str(RACINE / d), genre=g) for n, d, g in l], libre=71 * 10**9, total=256 * 10**9)
    if m == "infos":
        return decrire(c)
    if m == "lister":
        return [decrire(f) for f in c.iterdir() if f.name[0] != "."]
    if m == "chercher":
        return [decrire(f) for f in c.rglob("*") if p["q"].lower() in f.name.lower()]
    if m == "galerie":
        l = sorted((decrire(f, True) for f in RACINE.rglob("*.*") if f.suffix in (".jpg", ".mp4")), key=lambda e: -e["date"])
        return l[p.get("de", 0):p.get("de", 0) + p["n"]]
    if m == "vignette":
        if c.suffix == ".mp4":
            import subprocess
            b = subprocess.run(["ffmpeg", "-loglevel", "error", "-ss", "1", "-i", str(c), "-frames:v", "1", "-f", "mjpeg", "-"], capture_output=True).stdout
            im = Image.open(io.BytesIO(b))
        else:
            im = Image.open(c)
        im.thumbnail((p["cote"], p["cote"]))
        o = io.BytesIO()
        im.convert("RGB").save(o, "JPEG", quality=85)
        return dict(b=base64.b64encode(o.getvalue()).decode(), type="image/jpeg")
    if m == "lire":
        with open(c, "rb") as f:
            f.seek(p.get("de", 0))
            b = f.read(p.get("n", 0))
        return dict(b=base64.b64encode(b).decode(), taille=c.stat().st_size, date=int(c.stat().st_mtime * 1000), type=decrire(c)["type"])
    if m == "ecrire":
        d = pathlib.Path(p["dossier"])
        t = d / f".{p['id']}.echo"
        with open(t, "r+b" if p.get("de") else "wb") as f:
            f.seek(p.get("de", 0))
            f.write(base64.b64decode(p.get("b") or ""))
        if not p.get("fin"):
            return ""
        f = libre(d, p["nom"])
        t.rename(f)
        if p.get("date"):
            os.utime(f, (p["date"] / 1000,) * 2)
        return str(f)
    if m == "creer":
        f = libre(pathlib.Path(p["dossier"]), p["nom"])
        f.mkdir()
        return decrire(f)
    if m == "renommer":
        return str(c.rename(c.with_name(p["nom"])))
    if m == "deplacer":
        for x in map(pathlib.Path, p["chemins"]):
            v = libre(pathlib.Path(p["dossier"]), x.name)
            (shutil.copytree if x.is_dir() else shutil.copy2)(x, v) if p.get("garder") else x.rename(v)
        return True
    if m == "supprimer":
        for x in map(pathlib.Path, p["chemins"]):
            shutil.rmtree(x) if x.is_dir() else x.unlink()
        return True
    raise ValueError("geste inconnu")
