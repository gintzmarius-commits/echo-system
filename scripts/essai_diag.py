
import os, pathlib, subprocess, sys, time
import faux_site
from android import adb, capture, elements, ouvrir, retour, voir
from pc import api, attendre
SORTIE = pathlib.Path("captures"); SORTIE.mkdir(exist_ok=True)
SITE = "http://10.0.2.2:8099"
faux_site.servir()
noyau = subprocess.Popen([os.path.abspath("pc/echo-system"), "--noyau"], env=dict(os.environ, ECHO_BT="0.0.0.0:47810"))
def la(t): return any(e[0].startswith(t) for e in elements())
def essai(nom):
    e = next((e for e in elements() if e[0] == "Menu"), None)
    print(nom, "menu à", e, flush=True)
    if not e: return
    adb("shell", "input", "tap", str(e[1]), str(e[2])); time.sleep(2.5)
    ok = la("Téléchargements"); print(nom, "->", ok, flush=True)
    if ok: retour()
def voirpage(u): adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-n", "fr.echosystem/.NavigateurActivity", "-d", SITE + u); time.sleep(8)
try:
    attendre("noyau", lambda: api("etat")["pc"])
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    adb("install", sys.argv[1])
    for p in "READ_SMS SEND_SMS READ_CONTACTS WRITE_CONTACTS POST_NOTIFICATIONS".split():
        adb("shell", "pm", "grant", "fr.echosystem", f"android.permission.{p}")
    voirpage("/mer"); essai("A1"); essai("A2")
    voirpage("/nuit"); essai("B1"); essai("B2")
    adb("shell", "input", "swipe", "540", "1500", "540", "900", "300"); time.sleep(1); capture(SORTIE, "d1")
    adb("shell", "input", "swipe", "540", "900", "540", "1500", "300"); time.sleep(1); essai("B3")
    ouvrir("EssaiActivity", "--es", "code", api("associer", {})["code"])
    attendre("relié", lambda: api("etat")["connecte"])
    ouvrir("NavigateurActivity"); time.sleep(3); essai("C1")
    api("nav/envoyer", {"url": SITE + "/velo", "titre": "Pignon"}); time.sleep(11); capture(SORTIE, "d2"); essai("D1")
    adb("shell", "input", "swipe", "540", "1500", "540", "900", "300"); time.sleep(1); capture(SORTIE, "d3")
    adb("shell", "input", "swipe", "540", "900", "540", "1500", "300"); time.sleep(1); essai("D2")
    print(subprocess.run("adb shell dumpsys input | grep -A40 -i 'touchstates'", shell=True, capture_output=True, text=True).stdout[:3000])
    e = next(e for e in elements() if e[0] == "Onglets"); adb("shell", "input", "tap", str(e[1]), str(e[2])); time.sleep(4); capture(SORTIE, "d4")
finally:
    subprocess.run(f"adb logcat -d -v time | grep -E 'AndroidRuntime.*(FATAL|at )|Echo |InputDispatcher|Choreographer' | tail -150 > {SORTIE}/logcat.txt", shell=True)
    noyau.kill()
