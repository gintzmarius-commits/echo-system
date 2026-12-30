"""Prépare les icônes Lucide (licence ISC) : en Kotlin pour Android, en SVG pour le PC.

    npm pack lucide-static && tar xzf lucide-static*.tgz && python3 maps/commun/icones.py package/icons
"""
import pathlib, sys, xml.etree.ElementTree as ET

SRC = pathlib.Path(sys.argv[1])
NOMS = dict(
    Retour="chevron-left", Suivant="chevron-right", Bas="chevron-down", Chercher="search", Plus="plus", Moins="minus", Croix="x", Crayon="pencil", Appeler="phone", Raccrocher="phone-off",
    Recu="phone-incoming", Emis="phone-outgoing", Manque="phone-missed", Bulle="message-circle", Mail="mail", Etoile="star", Poubelle="trash-2",
    Photo="camera", Image="image", Fichier="file", Envoyer="arrow-up", Effacer="delete", Horloge="clock", Gens="users", Clavier="grip", Micro="mic",
    MicroCoupe="mic-off", HautParleur="volume-2", Pause="pause", Reprendre="play", Fusion="merge", Bluetooth="bluetooth", Personne="user",
    AjouterPersonne="user-plus", Partager="share-2", Enregistrer="download", Lieu="map-pin", Gateau="cake", Travail="briefcase", Note="notebook-pen",
    Valider="check", Ordinateur="laptop", QR="qr-code", Cloche="bell", Batterie="battery-charging", Info="info", Permuter="arrow-left-right",
    Copier="copy", Bouclier="shield-check", Messagerie="voicemail", Trombone="paperclip", Telephone="smartphone",
    Palette="palette", Papier="wallpaper", Muet="volume-x", Texte="file-text", Goutte="droplet", Ailleurs="external-link", Eclair="zap",
    Carte="credit-card", Barres="barcode", Scanner="scan-barcode", SansContact="nfc", Ecouteurs="earbuds",
    # Fichiers et Galerie
    Dossier="folder", NouveauDossier="folder-plus", Ranger="folder-input", Grille="layout-grid", Lignes="list", Musique="music", Film="film", Archive="archive", Remettre="archive-restore", Disque="hard-drive",
    Albums="images", Choisi="circle-check", Deux="columns-2", Appareils="monitor-smartphone", Transferer="send", Ouvert="folder-open", Couper="scissors",
    # Navigateur
    PleinEcran="maximize", Imprimer="printer", Extension="puzzle", Lien="link", Cle="key-round", Loupe="zoom-in", Maison="house",
    # Echo-maps
    Itineraire="route", Position="locate-fixed", Fleche="navigation", Voiture="car", Velo="bike", Pied="footprints", Restaurant="utensils", Cafe="coffee", Courses="shopping-cart",
    Essence="fuel", Pharmacie="cross", Parking="circle-parking", Hotel="bed", Site="globe", Drapeau="flag", RondPoint="rotate-cw", DemiTour="undo-2", ToutDroit="arrow-up",
    Droite="corner-up-right", Gauche="corner-up-left", LegerDroite="arrow-up-right", LegerGauche="arrow-up-left",
    Bus="bus", Tram="tram-front", Train="train-front", Bateau="ship", Colis="package")


def n(x):
    s = f"{float(x):.3f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def trait(e):
    g = lambda k, d="0": float(e.get(k, d))
    t = e.tag.split("}")[-1]
    if t == "path":
        return e.get("d")
    if t == "circle":
        x, y, r = g("cx"), g("cy"), g("r")
        return f"M{n(x - r)} {n(y)}a{n(r)} {n(r)} 0 1 0 {n(2 * r)} 0a{n(r)} {n(r)} 0 1 0 {n(-2 * r)} 0z"
    if t == "rect":
        x, y, w, h = g("x"), g("y"), g("width"), g("height")
        r = float(e.get("rx", e.get("ry", "0")))
        a = lambda dx, dy: f"a{n(r)} {n(r)} 0 0 1 {n(dx)} {n(dy)}"
        return f"M{n(x + r)} {n(y)}h{n(w - 2 * r)}{a(r, r)}v{n(h - 2 * r)}{a(-r, r)}h{n(2 * r - w)}{a(-r, -r)}v{n(2 * r - h)}{a(r, -r)}z"
    if t == "line":
        return f"M{n(g('x1'))} {n(g('y1'))}L{n(g('x2'))} {n(g('y2'))}"
    if t in ("polyline", "polygon"):
        p = e.get("points").replace(",", " ").split()
        return "M" + "L".join(f"{p[i]} {p[i + 1]}" for i in range(0, len(p), 2)) + ("z" if t == "polygon" else "")
    raise SystemExit(f"forme inconnue : {t}")


PLEINES = dict(EtoilePleine="star", LirePlein="play", PausePleine="pause")

lignes = []
for nom, f in {**NOMS, **PLEINES}.items():
    racine = ET.parse(SRC / f"{f}.svg").getroot()
    lignes.append(f'    val {nom} by icone({", ".join(chr(34) + trait(e) + chr(34) for e in racine)}{", plein = true" if nom in PLEINES else ""})')
RACINE = pathlib.Path(__file__).parent
(RACINE / "android/java/fr/echosystem/ui/Icones.kt").write_text(f'''package fr.echosystem.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

// Fichier produit par maps/commun/icones.py à partir de Lucide (licence ISC, voir LICENCES.md).
private fun icone(vararg traits: String, plein: Boolean = false): Lazy<ImageVector> = lazy(LazyThreadSafetyMode.NONE) {{
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {{
        for (t in traits) addPath(
            addPathNodes(t), fill = if (plein) SolidColor(Color.Black) else null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }}.build()
}}

object Icones {{
{chr(10).join(lignes)}
}}''')

PC = "Chercher Crayon Croix Retour Appeler Plus Envoyer Personne Gens Bulle Mail Lieu Gateau Travail Note Valider Etoile EtoilePleine Enregistrer Fichier Reprendre Micro Ordinateur Telephone Bas Palette Papier Muet Texte HautParleur Image LirePlein PausePleine Recu Emis Manque Messagerie Raccrocher MicroCoupe Clavier Effacer Poubelle AjouterPersonne Bluetooth Ecouteurs Goutte Moins Horloge Suivant Info Copier Partager Ailleurs Permuter "\
     "Dossier NouveauDossier Ranger Grille Lignes Musique Film Archive Disque Albums Choisi Deux Appareils Transferer Ouvert Couper Bouclier PleinEcran Imprimer Extension Lien Cle Loupe Photo Cloche Maison "\
     "Itineraire Position Voiture Velo Pied Restaurant Cafe Courses Essence Pharmacie Parking Hotel Site Drapeau RondPoint DemiTour ToutDroit Droite Gauche LegerDroite LegerGauche Bus Tram Train Bateau Colis".split()
l = []
for nom in PC:
    racine = ET.parse(SRC / f"{ {**NOMS, **PLEINES}[nom] }.svg").getroot()
    l.append(f'<symbol id="{nom}" viewBox="0 0 24 24">' + "".join(f'<path d="{trait(e)}"/>' for e in racine) + "</symbol>")
(RACINE / "../pc/commun/ui/icones.svg").write_text('<svg xmlns="http://www.w3.org/2000/svg">\n' + "\n".join(l) + "\n</svg>\n")
