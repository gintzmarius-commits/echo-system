import ctypes, subprocess, sys, threading, time, winreg, pathlib
from ctypes import wintypes
from PIL import ImageGrab
u, dwm = ctypes.windll.user32, ctypes.windll.dwmapi
S = pathlib.Path("captures"); S.mkdir(exist_ok=True)
APP = r"{1AC14E77-02E7-4E5D-B744-2EB1AE5198B7}\WindowsPowerShell\v1.0\powershell.exe"
CLE = r"Software\Microsoft\Windows\CurrentVersion\Notifications\Settings"
def dis(*a): print(f"{time.time()-T0:6.1f}", *a, flush=True)
T0 = time.time()
def fenetres():
    l = []
    @ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)
    def f(h, _):
        c, t = ctypes.create_unicode_buffer(200), ctypes.create_unicode_buffer(200)
        u.GetClassNameW(h, c, 200); u.GetWindowTextW(h, t, 200)
        x = ctypes.c_int(); dwm.DwmGetWindowAttribute(h, 14, ctypes.byref(x), 4)
        if u.IsWindowVisible(h) and not x.value and c.value in ("Windows.UI.Core.CoreWindow", "XamlExplorerHostIslandWindow", "TopLevelWindowForOverflowXamlIsland"):
            r = wintypes.RECT(); u.GetWindowRect(h, ctypes.byref(r)); l.append((t.value, r.left, r.top, r.right, r.bottom))
        return True
    u.EnumWindows(f, 0); return l
def toast(titre, texte, app=APP):
    p = subprocess.run(["powershell", "-NoProfile", "-c", f"""
[void][Windows.UI.Notifications.ToastNotificationManager,Windows.UI.Notifications,ContentType=WindowsRuntime]
[void][Windows.Data.Xml.Dom.XmlDocument,Windows.Data.Xml.Dom,ContentType=WindowsRuntime]
$x=[Windows.Data.Xml.Dom.XmlDocument]::new(); $x.LoadXml('<toast><visual><binding template="ToastGeneric"><text>{titre}</text><text>{texte}</text></binding></visual></toast>')
$n=[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('{app}'); $n.Setting; $n.Show([Windows.UI.Notifications.ToastNotification]::new($x))"""], capture_output=True, text=True)
    dis("toast", titre, p.stdout.strip(), p.stderr.strip()[:300])
def suivre(nom, s=5):
    vu = set()
    for i in range(int(s*5)):
        for f in fenetres(): vu.add(f)
        if i == 8: ImageGrab.grab().save(S/f"{nom}.png")
        time.sleep(.2)
    dis("fenêtres", nom, vu)
def touches(*codes):
    for haut in (0, 2):
        for t in codes[:: -1 if haut else 1]: u.keybd_event(t, 0, haut, 0)
    time.sleep(2)
def banniere(v):
    with winreg.CreateKey(winreg.HKEY_CURRENT_USER, CLE + "\\" + APP) as k:
        if v is None:
            try: winreg.DeleteValue(k, "ShowBanner")
            except OSError: pass
        else: winreg.SetValueEx(k, "ShowBanner", 0, winreg.REG_DWORD, v)
def cles():
    l = []
    with winreg.OpenKey(winreg.HKEY_CURRENT_USER, CLE) as k:
        i = 0
        while True:
            try: n = winreg.EnumKey(k, i)
            except OSError: break
            i += 1
            with winreg.OpenKey(k, n) as j:
                v = []; m = 0
                while True:
                    try: a = winreg.EnumValue(j, m)
                    except OSError: break
                    v.append(a[:2]); m += 1
            l.append((n, v))
    return l
class Aide:
    def __init__(s, exe):
        s.p = subprocess.Popen(exe, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8", bufsize=1); s.l = []
        def lire():
            for x in s.p.stdout: s.l.append(x.strip()); dis("   <", x.strip()[:260])
        threading.Thread(target=lire, daemon=True).start()
    def dire(s, x): dis("   >", x); s.p.stdin.write(x + "\n"); s.p.stdin.flush()
print(sys.getwindowsversion())
dis("fenêtres au départ", fenetres())
touches(0x5B, 0x4E); ImageGrab.grab().save(S/"0-centre.png"); touches(0x20); touches(0x1B)
toast("Un", "avec bannière"); suivre("1-banniere", 8)
for nom, exe in (("nu", str(pathlib.Path("out/mains-libres.exe").resolve())), ("paquet", str(pathlib.Path.home()/"AppData/Local/Microsoft/WindowsApps/echo-mains-libres.exe"))):
    dis("=====", nom)
    try: a = Aide(exe)
    except OSError as e: dis("lancement", e); continue
    time.sleep(4)
    a.dire("- -"); a.dire("notifs demander")
    for i in range(20):
        time.sleep(1)
        if i == 4: ImageGrab.grab().save(S/f"2-{nom}-demande.png"); dis("fenêtres", fenetres())
        if any("demande" in x for x in a.l): break
    r = subprocess.run(["powershell", "-NoProfile", "-c", r"Get-ChildItem -Recurse HKCU:\Software\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\userNotificationListener | % { $_.Name; $_ | Get-ItemProperty | Select Value | Out-String }; (Get-ItemProperty HKCU:\Software\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\userNotificationListener).Value; (Get-ItemProperty HKLM:\Software\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\userNotificationListener).Value"], capture_output=True, text=True); dis(r.stdout, r.stderr[:300])
    a.dire("notifs suivre"); time.sleep(3)
    toast(f"Deux {nom}", "lue ?"); suivre(f"3-{nom}", 7)
    banniere(0); time.sleep(.3)
    toast(f"Trois {nom}", "sans bannière, tout de suite"); suivre(f"4-{nom}", 7)
    toast(f"Quatre {nom}", "sans bannière, encore"); suivre(f"5-{nom}", 5)
    banniere(1); time.sleep(.3)
    toast(f"Cinq {nom}", "bannière revenue"); suivre(f"6-{nom}", 7)
    banniere(None)
    a.p.stdin.close(); time.sleep(2); a.p.kill()
for c in cles(): print(c)
