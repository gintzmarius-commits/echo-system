"""Les écouteurs passent du téléphone au PC et reviennent : un vrai Android (émulateur), un casque Bluetooth simulé (Bumble), et le vrai noyau du PC.
L'émulateur doit être lancé avec « -packet-streamer-endpoint default ». Le programme Windows (mainslibres/src/casque.rs) est joué par un petit script."""
import os, pathlib, subprocess, sys, time

from android import adb, capture, elements, ouvrir, toucher, voir
from pc import api, attendre

SORTIE = pathlib.Path("captures")
SORTIE.mkdir(exist_ok=True)


def casque():
    """Le casque : il accepte tout, et dit quand on se connecte à lui."""
    import asyncio
    from bumble import a2dp, avdtp
    from bumble.device import Device, DeviceConfiguration
    from bumble.transport import open_transport
    dire = lambda *a: print(*a, flush=True)

    async def vivre():
        async with await open_transport("android-netsim") as h:
            d = Device.from_config_with_hci(DeviceConfiguration(name="Galaxy Buds3 Pro", class_of_device=0x240404, classic_enabled=True), h.source, h.sink)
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
    casque()
    sys.exit()

journal, pousse, ordres = (pathlib.Path("/tmp") / n for n in ("casque.txt", "pousse.txt", "ordres.txt"))
pousse.write_text("")
ordres.write_text("")
programmes = [subprocess.Popen([sys.executable, "-u", __file__, "casque"], stdout=journal.open("w"), stderr=subprocess.STDOUT)]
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

    def ou(voulu):
        for e in elements():  # Android demande son accord pour l'appairage
            if e[0].lower() in ("pair", "pair & connect"):
                adb("shell", "input", "tap", str(e[1]), str(e[2]))
        return api("etat")["casque"]["ou"] == voulu

    for essai in range(3):  # la demande se perd parfois quand l'émulateur vient de démarrer
        adb("shell", "am", "start", "-W", "-a", "android.settings.BLUETOOTH_SETTINGS")  # sinon elle n'est qu'une notification
        ouvrir("EssaiActivity", "--es", "casque", adresse)
        fin = time.time() + 45
        while time.time() < fin and not ou("tel"):
            time.sleep(1)
        if api("etat")["casque"]["ou"]:
            break
    attendre("le casque appairé est sur le téléphone", lambda: ou("tel"), 5)
    ouvrir("EchoActivity")
    voir("Galaxy Buds3 Pro")
    capture(SORTIE, "1-sur-le-telephone")
    musique = lambda: adb("logcat", "-d", "-s", "Echo:I").decode().split("musique : ")[-1].split("\n")[0].strip()

    ouvrir("EssaiActivity", "--es", "musique", "oui")
    time.sleep(3)
    assert api("etat")["casque"]["ou"] == "tel" and musique() == "joue", api("etat")
    with pousse.open("a") as f:
        f.write(f"casque - 1 {cle}\n")
    attendre("la musique du PC fait venir le casque", lambda: ou("pc"))
    attendre("le téléphone les a vraiment lâchés", lambda: journal.read_text().split()[-1] == "COUPÉ", 15)
    assert musique() == "en pause" and ordres.read_text().split() == ["pause", "prendre"], (journal.read_text(), musique(), ordres.read_text())
    ouvrir("EchoActivity")
    capture(SORTIE, "2-sur-le-pc")
    time.sleep(4)

    ouvrir("EssaiActivity", "--es", "musique", "oui")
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

    # Un casque connecté aux deux, comme un ACCENTUM : le téléphone a joué puis s'est tu, le PC joue, le téléphone doit lâcher la musique.
    dire_pc = lambda l: pousse.open("a").write(l + "\n")
    dire_pc(f"casque {cle} 0 {cle}")
    ouvrir("EssaiActivity", "--es", "musique", "oui")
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
    capture(SORTIE, "5-aucun-casque")
    print("TOUT EST BON")
finally:
    capture(SORTIE, "9-fin")
    print(journal.read_text()[-6000:], ordres.read_text())
    (SORTIE / "casque-android.txt").write_bytes(adb("logcat", "-d", "-s", "Echo:*", "AndroidRuntime:E", "BluetoothPairingRequest:*", "BluetoothBondStateMachine:*", "A2dpService:*", "A2dpStateMachine:*", "PhonePolicy:*", "BluetoothPhonePolicy:*")[-80000:])
    for p in programmes:
        p.kill()
