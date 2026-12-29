import sys, threading, time
sys.argv = ["x"]
src = open("scripts/banc_notifs.py", encoding="utf-8").read().split("class Aide")[0]
exec(src)
from pycaw.pycaw import AudioUtilities, IAudioMeterInformation
from ctypes import POINTER, cast
from comtypes import CLSCTX_ALL
d = AudioUtilities.GetSpeakers(); d = getattr(d, "_dev", d)
m = cast(d.Activate(IAudioMeterInformation._iid_, CLSCTX_ALL, None), POINTER(IAudioMeterInformation))
dis("sortie", AudioUtilities.GetSpeakers().FriendlyName if hasattr(AudioUtilities.GetSpeakers(), "FriendlyName") else "")
def ecouter(nom, f):
    mx = [0, 0.]; fin = [False]
    def lire():
        import comtypes; comtypes.CoInitialize()
        while not fin[0]:
            v = m.GetPeakValue(); mx[0] += v > .001; mx[1] = max(mx[1], v); time.sleep(.02)
    t = threading.Thread(target=lire); t.start(); f(); time.sleep(6); fin[0] = True; t.join(); dis("SON", nom, mx)
import winsound
touches(0x5B, 0x4E); touches(0x20); touches(0x1B)
ecouter("silence", lambda: None)
ecouter("bip", lambda: winsound.PlaySound("SystemAsterisk", winsound.SND_ALIAS))
for a in ("Notification.Default", "Notification.SMS"): ecouter(a, lambda: winsound.PlaySound(a, winsound.SND_ALIAS | winsound.SND_NODEFAULT))
banniere(None); ecouter("bannière", lambda: toast("Un", "avec"))
banniere(0); ecouter("sans bannière", lambda: toast("Deux", "sans"))
banniere(0); ecouter("sans bannière, encore", lambda: toast("Trois", "sans"))
banniere(1); ecouter("bannière revenue", lambda: toast("Quatre", "avec"))
