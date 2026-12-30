"""Les écouteurs passent du téléphone au PC et reviennent : un vrai Android (émulateur), un casque Bluetooth simulé (Bumble), et le vrai noyau du PC.
L'émulateur doit être lancé avec « -packet-streamer-endpoint default ». Le programme Windows (mainslibres/src/casque.rs) est joué par un petit script."""
import os, pathlib, subprocess, sys, time

from android import adb, capture, elements, ouvrir, toucher, voir
from pc import api, attendre

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)


def casque(nom):
    """Le casque : il accepte tout, et dit quand on se connecte à lui."""
    import asyncio
    from bumble import a2dp, avdtp
    from bumble.device import Device, DeviceConfiguration
    from bumble.transport import open_transport
    dire = lambda *a: print(*a, flush=True)

    async def vivre():
        async with await open_transport("android-netsim") as h:
            d = Device.from_config_with_hci(DeviceConfiguration(name=nom, class_of_device=0x240404, classic_enabled=True), h.source, h.sink)
            d.sdp_service_records = {0x10001: a2dp.make_audio_sink_service_sdp_records(0x10001)}
            await d.power_on()
            I = a2dp.SbcMediaCodecInformation
            tout = lambda t: t(sum(x.value for x in t))
            sbc = I(sampling_frequency=tout(I.SamplingFrequency), channel_mode=tout(I.ChannelMode), block_length=tout(I.BlockLength), subbands=tout(I.Subbands),
                    allocation_method=tout(I.AllocationMethod), minimum_bitpool_value=2, maximum_bitpool_value=53)
            oreille = avdtp.Listener.for_device(d)
            oreille.on("connection", lambda s: (dire("MUSIQUE RELIÉE"), s.add_sink(avdtp.MediaCodecCapabilities(avdtp.AVDTP_AUDIO_MEDIA_TYPE, a2dp.A2DP_SBC_CODEC_TYPE, sbc))))
            d.on("connection", lambda c: (dire("CONNECTÉ"), c.on("disconnection", lambda r: dire("COUPÉ"))))
            await d.set_discoverable(True)
            await d.set_connectable(True)
            dire("ADRESSE", str(d.public_address).split("/")[0])
            await h.source.terminated
    asyncio.run(vivre())


if sys.argv[1] == "casque":
    casque(sys.argv[2])
    sys.exit()

journal, pousse, ordres = (pathlib.Path("/tmp") / n for n in ("casque.txt", "pousse.txt", "ordres.txt"))
pousse.write_text("")
ordres.write_text("")
NOM = "Galaxy Buds3 Pro"
allumer = lambda nom, ou: subprocess.Popen([sys.executable, "-u", __file__, "casque", nom], stdout=ou.open("w"), stderr=subprocess.STDOUT)
programmes = [allumer(NOM, journal)]
try:
    adresse = attendre("le casque simulé est allumé", lambda: journal.read_text().split("ADRESSE ")[1].split()[0])
    cle = adresse.replace(":", "")
    # le programme Windows : il obéit, et sa musique démarre quand on écrit dans pousse.txt
    faux = pathlib.Path("/tmp/faux.sh")
    faux.write_text(f"""#!/bin/bash
echo 'casque - 0 {cle}'
tail -n0 -f {pousse} & trap "kill $!" EXIT
while read -r a c d; do
  [ "$a" = casque ] || {{ echo 'libre 0 - '; continue; }}
  echo "$c" >> {ordres}
  [ "$c" = lacher ] && echo 'casque - 0 {cle}'
  [ "$c" = prendre ] && echo 'casque {cle} 1 {cle}'
  echo 'casque-fait 1'
done""")
    faux.chmod(0o755)
    programmes.append(subprocess.Popen([os.path.abspath("pc/echo-system"), "--noyau"], env=dict(os.environ, ECHO_BT="0.0.0.0:47810", ECHO_MAINS=str(faux))))
    attendre("le noyau répond", lambda: api("etat")["pc"])
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")  # les alertes de l'émulateur cachent l'appairage
    adb("install", "-g", sys.argv[1])
    adb("shell", "cmd", "notification", "allow_listener", "fr.echosystem/fr.echosystem.Ecoute")
    ouvrir("EssaiActivity", "--es", "code", api("associer", {})["code"], "--es", "bt", "10.0.2.2:47810")
    attendre("téléphone relié", lambda: api("etat")["connecte"])

    def vue(nom=NOM):
        return next((c for c in api("etat")["casques"] or [] if c["nom"] == nom), {"ou": "", "fixe": "", "ajoute": False, "passe": False})

    def ou(voulu, nom=NOM):
        for e in elements():  # Android demande son accord pour l'appairage
            if e[0].lower() in ("pair", "pair & connect"):
                adb("shell", "input", "tap", str(e[1]), str(e[2]))
        return vue(nom)["ou"] == voulu and not vue(nom)["passe"]

    def appairer(nom, adresse):
        for essai in range(3):  # la demande se perd parfois quand l'émulateur vient de démarrer
            adb("shell", "am", "start", "-W", "-a", "android.settings.BLUETOOTH_SETTINGS")  # sinon elle n'est qu'une notification
            ouvrir("EssaiActivity", "--es", "casque", adresse)
            fin = time.time() + 45
            while time.time() < fin and not ou("tel", nom):
                time.sleep(1)
            if vue(nom)["ou"]:
                break
        attendre(f"{nom}, appairé, est sur le téléphone", lambda: ou("tel", nom), 5)

    appairer(NOM, adresse)
    ouvrir("EchoActivity")
    voir(NOM)
    capture(SORTIE, "1-sur-le-telephone")
    musique = lambda: adb("logcat", "-d", "-s", "Echo:I").decode().split("musique : ")[-1].split("\n")[0].strip()
    lectures = lambda: adb("logcat", "-d", "-s", "Echo:I").count(b"une lecture commence")

    def jouer():
        avant = lectures()
        for _ in range(4):  # Android refuse parfois le son d'une page qui se ferme aussitôt
            ouvrir("EssaiActivity", "--es", "musique", "oui")
            time.sleep(1.5)
            if lectures() > avant:
                break


    jouer()
    time.sleep(3)
    assert ou("tel") and vue()["ajoute"] and musique() == "joue", api("etat")
    with pousse.open("a") as f:
        f.write(f"casque - 1 {cle}\n")
    attendre("la musique du PC fait venir le casque", lambda: ou("pc"))
    attendre("le téléphone les a vraiment lâchés", lambda: journal.read_text().split()[-1] == "COUPÉ", 15)
    assert musique() == "en pause" and ordres.read_text().split() == ["pause", "prendre"], (journal.read_text(), musique(), ordres.read_text())
    ouvrir("EchoActivity")
    capture(SORTIE, "2-sur-le-pc")
    time.sleep(4)

    jouer()
    attendre("la musique du téléphone le fait revenir", lambda: ou("tel"))
    capture(SORTIE, "3-goutte")
    assert "COUPÉ" not in journal.read_text().split("MUSIQUE RELIÉE")[-1] and journal.read_text().count("MUSIQUE RELIÉE") >= 2 and musique() == "joue", (journal.read_text(), musique())
    time.sleep(4)
    ouvrir("EchoActivity")
    toucher("Galaxy Buds3 Pro")
    attendre("toucher la bulle les envoie au PC", lambda: ou("pc"))
    capture(SORTIE, "4-bulle-touchee")
    toucher("Galaxy Buds3 Pro")
    attendre("et la toucher encore les ramène", lambda: ou("tel"))

    # Glissé dans la bulle du PC, il y reste quand la musique démarre sur le téléphone.
    dp = int(adb("shell", "wm", "density").split()[-1]) / 160
    large = int(adb("shell", "wm", "size").split()[-1].split(b"x")[0])
    milieu = lambda q: large // 2 + int((-76 if q == "tel" else 68) * dp)

    def glisser(nom, vers, bas=0):
        _, x, y, *_ = voir(nom)
        adb("shell", "input", "swipe", str(x), str(y), str(vers), str(y + int(bas * dp)), "700")

    time.sleep(3)
    glisser(NOM, milieu("pc"), 60)
    attendre("glissé dans la bulle du PC, il y va", lambda: ou("pc") and vue()["fixe"] == "pc")
    voir(NOM + ", gardé sur le PC")
    capture(SORTIE, "5-garde-sur-le-pc")
    time.sleep(4)
    jouer()
    time.sleep(6)
    assert ou("pc") and musique() == "joue", api("etat")
    ouvrir("EchoActivity")
    toucher(NOM + ", gardé sur le PC")
    toucher("Garder sur ce téléphone")
    attendre("gardé sur le téléphone, il y revient", lambda: ou("tel") and vue()["fixe"] == "tel")
    adb("shell", "input", "keyevent", "MEDIA_PAUSE")  # seul le PC joue
    time.sleep(4)
    with pousse.open("a") as f:
        f.write(f"casque - 0 {cle}\ncasque - 1 {cle}\n")
    time.sleep(6)
    assert ou("tel"), api("etat")
    glisser(NOM + ", gardé sur ce téléphone", milieu("tel"), -150)
    attendre("glissé dehors, il va là où sort le son", lambda: vue()["fixe"] == "" and ou("pc"))
    time.sleep(4)
    toucher(NOM)
    attendre("et la toucher le ramène", lambda: ou("tel"))
    time.sleep(4)

    # Un casque connecté aux deux, comme un ACCENTUM : le téléphone a joué puis s'est tu, le PC joue, le téléphone doit lâcher la musique.
    dire_pc = lambda l: pousse.open("a").write(l + "\n")
    dire_pc(f"casque {cle} 0 {cle}")
    jouer()
    time.sleep(3)
    assert ou("tel") and musique() == "joue", api("etat")
    dire_pc(f"casque {cle} 1 {cle}")
    attendre("connecté aux deux, le son revient au PC", lambda: ou("pc"))
    attendre("le téléphone a lâché la musique", lambda: journal.read_text().split()[-1] == "COUPÉ", 15)
    assert musique() == "en pause", musique()
    ouvrir("EchoActivity")
    voir("Galaxy Buds3 Pro")
    dire_pc(f"casque - 0 {cle}")
    attendre("aucun casque connecté", lambda: ou(""))
    time.sleep(3)
    assert not any("Galaxy" in e[0] for e in elements()), "le nom du casque est resté à l'écran"
    capture(SORTIE, "6-aucun-casque")

    # Un deuxième casque : il n'a sa bulle qu'une fois ajouté.
    second = pathlib.Path("/tmp/second.txt")
    programmes.append(allumer("ACCENTUM", second))
    appairer("ACCENTUM", attendre("un deuxième casque est allumé", lambda: second.read_text().split("ADRESSE ")[1].split()[0]))
    ouvrir("EchoActivity")
    assert not vue("ACCENTUM")["ajoute"], api("etat")
    toucher("Ajouter un périphérique à l'écosystème")
    time.sleep(1)
    capture(SORTIE, "7-ajouter")
    toucher("ACCENTUM")
    attendre("ajouté", lambda: vue("ACCENTUM")["ajoute"])
    adb("shell", "input", "keyevent", "BACK")
    api("casque", {"adresse": cle, "faire": "tel"})
    attendre("les deux casques sont là", lambda: ou("tel") and ou("tel", "ACCENTUM"), 40)
    time.sleep(2)
    capture(SORTIE, "8-deux-casques")
    glisser("ACCENTUM", milieu("tel"))
    attendre("chacun son rôle", lambda: vue("ACCENTUM")["fixe"] == "tel" and vue()["fixe"] == "")
    time.sleep(2)
    capture(SORTIE, "8-un-dedans-un-dehors")

    # Remplacer les bulles des autres applis : Android demande d'associer le PC, joué ici par un des casques.
    adb("shell", "appops", "set", "fr.echosystem", "SYSTEM_ALERT_WINDOW", "allow")
    ouvrir("EssaiActivity", "--es", "pc", cle)
    time.sleep(1)
    ouvrir("EchoActivity")
    time.sleep(2)
    adb("shell", "input", "swipe", "540", "1900", "540", "900", "300")
    toucher("Toutes les notifications en goutte de verre")
    time.sleep(5)
    capture(SORTIE, "10-associer")
    bouton = next((e for e in elements() if e[0].lower() in ("allow", "associate", "ok")), None)
    assert bouton, [e[0] for e in elements()]
    adb("shell", "input", "tap", str(bouton[1]), str(bouton[2]))
    attendre("Android a associé l'appli", lambda: b"fr.echosystem" in adb("shell", "cmd", "companiondevice", "list", "0"), 15)
    time.sleep(2)
    adb("shell", "input", "swipe", "540", "1900", "540", "500", "300")
    capture(SORTIE, "11-associee")
    voir("Remettre les bulles d'Android")
    print("TOUT EST BON")
finally:
    capture(SORTIE, "9-fin")
    print(journal.read_text()[-6000:], ordres.read_text())
    (SORTIE / "casque-android.txt").write_bytes(adb("logcat", "-d", "-s", "Echo:*", "AndroidRuntime:E", "BluetoothPairingRequest:*", "BluetoothBondStateMachine:*", "A2dpService:*", "A2dpStateMachine:*", "PhonePolicy:*", "BluetoothPhonePolicy:*")[-80000:])
    for p in programmes:
        p.kill()
