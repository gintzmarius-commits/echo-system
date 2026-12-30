package fr.echosystem.ui

import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import fr.echosystem.Appels
import fr.echosystem.Association
import fr.echosystem.Bluetooth
import fr.echosystem.BuildConfig
import fr.echosystem.Bulles
import fr.echosystem.Cartes
import fr.echosystem.Casque
import fr.echosystem.ContactsActivity
import fr.echosystem.EchoActivity
import fr.echosystem.FichiersActivity
import fr.echosystem.GalerieActivity
import fr.echosystem.MessagesActivity
import fr.echosystem.NavigateurActivity
import fr.echosystem.PayActivity
import fr.echosystem.Position
import fr.echosystem.R
import fr.echosystem.TelephoneActivity
import fr.echosystem.permis
import kotlin.math.roundToInt

private val CHEZ = mapOf("tel" to "ce téléphone", "pc" to "ton PC")

private class Etape(val icone: ImageVector, val titre: String, val texte: String, val action: () -> Unit)

/** L'accueil d'Echo-system : le PC relié, les applis de la suite, et ce qui reste à activer. */
@Composable
fun AccueilEcho(pc: String?, connecte: Boolean, parBluetooth: Boolean) {
    val a = LocalActivite.current as EchoActivity
    var propose by remember { mutableStateOf<Association?>(null) }
    var mauvais by remember { mutableStateOf(false) }
    var retirer by remember { mutableStateOf(false) }
    var rendre by remember { mutableStateOf(false) }
    val verre = remember(a.autorisations) { Bulles.actives(a) }
    // L'utilisateur confirme toujours : un QR piégé donnerait accès à tous ses SMS.
    val scanner = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let { t -> propose = Association.depuisQR(t); mauvais = propose == null } }
    val casques by Casque.vus.collectAsState()
    var ajouter by remember { mutableStateOf(false) }
    var choisi by remember { mutableStateOf<Casque.Vue?>(null) }
    fun demander(adresse: String, faire: String) { Casque.ici?.demander(adresse, faire) }
    val sms = remember(a.autorisations) { a.permis(*Activite.SMS) }
    // L'écran sait faire mieux que ce que le téléphone accorde à l'appli : Xiaomi bloque parfois les applis qu'il ne connaît pas à 60.
    val bride = Fluidite.rythme > 0 && Fluidite.rythme < Fluidite.maximum * .8f
    val etapes = remember(a.autorisations, sms, bride, a.bluetooth, pc) { etapes(a, bride, pc != null) }

    Ecran({ d ->
        Voile()
        var garde by remember { mutableStateOf<Association?>(null) }
        propose?.let { garde = it }
        Feuille(d, propose != null, { propose = null }) {
            garde?.let { g -> Question("Relier « ${g.nom} » ?", "Ce PC pourra lire et envoyer tous tes messages, modifier tes contacts, voir ton journal d'appels, passer et prendre des appels, et parcourir tes fichiers et tes photos si tu y donnes accès. Accepte seulement si c'est le tien.", "Relier", { propose = null }) { a.app.relier(g); a.relierBluetooth() } }
        }
        Feuille(d, mauvais, { mauvais = false }) { Question("Ce n'est pas le bon code", "Scanne celui qu'affiche Echo-system sur ton PC.", "Réessayer", { mauvais = false }) { scanner.launch(options()) } }
        Feuille(d, retirer, { retirer = false }) { Question("Retirer $pc ?", "Ce PC n'aura plus accès à tes messages, à tes contacts, à tes appels ni à tes fichiers.", "Retirer", { retirer = false }, true) { a.app.relier(null) } }
        Feuille(d, rendre, { rendre = false }) { Question("Remettre les bulles d'Android ?", "Les autres applis feront à nouveau surgir les leurs. À faire aussi avant de désinstaller Echo-system, sinon elles resteraient coupées.", "Remettre", { rendre = false }) { a.bulles(false) } }
        Feuille(d, ajouter, { ajouter = false }) {
            Texte("Ajouter un périphérique", Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 6.dp), Style.page)
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                for (c in casques.liste) Rangee({ demander(c.adresse, if (c.ajoute) "retirer" else "ajouter") }, Modifier.semantics { toggleableState = ToggleableState(c.ajoute) }) {
                    Icone(Icones.Ecouteurs, null, Modifier.padding(14.dp), couleurs.lien)
                    Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
                        Texte(c.nom, style = Style.nom, lignes = 1)
                        Texte(when { c.ou.isEmpty() -> if (c.ajoute) "Pas connecté, sa bulle viendra avec lui" else "Pas connecté"; c.passe -> "Arrive sur ${CHEZ[c.ou]}…"; c.ou == "deux" -> "Connecté aux deux appareils"; else -> "Connecté à ${CHEZ[c.ou]}" }, style = Style.petit, couleur = couleurs.doux)
                    }
                    Box(Modifier.padding(horizontal = 10.dp).size(34.dp).background(if (c.ajoute) couleurs.accent else couleurs.lien.copy(alpha = .13f), CircleShape), Alignment.Center) { Icone(if (c.ajoute) Icones.Valider else Icones.Plus, null, couleur = if (c.ajoute) Color.White else couleurs.lien, taille = 19.dp) }
                }
            }
            if (casques.liste.isEmpty()) Texte("Aucun casque appairé pour l'instant.", Modifier.padding(12.dp), couleur = couleurs.doux)
            Choix(Icones.Bluetooth, "Appairer un nouveau casque", couleur = couleurs.lien) { ajouter = false; a.lancer(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }
        var tenu by remember { mutableStateOf<Casque.Vue?>(null) }
        choisi?.let { tenu = it }
        Feuille(d, choisi != null, { choisi = null }) {
            tenu?.let { c ->
                fun faire(quoi: String) { choisi = null; demander(c.adresse, quoi) }
                Texte(c.nom, Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp), Style.page)
                Texte(if (c.fixe.isEmpty()) "Suit le son." else "Reste sur ${CHEZ[c.fixe]}.", Modifier.padding(start = 12.dp, top = 2.dp, end = 12.dp, bottom = 6.dp), couleur = couleurs.doux)
                if (c.fixe != "tel") Choix(Icones.Telephone, "Garder sur ce téléphone") { faire("fixer-tel") }
                if (c.fixe != "pc") Choix(Icones.Ordinateur, "Garder sur le PC") { faire("fixer-pc") }
                if (c.fixe.isNotEmpty()) Choix(Icones.Ecouteurs, "Suivre le son") { faire("liberer") }
                Choix(Icones.Croix, "Retirer de l'écosystème", couleur = couleurs.rouge) { faire("retirer") }
            }
        }
    }, couleurs.accent) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(top = 22.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Texte("Echo-system", Modifier.padding(horizontal = 24.dp).fillMaxWidth(), Style.titre)
            val messages by a.app.boite.version.collectAsState()
            Gouttes(pc != null, connecte, messages, casques, { c, faire -> demander(c.adresse, faire) }, { choisi = it })
            Texte(pc ?: "Aucun PC relié", Modifier.padding(horizontal = 24.dp), Style.page, align = TextAlign.Center)
            Texte(
                when { pc == null -> "Ouvre Echo-system sur ton PC et scanne le code affiché."; connecte -> if (parBluetooth) "Relié en Bluetooth. Tes messages sont sur ton PC." else "Relié par le Wi-Fi. Tes messages sont sur ton PC."; a.bluetooth == Bluetooth.Etat.PRET -> "En attente du PC. La liaison revient toute seule quand il est à côté."; else -> "En attente du PC. La liaison revient toute seule sur le même Wi-Fi." },
                Modifier.padding(horizontal = 40.dp).padding(top = 4.dp), Style.petit, couleurs.doux, align = TextAlign.Center,
            )
            val vus = casques.liste.filter { it.ajoute && it.ou.isNotEmpty() }
            val seul = vus.singleOrNull()
            val manque = vus.firstOrNull { it.manque.isNotEmpty() && !it.passe && it.fixe != it.ou }
            val texte = when {
                casques.refus.isNotEmpty() -> casques.refus
                manque != null -> "${manque.nom} : appaire-le aussi avec ${if (manque.manque == "pc") "ton PC" else "ce téléphone"}, dans ses réglages Bluetooth."
                vus.any { it.muet } -> "Windows ne sait jouer que dans un casque à la fois sur ton PC : ${vus.first { it.muet }.nom} reste muet."
                vus.count { it.ou == "pc" && !it.passe } > 1 -> "Le son de ton PC sort de ${vus.count { it.ou == "pc" && !it.passe }} casques à la fois."
                vus.count { it.ou == "tel" && !it.passe } > 1 -> "Ton PC sait jouer dans plusieurs casques à la fois. Un téléphone, le plus souvent, dans un seul."
                seul == null -> if (vus.isEmpty()) "" else "Autour des bulles, les casques suivent le son. Glisse-en un dans une bulle pour qu'il reste sur cet appareil."
                seul.passe -> "${seul.nom} arrive sur ${CHEZ[seul.ou]}…"
                seul.fixe.isNotEmpty() && seul.ou in CHEZ && seul.ou != seul.fixe -> "${seul.nom} n'est pas venu sur ${CHEZ[seul.fixe]}. Glisse-le encore dans sa bulle pour réessayer."
                seul.fixe.isNotEmpty() -> "${seul.nom} reste sur ${CHEZ[seul.fixe]}. Glisse-le hors de la bulle pour qu'il suive le son."
                seul.ou == "tel" -> "${seul.nom} : le son sort de ce téléphone. Touche-le pour le passer au PC, ou glisse-le dans une bulle pour qu'il y reste."
                seul.ou == "pc" -> "${seul.nom} : le son sort de ton PC. Touche-le pour l'avoir ici, ou glisse-le dans une bulle pour qu'il y reste."
                else -> "${seul.nom} : connecté aux deux appareils."
            }
            if (texte.isNotEmpty()) Texte(texte, Modifier.padding(horizontal = 40.dp).padding(top = 6.dp).arrivee(y = 60.dp), Style.petit, couleurs.doux, align = TextAlign.Center)
            if (pc != null && connecte) Row(Modifier.padding(top = 14.dp).touche { ajouter = true }.carte(26.dp).padding(start = 14.dp, end = 19.dp).height(50.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icone(Icones.Plus, null, couleur = couleurs.lien, taille = 21.dp)
                Texte("Ajouter un périphérique à l'écosystème", style = Style.petit, graisse = FontWeight.SemiBold)
            }
            if (pc == null) BoutonPlein("Scanner le code", Modifier.padding(top = 18.dp), actif = sms) { scanner.launch(options()) }
            else Texte("Retirer ce PC", Modifier.touche { retirer = true }.padding(top = 8.dp).padding(10.dp), Style.petit, couleurs.rouge)
            Column(Modifier.padding(16.dp).padding(top = 6.dp).fillMaxWidth().carte(36.dp).padding(horizontal = 6.dp, vertical = 12.dp)) {
                Row {
                    Raccourci(Modifier.weight(1f), MessagesActivity::class.java, "Messages")
                    Raccourci(Modifier.weight(1f), TelephoneActivity::class.java, "Téléphone")
                    Raccourci(Modifier.weight(1f), ContactsActivity::class.java, "Contacts")
                    Raccourci(Modifier.weight(1f), PayActivity::class.java, "Echo-pay")
                }
                Row {
                    Raccourci(Modifier.weight(1f), FichiersActivity::class.java, "Fichiers")
                    Raccourci(Modifier.weight(1f), GalerieActivity::class.java, "Galerie")
                    Raccourci(Modifier.weight(1f), NavigateurActivity::class.java, "Navigateur")
                    Tuile(Modifier.weight(1f), "Echo-maps", remember(a.autorisations) { runCatching { a.packageManager.getApplicationIcon(Cartes.MAPS) }.getOrElse { a.getDrawable(R.mipmap.ic_maps)!! } }) { a.lancer(Cartes.ouvrir(a)) }
                    Box(Modifier.weight(1f))
                }
            }
            if (etapes.isNotEmpty()) {
                Texte("À activer", Modifier.padding(start = 28.dp, top = 8.dp, bottom = 8.dp).fillMaxWidth(), Style.petit, couleurs.doux, graisse = FontWeight.SemiBold)
                Column(Modifier.padding(horizontal = 16.dp).carte(30.dp).padding(5.dp)) {
                    for (e in etapes) Rangee(e.action, forme = RoundedCornerShape(25.dp)) {
                        Icone(e.icone, null, Modifier.padding(horizontal = 15.dp), couleurs.lien)
                        Column(Modifier.weight(1f).padding(vertical = 13.dp)) {
                            Texte(e.titre, style = Style.nom, graisse = FontWeight.SemiBold)
                            Texte(e.texte, Modifier.padding(top = 2.dp), Style.petit, couleurs.doux)
                        }
                        Icone(Icones.Suivant, null, Modifier.padding(12.dp), couleurs.doux, 20.dp)
                    }
                }
            }
            if (verre) Texte("Remettre les bulles d'Android", Modifier.padding(top = 14.dp).touche { rendre = true }.padding(10.dp), Style.petit, couleurs.doux)
            if (Fluidite.rythme > 0) Texte(
                "Version ${BuildConfig.VERSION_NAME}. ${Fluidite.rythme} images par seconde, ${(100 * Fluidite.retard).roundToInt()} % en retard. Verre ${if (Fluidite.niveau == 2) "complet" else "allégé"}.",
                Modifier.padding(horizontal = 28.dp, vertical = 20.dp), Style.mini, couleurs.doux, align = TextAlign.Center,
            )
        }
    }
}

private fun options() = ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Vise le code affiché par Echo-system sur le PC").setBeepEnabled(false).setOrientationLocked(true)

private fun etapes(a: EchoActivity, bride: Boolean, relie: Boolean): List<Etape> = buildList {
    when (a.bluetooth) {
        Bluetooth.Etat.INTERDIT, Bluetooth.Etat.A_APPAIRER -> add(Etape(Icones.Bluetooth, "Relier le PC en Bluetooth", "Sans Wi-Fi, et avec le son des appels sur le PC. Ouvre d'abord les réglages Bluetooth du PC, puis accepte le même code sur les deux écrans.") { a.relierBluetooth() })
        Bluetooth.Etat.ETEINT -> add(Etape(Icones.Bluetooth, "Allumer le Bluetooth", "Il relie ton téléphone au PC.") { a.relierBluetooth() })
        else -> Unit
    }
    val sms = a.permis(*Activite.SMS)
    if (!sms) add(Etape(Icones.Bulle, "Lire et envoyer tes SMS", "Pour Messages et pour ton PC.") { a.avec(*Activite.SMS, *Activite.CONTACTS, *Activite.NOTIFICATIONS) {} })
    val rcs = a.packageName in NotificationManagerCompat.getEnabledListenerPackages(a)
    if (!rcs) add(Etape(Icones.Cloche, "Recevoir aussi les RCS", "Dans la liste, active « Echo-system : messages RCS ». Google ne les donne que par les notifications.") { a.lancer(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
    val survol = Settings.canDrawOverlays(a)
    val xiaomi = Build.MANUFACTURER.equals("xiaomi", true)
    if (!survol) add(Etape(Icones.Goutte, "Les messages en goutte de verre", "Ils remplacent alors les notifications de Google Messages et des autres messageries. " + if (xiaomi) "Autorise les fenêtres pop-up, et celles « en arrière-plan »." else "Choisis Echo-system dans la liste.") {
        if (xiaomi) a.reglagesXiaomi() else a.lancer(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", a.packageName, null)))
    })
    if (survol && rcs && !NotificationManagerCompat.from(a).areNotificationsEnabled()) add(Etape(Icones.Cloche, "Montrer les notifications d'Echo-system", "Elles remplaceront celles de Google Messages et des autres messageries.") { a.lancer(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName)) })
    if (survol && rcs && (if (Bulles.associe(a)) !Bulles.voulues(a) else a.bluetooth == Bluetooth.Etat.PRET)) add(Etape(Icones.Goutte, "Toutes les notifications en goutte de verre", "WhatsApp, Gmail et toutes les autres." + if (Bulles.associe(a)) "" else " Android te demande d'abord d'associer Echo-system à ton PC : accepte.") { a.bulles(true) })
    if ((!sms || !rcs || !survol && Build.VERSION.SDK_INT >= 35) && Build.VERSION.SDK_INT >= 33) add(Etape(Icones.Bouclier, "Débloquer les autorisations", "Si Android refuse : dans cette fiche, les trois points en haut, puis « Autoriser les paramètres restreints ».") { a.ouvrirFiche() })
    if (!a.permis(*Activite.CONTACTS)) add(Etape(Icones.Gens, "Voir et modifier tes contacts", "Pour les noms, les photos et l'appli Contacts.") { a.avec(*Activite.CONTACTS) {} })
    if (!Cartes.installee(a)) add(Etape(Icones.Lieu, "Installer Echo-maps", "La carte, les transports et les points relais sont maintenant une appli à part, libre et gratuite.") { a.lancer(Cartes.ouvrir(a)) })
    if (relie && !Position.permise(a)) add(Etape(Icones.Position, "Te situer depuis le PC", "Pour qu'Echo-maps, sur ton PC, montre où est ton téléphone. La position ne va qu'à ton PC, quand il la demande.") { a.avec(*Position.PERMISSION) {} })
    if (!a.permis(*Activite.APPELS)) add(Etape(Icones.Appeler, "Passer des appels", "Pour Téléphone, et pour appeler depuis ton PC.") { a.avec(*Activite.APPELS) {} })
    else if (!Appels.parDefaut(a)) add(Etape(Icones.Appeler, "Répondre avec Téléphone", "Pour que rien ne s'ouvre ici quand tu appelles depuis ton PC. Sinon, l'écran d'appel reste celui de Google.") { a.startActivity(Intent(a, TelephoneActivity::class.java)) })
    if (bride) add(Etape(Icones.Eclair, "Passer à ${Fluidite.maximum} images par seconde", "Ton écran peut le faire, mais le téléphone limite l'appli à ${Fluidite.rythme}. Dans Affichage, choisis le taux de rafraîchissement le plus élevé.") { a.lancer(Intent(Settings.ACTION_DISPLAY_SETTINGS)) })
    if (!a.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(a.packageName))
        add(Etape(Icones.Batterie, "Rester relié en arrière-plan", "Sinon Android coupe la liaison quand l'écran s'éteint." + if (xiaomi) " Sur Xiaomi, active aussi « Démarrage automatique » dans la fiche de l'appli." else "") {
            a.lancer(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", a.packageName, null)))
        })
}

@Composable
private fun Raccourci(modifier: Modifier, c: Class<*>, nom: String) {
    val a = LocalActivite.current
    Tuile(modifier, nom, remember { a.packageManager.getActivityIcon(android.content.ComponentName(a, c)) }) { a.startActivity(Intent(a, c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
private fun Tuile(modifier: Modifier, nom: String, icone: Drawable, clic: () -> Unit) {
    val cote = with(LocalDensity.current) { 58.dp.roundToPx() }
    val i = remember(icone) { icone.toBitmap(cote, cote).asImageBitmap() }
    Column(modifier.touche(clic = clic).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(i, null, Modifier.size(58.dp))
        Texte(nom, Modifier.padding(top = 8.dp), Style.mini, lignes = 1)
    }
}
