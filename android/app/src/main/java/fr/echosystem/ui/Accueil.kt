package fr.echosystem.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import fr.echosystem.Appels
import fr.echosystem.Association
import fr.echosystem.ContactsActivity
import fr.echosystem.EchoActivity
import fr.echosystem.MessagesActivity
import fr.echosystem.TelephoneActivity
import fr.echosystem.permis

private class Etape(val icone: ImageVector, val titre: String, val texte: String, val action: () -> Unit)

/** L'accueil d'Echo-system : le PC relié, les applis de la suite, et ce qui reste à activer. */
@Composable
fun AccueilEcho(pc: String?, connecte: Boolean) {
    val a = LocalActivite.current as EchoActivity
    var propose by remember { mutableStateOf<Association?>(null) }
    var mauvais by remember { mutableStateOf(false) }
    var retirer by remember { mutableStateOf(false) }
    // L'utilisateur confirme toujours : un QR piégé donnerait accès à tous ses SMS.
    val scanner = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let { t -> propose = Association.depuisQR(t); mauvais = propose == null } }
    val sms = remember(a.autorisations) { a.permis(*Activite.SMS) }
    val etapes = remember(a.autorisations, sms) { etapes(a) }

    Ecran({ d ->
        Voile()
        var garde by remember { mutableStateOf<Association?>(null) }
        propose?.let { garde = it }
        Feuille(d, propose != null, { propose = null }) {
            garde?.let { g -> Question("Relier « ${g.nom} » ?", "Ce PC pourra lire et envoyer tous tes messages, voir tes contacts et lancer des appels. Accepte seulement si c'est le tien.", "Relier", { propose = null }) { a.app.relier(g) } }
        }
        Feuille(d, mauvais, { mauvais = false }) { Question("Ce n'est pas le bon code", "Scanne celui qu'affiche Echo-system sur ton PC.", "Réessayer", { mauvais = false }) { scanner.launch(options()) } }
        Feuille(d, retirer, { retirer = false }) { Question("Retirer $pc ?", "Ce PC n'aura plus accès à tes messages.", "Retirer", { retirer = false }, true) { a.app.relier(null) } }
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(16.dp, 22.dp), Arrangement.spacedBy(14.dp)) {
            Texte("Echo-system", Modifier.padding(start = 8.dp), Style.titre)
            Column(Modifier.fillMaxWidth().background(couleurs.carte, RoundedCornerShape(32.dp)).padding(20.dp, 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val k = animateFloatAsState(if (connecte) 1f else .86f, REBOND, label = "liaison")
                Box(Modifier.graphicsLayer { scaleX = k.value; scaleY = k.value }.size(92.dp).background(if (connecte) couleurs.accent else couleurs.appui, CircleShape), Alignment.Center) {
                    Icone(Icones.Ordinateur, null, couleur = if (connecte) androidx.compose.ui.graphics.Color.White else couleurs.doux, taille = 42.dp)
                }
                Texte(pc ?: "Aucun PC relié", Modifier.padding(top = 16.dp), Style.page, align = TextAlign.Center)
                Texte(
                    when { pc == null -> "Ouvre Echo-system sur ton PC et scanne le code affiché."; connecte -> "Relié. Tes messages sont sur ton PC."; else -> "En attente du PC. La liaison revient toute seule sur le même Wi-Fi." },
                    Modifier.padding(top = 4.dp), Style.petit, couleurs.doux, align = TextAlign.Center,
                )
                if (pc == null) BoutonPlein("Scanner le code", Modifier.padding(top = 20.dp), actif = sms) { scanner.launch(options()) }
                else Texte("Retirer ce PC", Modifier.touche { retirer = true }.padding(top = 14.dp).padding(8.dp), Style.petit, couleurs.rouge)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceEvenly) {
                Raccourci(MessagesActivity::class.java, "Messages")
                Raccourci(TelephoneActivity::class.java, "Téléphone")
                Raccourci(ContactsActivity::class.java, "Contacts")
            }
            if (etapes.isNotEmpty()) {
                Texte("À activer", Modifier.padding(start = 8.dp, top = 6.dp), Style.petit, couleurs.doux, graisse = FontWeight.SemiBold)
                Column(Modifier.background(couleurs.carte, RoundedCornerShape(28.dp)).padding(5.dp)) {
                    for (e in etapes) Rangee(e.action, forme = RoundedCornerShape(24.dp)) {
                        Icone(e.icone, null, Modifier.padding(horizontal = 15.dp), couleurs.lien)
                        Column(Modifier.weight(1f).padding(vertical = 13.dp)) {
                            Texte(e.titre, style = Style.nom, graisse = FontWeight.SemiBold)
                            Texte(e.texte, Modifier.padding(top = 2.dp), Style.petit, couleurs.doux)
                        }
                        Icone(Icones.Suivant, null, Modifier.padding(12.dp), couleurs.doux, 20.dp)
                    }
                }
            }
        }
    }
}

private fun options() = ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Vise le code affiché par Echo-system sur le PC").setBeepEnabled(false).setOrientationLocked(true)

private fun etapes(a: EchoActivity): List<Etape> = buildList {
    val sms = a.permis(*Activite.SMS)
    if (!sms) add(Etape(Icones.Bulle, "Lire et envoyer tes SMS", "Pour Messages et pour ton PC.") { a.avec(*Activite.SMS, *Activite.CONTACTS, *Activite.NOTIFICATIONS) {} })
    val rcs = a.packageName in NotificationManagerCompat.getEnabledListenerPackages(a)
    if (!rcs) add(Etape(Icones.Cloche, "Recevoir aussi les RCS", "Dans la liste, active « Echo-system : messages RCS ». Google ne les donne que par les notifications.") { a.lancer(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
    if ((!sms || !rcs) && Build.VERSION.SDK_INT >= 33) add(Etape(Icones.Bouclier, "Débloquer les autorisations", "Si Android refuse : dans cette fiche, les trois points en haut, puis « Autoriser les paramètres restreints ».") { a.ouvrirFiche() })
    if (!a.permis(*Activite.CONTACTS)) add(Etape(Icones.Gens, "Voir et modifier tes contacts", "Pour les noms, les photos et l'appli Contacts.") { a.avec(*Activite.CONTACTS) {} })
    if (!a.permis(*Activite.APPELS)) add(Etape(Icones.Appeler, "Passer des appels", "Pour Téléphone, et pour appeler depuis ton PC.") { a.avec(*Activite.APPELS) {} })
    else if (!Appels.parDefaut(a)) add(Etape(Icones.Appeler, "Répondre avec Téléphone", "Facultatif : sinon, l'écran d'appel reste celui de Google.") { a.startActivity(Intent(a, TelephoneActivity::class.java)) })
    if (!a.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(a.packageName))
        add(Etape(Icones.Batterie, "Rester relié en arrière-plan", "Sinon Android coupe la liaison quand l'écran s'éteint." + if (Build.MANUFACTURER.equals("xiaomi", true)) " Sur Xiaomi, active aussi « Démarrage automatique » dans la fiche de l'appli." else "") {
            a.lancer(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", a.packageName, null)))
        })
}

@Composable
private fun Raccourci(c: Class<*>, nom: String) {
    val a = LocalActivite.current
    val cote = with(LocalDensity.current) { 68.dp.roundToPx() }
    val i = remember { a.packageManager.getActivityIcon(android.content.ComponentName(a, c)).toBitmap(cote, cote).asImageBitmap() }
    Column(Modifier.touche { a.startActivity(Intent(a, c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(i, null, Modifier.size(68.dp))
        Texte(nom, Modifier.padding(top = 8.dp), Style.petit)
    }
}
