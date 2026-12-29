import subprocess, sys, time, pathlib, collections
sys.path.insert(0, "scripts")
from pc import api, attendre
APPLI = pathlib.Path(r"C:\Program Files\Echo-system")
err = open("captures/erreurs-noyau.txt", "wb")
p = subprocess.Popen([APPLI / "echo-system.exe", "--noyau"], stderr=err, stdout=err)
attendre("le noyau répond", lambda: api("etat")["pc"])
c = collections.Counter()
def tir(nom, chemin, corps, n):
    for i in range(n):
        try:
            api(chemin, corps); c[nom + " ok"] += 1
        except Exception as e:
            c[nom + " " + repr(e)[:80]] += 1
tir("associer", "associer", {}, 300)
print(dict(c), "vivant", p.poll()); c.clear()
video = pathlib.Path("android/app/src/essai/assets/vue.mp4").resolve().as_uri()
l = subprocess.Popen(["powershell", "-c", f"""
[void][Windows.Media.Playback.MediaPlayer,Windows.Media.Playback,ContentType=WindowsRuntime]
[void][Windows.Media.Core.MediaSource,Windows.Media.Core,ContentType=WindowsRuntime]
$p = [Windows.Media.Playback.MediaPlayer]::new(); $p.IsLoopingEnabled = $true
$p.Source = [Windows.Media.Core.MediaSource]::CreateFromUri('{video}'); $p.Play(); Start-Sleep 90"""])
for _ in range(20):
    tir("pendant", "associer", {}, 20); time.sleep(1)
l.kill()
tir("après", "associer", {}, 300)
tir("etat", "etat", None, 300)
print(dict(c), "vivant", p.poll())
