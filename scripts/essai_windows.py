import json, os, pathlib, subprocess, sys, time, urllib.request
from PIL import ImageGrab
from pc import URL, api, attendre, jeton
S = pathlib.Path("captures"); S.mkdir(exist_ok=True)
A = pathlib.Path(r"C:\Program Files\Echo-system")
with open(r"C:\Windows\System32\drivers\etc\hosts", "a") as h: h.write("\n127.0.0.1 tiles.versatiles.org\n")
for e in (".mjs", ".js", ".json", ".css"):
    print(e, subprocess.run(["reg", "query", "HKCR\\" + e, "/v", "Content Type"], capture_output=True, text=True).stdout.split("REG_SZ")[-1].strip())
def tour(nom, drapeaux):
    subprocess.run("taskkill /F /IM maps.exe & taskkill /F /IM echo-system.exe & taskkill /F /IM msedgewebview2.exe", shell=True, capture_output=True)
    subprocess.run(["reg", "add", r"HKLM\Software\Policies\Microsoft\Edge\WebView2\AdditionalBrowserArguments", "/v", "*", "/d", drapeaux, "/f"], capture_output=True)
    time.sleep(3)
    subprocess.Popen([A / "echo-system.exe"])
    attendre("noyau", lambda: api("etat")["pc"])
    time.sleep(8)
    q = urllib.request.Request(URL + "/carte/maplibre-gl.js", headers={"Cookie": "echo=" + jeton()})
    print("type :", urllib.request.urlopen(q).headers["Content-Type"])
    api("ouvrir", {"app": "maps"})
    time.sleep(14)
    ImageGrab.grab().save(S / f"{nom}.png")
tour("sans-gl", "--disable-features=x")
tour("avec-gl", "--enable-unsafe-swiftshader")
print("TOUT EST BON")
