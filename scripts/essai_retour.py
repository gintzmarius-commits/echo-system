import pathlib, sys, time
import faux_site
from android import adb, capture, elements, retour, voir
S = pathlib.Path("captures"); S.mkdir(exist_ok=True)
faux_site.servir()
adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
adb("install", sys.argv[1])
def va(p):
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-n", "fr.echosystem/.NavigateurActivity", "-d", "http://10.0.2.2:8099/" + p); time.sleep(10)
va("velo")
print([e[0] for e in elements()][:14])
e = next(e for e in elements() if e[0] == "Observatoire")  # un lien en haut de la page
adb("shell", "input", "tap", str(e[1]), str(e[2])); time.sleep(6)
capture(S, "1-lien"); print([e[0] for e in elements()][:14])
retour()
for i in range(3):
    capture(S, f"2-retour-{i}"); print(i, [e[0] for e in elements()][:14]); time.sleep(4)
adb("shell", "input", "swipe", "540", "1700", "540", "700", "300"); time.sleep(2)
capture(S, "3-glisse"); print([e[0] for e in elements()][:14])
import subprocess
subprocess.run(f"adb shell dumpsys package com.google.android.webview | grep versionName; adb logcat -d -v time | grep -E 'chromium|Echo ' | tail -60 > {S}/logcat.txt", shell=True)
