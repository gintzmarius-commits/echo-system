package fr.echosystem.ui

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.provider.CallLog.Calls
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.echosystem.Appel
import fr.echosystem.Appels
import fr.echosystem.Personne
import fr.echosystem.TelephoneActivity
import fr.echosystem.joliNumero
import fr.echosystem.permis
import fr.echosystem.sansAccent
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ONGLETS = listOf(Icones.Horloge to "Récents", Icones.Gens to "Contacts", Icones.Clavier to "Clavier")

@Composable
fun AccueilTelephone() {
    val a = LocalActivite.current as TelephoneActivity
    val page = remember { Animatable(a.onglet.toFloat()) }
    LaunchedEffect(a.onglet) { page.animateTo(a.onglet.toFloat(), DOUX) }
    // Les autres onglets se préparent une fois le premier affiché : passer de l'un à l'autre est alors immédiat.
    var tout by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(500); tout = true; withContext(Dispatchers.IO) { a.app.repertoire.assurer() } }

    Ecran({ d ->
        if (a.onglet != 2) Voile()
        Onglets(d, a)
    }, couleurs.vert, { page.value - 1f }) { // les courbes du fond viennent avec le clavier
        for (i in 0..2) if (tout || i == a.onglet) key(i) {
            val la by remember { derivedStateOf { abs(i - page.value) < .999f } }
            Box(Modifier.fillMaxSize().layout { m, c -> val p = m.measure(c); layout(p.width, p.height) { if (la) p.placeWithLayer(0, 0) { translationX = (i - page.value) * p.width } } }) {
                when (i) { 0 -> Recents(); 1 -> OngletContacts(); else -> Clavier() }
            }
        }
    }
}

private val PAS = 98.dp

/** La barre du bas. Une loupe de verre passe d'un onglet à l'autre, et suit le doigt si on la tire. Posée, elle est plate : le nom de l'onglet se lit. */
@Composable
private fun BoxScope.Onglets(d: Decor, a: TelephoneActivity) {
    val portee = rememberCoroutineScope()
    val g = rememberGoutte()
    val barre = rememberDecor(d)
    val x = remember { Animatable(a.onglet.toFloat()) }
    var tiree by remember { mutableStateOf(false) }
    val grosse = animateFloatAsState(if (tiree) 1f else 0f, REBOND, label = "loupe")
    LaunchedEffect(a.onglet, tiree) { if (!tiree) x.animateTo(a.onglet.toFloat(), REBOND) }
    val bleu = couleurs.lien.copy(alpha = if (couleurs.nuit) .2f else .1f)
    fun lacher() { a.onglet = x.value.roundToInt().coerceIn(0, 2); tiree = false }
    Box(
        Modifier.align(Alignment.BottomCenter).arrivee(y = 90.dp).navigationBarsPadding().padding(12.dp).elastique(g)
            .pointerInput(Unit) {
                detectHorizontalDragGestures({ tiree = true }, { lacher() }, { lacher() }) { c, dx ->
                    c.consume()
                    portee.launch { x.snapTo((x.value + dx / PAS.toPx()).coerceIn(-.12f, 2.12f)) }
                }
            },
    ) {
        Row(Modifier.decor(barre).height(64.dp).verre(d, goutte = g).padding(6.dp)) {
            ONGLETS.forEachIndexed { i, (icone, nom) ->
                val c = if (i == a.onglet) couleurs.lien else couleurs.texte
                Column(Modifier.touche { a.onglet = i }.width(PAS).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) {
                    Icone(icone, null, couleur = c, taille = 22.dp)
                    Texte(nom, style = Style.mini, couleur = c, graisse = FontWeight.SemiBold)
                }
            }
        }
        Box(
            Modifier.padding(6.dp).graphicsLayer {
                val e = (abs(x.velocity) * .03f).coerceAtMost(.3f) // elle s'étire en route
                translationX = x.value * PAS.toPx()
                scaleX = 1f + e + .1f * grosse.value
                scaleY = 1f - e * .35f + .16f * grosse.value
            }.size(PAS, 52.dp).then(
                if (FLOU) Modifier.verre(barre, teinte = bleu, flou = 0.dp, ombre = 2.dp, courbe = { maxOf(abs(x.velocity) * .16f, grosse.value).coerceIn(0f, 1f) })
                else Modifier.background(bleu, CircleShape), // le verre y serait plein et cacherait le nom de l'onglet
            ),
        )
    }
}

// ---- Récents

@Composable
private fun BoxScope.Recents() {
    val a = LocalActivite.current as TelephoneActivity
    val tous by a.app.journal.liste.collectAsState()
    val rep by a.app.repertoire.liste.collectAsState() // les noms arrivent après les numéros
    var manques by remember { mutableStateOf(false) }
    val l = remember(tous, manques, rep) { tous?.filter { !manques || it.type == Calls.MISSED_TYPE } }
    val autorise = remember(a.autorisations) { a.permis(*Activite.APPELS) }
    LaunchedEffect(autorise) { a.app.journal.ouvrir() }
    val defaut = remember(a.autorisations) { Appels.parDefaut(a) }
    var refus by remember { mutableStateOf(a.reglages.getBoolean("sans-defaut", false)) }
    var verrou by remember { mutableStateOf(a.reglages.getBoolean("verrou", false)) }
    if (!autorise) Invitation(Icones.Appeler, "Tes appels, ici", "Autorise l'accès aux appels pour appeler et revoir les derniers.", "Autoriser") { a.avec(*Activite.APPELS, *Activite.CONTACTS) {} }
    else if (l != null) {
        LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), margesPage(96.dp)) {
            item("titre", 0) {
                Column {
                    Texte("Téléphone", Modifier.padding(start = 24.dp, top = 22.dp, bottom = 12.dp), Style.titre)
                    if (!defaut && !refus) Conseil(
                        "Répondre avec cette interface",
                        if (a.refuse) "Android a refusé ? Ouvre la fiche de l'appli, touche les trois points en haut, puis « Autoriser les paramètres restreints ». Reviens ensuite l'activer ici."
                        else "Choisis Téléphone comme appli d'appel. Tu peux revenir à celle de Google quand tu veux, dans les réglages.",
                        if (a.refuse) "Ouvrir la fiche" else "Activer",
                        { if (a.refuse) { a.refuse = false; a.ouvrirFiche() } else a.avec(*Activite.NOTIFICATIONS) { a.devenirDefaut() } }, "Plus tard",
                    ) {
                        refus = true
                        a.reglages.edit().putBoolean("sans-defaut", true).apply()
                    }
                    if (defaut && !verrou && Build.MANUFACTURER.equals("xiaomi", true)) Conseil(
                        "Voir les appels, écran verrouillé", "Xiaomi le bloque au départ. Dans « Autres autorisations », accepte « Afficher sur l'écran de verrouillage » et « Ouvrir de nouvelles fenêtres en arrière-plan ».", "Ouvrir les réglages", { a.reglagesXiaomi() }, "C'est fait",
                    ) { verrou = true; a.reglages.edit().putBoolean("verrou", true).apply() }
                    Row(Modifier.padding(start = 18.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
                        for ((nom, v) in listOf("Tous" to false, "Manqués" to true))
                            Box(Modifier.touche { manques = v }.verre(LocalFond.current, teinte = if (manques == v) couleurs.accent.copy(alpha = .84f) else couleurs.verreCarte, flou = 0.dp, ombre = 3.dp).padding(horizontal = 16.dp, vertical = 8.dp)) { Texte(nom, style = Style.petit, couleur = if (manques == v) Color.White else couleurs.texte, graisse = FontWeight.SemiBold) }
                    }
                }
            }
            items(l, { it.id }, { 1 }) { LigneAppel(it) }
        }
        if (l.isEmpty()) Invitation(Icones.Horloge, if (manques) "Aucun appel manqué" else "Aucun appel", "Le journal se remplit tout seul.")
    }
}

@Composable
private fun Conseil(titre: String, texte: String, oui: String, action: () -> Unit, non: String, fermer: () -> Unit) =
    Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp).fillMaxWidth().carte().padding(18.dp, 16.dp)) {
        Texte(titre, style = Style.nom, graisse = FontWeight.SemiBold)
        Texte(texte, Modifier.padding(top = 3.dp), Style.petit, couleurs.doux)
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(20.dp)) {
            Texte(oui, Modifier.touche(clic = action).padding(vertical = 6.dp), Style.nom, couleurs.lien, graisse = FontWeight.SemiBold)
            Texte(non, Modifier.touche(clic = fermer).padding(vertical = 6.dp), Style.nom, couleurs.doux)
        }
    }

@Composable
private fun LigneAppel(c: Appel) {
    val a = LocalActivite.current
    val nom = if (c.num.isEmpty()) "Numéro masqué" else a.app.repertoire.nom(c.num)
    val manque = c.type == Calls.MISSED_TYPE
    Rangee({ if (c.num.isNotEmpty()) a.fiche(c.num, "a${c.id}") }, Modifier.padding(horizontal = 6.dp)) {
        Avatar(if (c.num.isEmpty()) "" else nom, a.app.repertoire.qui(c.num)?.photo, 48.dp, Modifier.padding(start = 12.dp, top = 9.dp, bottom = 9.dp), vol = "a${c.id}")
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Texte(if (c.nombre > 1) "$nom (${c.nombre})" else nom, style = Style.nom, couleur = if (manque) couleurs.rouge else couleurs.texte, lignes = 1)
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icone(when (c.type) { Calls.OUTGOING_TYPE -> Icones.Emis; Calls.INCOMING_TYPE, Calls.ANSWERED_EXTERNALLY_TYPE -> Icones.Recu; Calls.VOICEMAIL_TYPE -> Icones.Messagerie; else -> Icones.Manque }, null, couleur = if (manque) couleurs.rouge else couleurs.doux, taille = 14.dp)
                Texte(remember(c) { (when (c.type) { Calls.REJECTED_TYPE -> "Refusé, "; Calls.BLOCKED_TYPE -> "Bloqué, "; else -> "" }) + quand(c.date) + if (c.duree > 0) ", " + duree(c.duree) else "" }, Modifier.padding(start = 6.dp), Style.petit, couleurs.doux, 1)
            }
        }
        if (c.num.isNotEmpty()) Icone(Icones.Appeler, "Appeler $nom", Modifier.touche { a.appeler(c.num) }.padding(16.dp), couleurs.lien, 22.dp)
    }
}

// ---- Contacts

@Composable
private fun BoxScope.OngletContacts() {
    val a = LocalActivite.current
    val tous by a.app.repertoire.liste.collectAsState()
    var q by remember { mutableStateOf("") }
    val etat = rememberListe()
    val l = remember(tous, q) { chercherPersonnes(tous ?: emptyList(), q) }
    LaunchedEffect(q) { etat.scrollToItem(0) }
    ListeContacts(l, etat, margesPage(96.dp), q.isEmpty(), 1, {
        item(contentType = 0) {
            Column {
                Texte("Contacts", Modifier.padding(start = 24.dp, top = 22.dp, bottom = 12.dp), Style.titre)
                Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp).fillMaxWidth().height(50.dp).verre(LocalFond.current, teinte = couleurs.verreCarte, flou = 0.dp, ombre = 3.dp).padding(horizontal = 17.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icone(Icones.Chercher, null, couleur = couleurs.doux, taille = 21.dp)
                    Champ(q, { q = it }, "Chercher un contact", Modifier.weight(1f).padding(start = 11.dp))
                    if (q.isNotEmpty()) Icone(Icones.Croix, "Effacer la recherche", Modifier.touche { q = "" }.padding(vertical = 13.dp), couleurs.doux, 20.dp)
                }
            }
        }
    }) { p, vol -> a.pile.ouvrir(Route.Contact(p.id), vol) }
}

// ---- Clavier

private val TOUCHES = listOf("1" to "", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL", "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ", "*" to "", "0" to "+", "#" to "")

/** Le nom tapé avec les lettres des touches : Inès devient 4637. */
fun t9(nom: String): String = sansAccent(nom).lowercase().map { c ->
    if (c.isDigit()) c else TOUCHES.firstOrNull { (_, l) -> c.uppercaseChar() in l && c.isLetter() }?.first?.get(0) ?: ' '
}.joinToString("")

/** Fait entendre la touche, si le téléphone est réglé pour. */
class Sons(ctx: Context) {
    private val g = if (Settings.System.getInt(ctx.contentResolver, Settings.System.DTMF_TONE_WHEN_DIALING, 1) == 1) runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 60) }.getOrNull() else null
    fun jouer(c: Char) { g?.startTone(when (c) { '*' -> ToneGenerator.TONE_DTMF_S; '#' -> ToneGenerator.TONE_DTMF_P; else -> ToneGenerator.TONE_DTMF_0 + (c - '0') }, 130) }
    fun fermer() { g?.release() }
}

/** Les douze touches, en verre. Servent aussi pendant un appel. */
@Composable
fun Touches(d: Decor?, tenir: (Char) -> Unit = {}, clic: (Char) -> Unit) {
    val vibre = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (r in TOUCHES.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            for ((c, l) in r) {
                val g = rememberGoutte()
                Column(
                    Modifier.fluide(g, tenir = { tenir(c[0]) }) { vibre.performHapticFeedback(HapticFeedbackType.TextHandleMove); clic(c[0]) }.size(76.dp).verre(d, flou = 0.dp, ombre = 4.dp, goutte = g),
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Texte(c, style = Style.page, taille = 30.sp)
                    if (l.isNotEmpty()) Texte(l, style = Style.mini, couleur = couleurs.doux, taille = 10.5.sp)
                }
            }
        }
    }
}

@Composable
private fun BoxScope.Clavier() {
    val a = LocalActivite.current as TelephoneActivity
    val tous by a.app.repertoire.liste.collectAsState()
    val sons = remember { Sons(a) }
    DisposableEffect(Unit) { onDispose { sons.fermer() } }
    var index by remember { mutableStateOf(emptyList<Pair<String, Personne>>()) }
    LaunchedEffect(tous) { index = withContext(Dispatchers.Default) { tous?.filter { it.nums.isNotEmpty() }?.map { t9(it.nom) to it } ?: emptyList() } }
    val n = a.numero
    val connus = remember(n, index) {
        val d = n.filter(Char::isDigit)
        if (d.length < 2) emptyList() else index.asSequence().mapNotNull { (t, p) ->
            (if (t.startsWith(d) || t.contains(" $d")) p.nums[0] else p.nums.firstOrNull { it.filter(Char::isDigit).contains(d.trimStart('0')) })?.let { p to it }
        }.take(2).toList()
    }
    val inconnu = n.length > 3 && a.app.repertoire.qui(n) == null
    Column(Modifier.align(Alignment.BottomCenter).padding(margesPage(96.dp)), horizontalAlignment = Alignment.CenterHorizontally) {
        for ((p, num) in connus) Rangee({ a.numero = ""; a.appeler(num) }, Modifier.padding(horizontal = 14.dp)) {
            Avatar(p.nom, p.photo, 42.dp, Modifier.padding(10.dp))
            Column(Modifier.weight(1f)) { Texte(p.nom, style = Style.nom, lignes = 1); Texte(joliNumero(num), style = Style.petit, couleur = couleurs.doux) }
            Icone(Icones.Appeler, "Appeler", Modifier.padding(16.dp), couleurs.vert, 22.dp)
        }
        if (inconnu && connus.isEmpty()) Row(Modifier.padding(bottom = 4.dp)) {
            Texte("Ajouter aux contacts", Modifier.touche { a.avec(*Activite.CONTACTS) { a.pile.ouvrir(Route.Edition(0, n)) } }.padding(12.dp), Style.petit, couleurs.lien, graisse = FontWeight.SemiBold)
            Texte("Écrire", Modifier.touche { a.ecrire(listOf(n)) }.padding(12.dp), Style.petit, couleurs.lien, graisse = FontWeight.SemiBold)
        }
        Texte(joliNumero(n), Modifier.height(56.dp).padding(horizontal = 24.dp), Style.titre, lignes = 1, taille = if (n.length > 16) 26.sp else 36.sp, graisse = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Touches(LocalFond.current, { c ->
            if (c == '0') a.numero += "+" else if (c == '1' && n.isEmpty()) a.appeler("messagerie")
        }) { c ->
            sons.jouer(c)
            a.numero += c
            // *#06# et ses cousins agissent sans appel, si Android nous le permet
            if (c == '#' && a.numero.startsWith("*#") && Appels.parDefaut(a) && runCatching { a.getSystemService(TelecomManager::class.java).handleMmi(a.numero) }.getOrDefault(false)) a.numero = ""
        }
        Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(22.dp), Alignment.CenterVertically) {
            Spacer(Modifier.size(76.dp))
            BoutonVerre(LocalFond.current, Icones.Appeler, "Appeler", taille = 76.dp, couleur = Color.White, teinte = couleurs.vert.copy(alpha = .8f)) {
                // sans numéro, le bouton rappelle le dernier, comme partout
                if (n.isEmpty()) a.numero = a.app.journal.liste.value?.firstOrNull { it.type == Calls.OUTGOING_TYPE }?.num ?: "" else { a.appeler(n); a.numero = "" }
            }
            Box(Modifier.size(76.dp), Alignment.Center) {
                if (n.isNotEmpty()) Icone(Icones.Effacer, "Effacer", Modifier.touche(tenir = { a.numero = "" }) { a.numero = n.dropLast(1) }.padding(20.dp), couleurs.doux, 28.dp)
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}
