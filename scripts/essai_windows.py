import asyncio, json, os, subprocess, sys, time, urllib.request
import websockets
os.environ["WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS"] = "--remote-debugging-port=9222 " + os.environ.get("PLUS", "")
from PIL import ImageGrab
from pc import api, attendre
import pathlib
S = pathlib.Path("captures"); S.mkdir(exist_ok=True)
A = pathlib.Path(r"C:\Program Files\Echo-system")
with open(r"C:\Windows\System32\drivers\etc\hosts", "a") as h: h.write("\n127.0.0.1 tiles.versatiles.org\n")
subprocess.run("taskkill /F /IM echo-system.exe", shell=True)
time.sleep(2)
subprocess.Popen([A / "echo-system.exe"])
attendre("noyau", lambda: api("etat")["pc"])
time.sleep(8)
api("ouvrir", {"app": "maps"})
time.sleep(12)
l = json.load(urllib.request.urlopen("http://127.0.0.1:9222/json"))
print([x["url"] for x in l])
p = next(x for x in l if "maps.html" in x["url"])
async def f():
    async with websockets.connect(p["webSocketDebuggerUrl"], max_size=None) as w:
        n = 0
        async def dire(m, **k):
            nonlocal n; n += 1
            await w.send(json.dumps({"id": n, "method": m, "params": k}))
        await dire("Runtime.enable"); await dire("Log.enable"); await dire("Page.enable"); await dire("Page.reload")
        fin = time.time() + 10
        while time.time() < fin:
            try: m = json.loads(await asyncio.wait_for(w.recv(), 1))
            except asyncio.TimeoutError: continue
            if m.get("method") in ("Runtime.exceptionThrown", "Log.entryAdded", "Runtime.consoleAPICalled"): print(json.dumps(m)[:900])
        await dire("Runtime.evaluate", expression="(async()=>JSON.stringify({mjs:(await fetch('carte/maplibre-gl.mjs')).headers.get('content-type'),js:(await fetch('maps.js')).headers.get('content-type'),gl:!!document.createElement('canvas').getContext('webgl2'),rapides:document.querySelectorAll('.rapide').length,ic:document.querySelectorAll('.ic').length}))()", awaitPromise=True, returnByValue=True)
        k = n
        while True:
            m = json.loads(await asyncio.wait_for(w.recv(), 10))
            if m.get("id") == k: print("ETAT", json.dumps(m["result"])[:600]); break
asyncio.run(f())
ImageGrab.grab().save(S / "diag.png")
print("TOUT EST BON")
