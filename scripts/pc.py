"""Parle au noyau du PC comme le fait une fenêtre. Sert aux essais automatiques."""
import json, os, pathlib, time, urllib.request

URL = "http://127.0.0.1:47801"


def dossier():
    if os.environ.get("ECHO_DIR"):
        return pathlib.Path(os.environ["ECHO_DIR"])
    return pathlib.Path(os.environ["LOCALAPPDATA"]) / "Echo-system"


def jeton():
    return json.loads((dossier() / "config.json").read_text())["jeton"]


def api(chemin, corps=None):
    q = urllib.request.Request(f"{URL}/api/{chemin}", None if corps is None else json.dumps(corps).encode(), {"Cookie": "echo=" + jeton()})
    try:
        return json.load(urllib.request.urlopen(q, timeout=400))
    except urllib.error.HTTPError as e:
        return json.load(e)


def attendre(quoi, f, secondes=60):
    fin = time.time() + secondes
    while time.time() < fin:
        try:
            v = f()
            if v:
                print("ok :", quoi, flush=True)
                return v
        except Exception as e:
            v = e
        time.sleep(1)
    raise SystemExit(f"ÉCHEC : {quoi} (dernier état : {v})")
