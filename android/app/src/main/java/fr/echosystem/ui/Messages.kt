package fr.echosystem.ui

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import fr.echosystem.Apparence
import fr.echosystem.Boite
import fr.echosystem.Fil
import fr.echosystem.Medias
import fr.echosystem.Message
import fr.echosystem.Piece
import fr.echosystem.Sens
import fr.echosystem.estNumero
import fr.echosystem.joliNumero
import fr.echosystem.permis
import fr.echosystem.sansAccent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PLACE = spring(.715f, 330f, IntOffset.VisibilityThreshold) // le même élan que DOUX
private val LANCER = spring<Float>(.71f, 640f, .001f)

// ---- La liste

@Composable
fun AccueilMessages() {
    val a = LocalActivite.current
    val boite = a.app.boite
    val fils by boite.fils.collectAsState()
    var q by remember { mutableStateOf("") }
    val etat = rememberListe()
    val autorise = remember(a.autorisations) { a.permis(*Activite.SMS) }
    val l = remember(fils, q) {
        val t = sansAccent(q.trim()).lowercase()
        val d = q.filter(Char::isDigit).trimStart('0')
        if (t.isEmpty()) fils ?: emptyList()
        else fils?.filter { f -> sansAccent(f.nom).lowercase().let { it.startsWith(t) || it.contains(" $t") } || d.length > 2 && f.nums.any { it.filter(Char::isDigit).contains(d) } } ?: emptyList()
    }
    val trouves by produceState(emptyList<Pair<Fil, Message>>(), q, fils) {
        value = if (q.trim().length < 2) emptyList() else { delay(120); withContext(Dispatchers.IO) { boite.chercher(q.trim()) } }
    }
    var menu by remember { mutableStateOf<Fil?>(null) }
    LaunchedEffect(q) { etat.scrollToItem(0) }
    // une conversation qui remonte en tête reste visible si on était déjà en haut
    val tete = l.firstOrNull()?.id
    LaunchedEffect(tete) { if (etat.firstVisibleItemIndex <= 1) etat.animateScrollToItem(0) }
    val marges = margesPage(86.dp)
    // À l'ouverture de l'appli, les conversations arrivent du bord l'une après l'autre.
    var ouverture by remember { mutableStateOf(true) }
    LaunchedEffect(fils != null) { if (fils != null) { delay(500); ouverture = false } }

    Ecran({ d ->
        Voile()
        if (autorise) BarreRecherche(d, q, { q = it }, "Chercher", Icones.Crayon, "Nouveau message", Modifier.envolable("nouveau")) { a.pile.ouvrir(Route.Nouveau(), "nouveau") }
        var garde by remember { mutableStateOf<Fil?>(null) }
        menu?.let { garde = it }
        Feuille(d, menu != null, { menu = null }) {
            garde?.let { f ->
                Texte(f.nom, Modifier.padding(14.dp), Style.page, lignes = 1)
                if (!f.groupe && estNumero(f.nums[0])) {
                    Choix(Icones.Appeler, "Appeler") { menu = null; a.appeler(f.nums[0]) }
                    Choix(Icones.Personne, "Voir le contact") { menu = null; a.fiche(f.nums[0]) }
                }
                if (f.nonlu) Choix(Icones.Valider, "Marquer comme lu") { menu = null; boite.lu(f.id) }
                Choix(Icones.Croix, "Fermer") { menu = null }
            }
        }
    }) {
        if (!autorise) Invitation(Icones.Bulle, "Tes messages, ici", "Autorise les SMS pour les lire et en envoyer.", "Autoriser") { a.avec(*Activite.SMS, *Activite.CONTACTS, *Activite.NOTIFICATIONS) {} }
        else if (fils != null) {
            LazyColumn(Modifier.fillMaxSize(), etat, marges) {
                item("titre", 0) { Texte("Messages", Modifier.padding(start = 24.dp, top = 22.dp, bottom = 10.dp), Style.titre) }
                itemsIndexed(l, { _, f -> f.id }, { _, _ -> 1 }) { i, f ->
                    val arrive = remember { if (ouverture) i < 12 else i == 0 && q.isEmpty() && System.currentTimeMillis() - f.date < 8000 }
                    LigneFil(f, f.extrait, f.date, Modifier.animateItem(null, PLACE, null).then(if (arrive) Modifier.cascade(i) else Modifier), "f${f.id}", { menu = f }) { a.pile.ouvrir(Route.Conversation(f), "f${f.id}") }
                }
                if (trouves.isNotEmpty()) {
                    item("dans", 2) { Texte("Dans les messages", Modifier.padding(start = 24.dp, top = 18.dp, bottom = 6.dp), Style.petit, couleurs.doux, graisse = FontWeight.SemiBold) }
                    items(trouves, { it.second.cle }, { 1 }) { (f, m) -> LigneFil(f, autour(m.texte, q.trim()), m.date, Modifier, m.cle, null) { a.pile.ouvrir(Route.Conversation(f), m.cle) } }
                }
            }
            if (l.isEmpty() && trouves.isEmpty()) Invitation(Icones.Chercher, if (q.isEmpty()) "Aucun message" else "Rien trouvé", if (q.isEmpty()) "Écris le premier avec le bouton en bas à droite." else "Essaie un autre mot, un prénom ou un numéro.")
        }
    }
}

/** Le bout du message où se trouve le mot cherché. */
private fun autour(texte: String, q: String): String {
    val i = texte.indexOf(q, ignoreCase = true)
    return if (i < 28) texte.replace('\n', ' ') else "…" + texte.substring(texte.lastIndexOf(' ', i - 14).coerceAtLeast(0)).replace('\n', ' ')
}

/** Arrive du bord gauche, un peu après la ligne du dessus. */
@Composable
private fun Modifier.cascade(rang: Int): Modifier {
    val x = remember { Animatable(-1f) }
    LaunchedEffect(Unit) { attendre(rang * 26L); x.animateTo(0f, DOUX) }
    return graphicsLayer { translationX = x.value * size.width * 1.05f }
}

@Composable
private fun LigneFil(f: Fil, extrait: String, date: Long, modifier: Modifier, vol: String, tenir: (() -> Unit)?, clic: () -> Unit) {
    val a = LocalActivite.current
    val boite = a.app.boite
    val portee = rememberCoroutineScope()
    // La conversation se lit dès que le doigt se pose : elle est prête quand il se lève.
    Rangee(clic, modifier.padding(horizontal = 6.dp), tenir = tenir, toucher = {
        portee.launch(Dispatchers.IO) { if (boite.enMemoire(f.id) == null) boite.page(f.id) }
        boite.apparences.value[f.id]?.photo?.let { p -> portee.launch(Dispatchers.IO) { Medias.lire(a, p, Medias.ECRAN) } }
    }) {
        Avatar(f.nom, f.photo, Medias.VISAGE.dp, Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp), f.groupe, vol)
        Column(Modifier.padding(horizontal = 14.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Texte(f.nom, Modifier.weight(1f), Style.nom, graisse = if (f.nonlu) FontWeight.Bold else null, lignes = 1)
                Texte(remember(date) { quand(date) }, Modifier.padding(start = 10.dp), Style.mini, if (f.nonlu) couleurs.lien else couleurs.doux)
            }
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Texte(if (f.app.isEmpty()) extrait else "${f.app} : $extrait", Modifier.weight(1f), Style.petit, if (f.nonlu) couleurs.texte else couleurs.doux, 1, graisse = if (f.nonlu) FontWeight.SemiBold else null)
                if (f.nonlu) Box(Modifier.padding(start = 10.dp).arrivee(echelle = 0f).size(10.dp).background(couleurs.accent, CircleShape))
            }
        }
    }
}

// ---- À qui écrire

@Composable
fun PageNouveau(texte: String, ids: List<String>) {
    val a = LocalActivite.current
    val tous by a.app.repertoire.liste.collectAsState()
    var q by remember { mutableStateOf("") }
    val etat = rememberListe()
    val avecNumero = remember(tous) { tous?.filter { it.nums.isNotEmpty() } ?: emptyList() }
    val l = remember(avecNumero, q) { chercherPersonnes(avecNumero, q) }
    val saisi = q.filterNot(Char::isWhitespace).takeIf { it.count(Char::isDigit) >= 3 && it.all { c -> c.isDigit() || c in "+.-()" } }
    var lequel by remember { mutableStateOf<fr.echosystem.Personne?>(null) }
    val vise = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(260); vise.requestFocus() }
    LaunchedEffect(q) { etat.scrollToItem(0) }
    fun ecrire(num: String) { a.avec(*Activite.SMS) { a.pile.remplacer(Route.Conversation(a.app.boite.filPour(listOf(num)), texte, ids)) } }
    val page = LocalEntree.current
    // le bouton du crayon s'envole et s'ouvre en champ « À »
    val vol = rememberVol { t -> Rect(t.width - t.height, 0f, t.width, t.height) }
    val g = rememberGoutte()
    Ecran({ d ->
        Voile(88.dp)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp)) {
            BoutonVerre(d, Icones.Retour, "Retour", Modifier.duBord(page, x = (-80).dp)) { a.pile.fermer() }
            val accent = couleurs.accent
            Row(
                Modifier.weight(1f).then(vol.modifier()).elastique(g).height(50.dp).verre(d, teinte = couleurs.verreChamp, flou = 4.5.dp, goutte = g, cadre = vol.cadre)
                    .drawBehind { if (vol.ferme > 0f) drawRect(accent, alpha = vol.ferme) }.padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Texte("À", Modifier.padding(end = 10.dp), Style.nom, couleurs.doux)
                Champ(q, { q = it }, "Nom ou numéro", Modifier.weight(1f).focusRequester(vise), Style.nom)
                if (q.isNotEmpty()) Icone(Icones.Croix, "Effacer", Modifier.touche { q = "" }.padding(vertical = 12.dp), couleurs.doux, 20.dp)
            }
        }
        var garde by remember { mutableStateOf<fr.echosystem.Personne?>(null) }
        lequel?.let { garde = it }
        Feuille(d, lequel != null, { lequel = null }) { garde?.nums?.forEach { n -> Choix(Icones.Bulle, joliNumero(n)) { lequel = null; ecrire(n) } } }
    }) {
        ListeContacts(l, etat, margesPage(20.dp, 80.dp), q.isEmpty(), if (saisi != null) 1 else 0, {
            if (saisi != null) item(contentType = 0) { Choix(Icones.Envoyer, "Écrire au ${joliNumero(saisi)}", couleur = couleurs.lien) { ecrire(saisi) } }
        }) { p, _ -> if (p.nums.size == 1) ecrire(p.nums[0]) else lequel = p }
    }
}

// ---- La conversation

/** Un message prêt à dessiner : ce qui dépend de ses voisins est déjà décidé. */
@Immutable
data class Rang(val m: Message, val moment: String?, val colleHaut: Boolean, val colleBas: Boolean, val auteur: Boolean, val gros: Boolean)

private const val PROCHE = 3 * 60_000L
private const val PAUSE = 45 * 60_000L

/** l va du plus récent au plus ancien. */
fun ranger(l: List<Message>): List<Rang> = l.mapIndexed { i, m ->
    val vieux = l.getOrNull(i + 1)
    val jeune = l.getOrNull(i - 1)
    fun pause(a: Message?, b: Message) = a == null || b.date - a.date > PAUSE || !memeJour(a.date, b.date)
    fun colle(a: Message, b: Message) = a.moi == b.moi && a.de == b.de && b.date - a.date < PROCHE && !pause(a, b)
    val haut = vieux != null && colle(vieux, m)
    Rang(m, if (pause(vieux, m)) moment(m.date) else null, haut, jeune != null && colle(m, jeune), !m.moi && m.de.isNotEmpty() && !haut, m.pieces.isEmpty() && queDesEmojis(m.texte))
}

fun queDesEmojis(t: String): Boolean {
    if (t.isBlank() || t.length > 24) return false
    var n = 0
    var i = 0
    while (i < t.length) {
        val c = t.codePointAt(i)
        i += Character.charCount(c)
        when {
            c == 0x200D || c == 0xFE0F || c in 0x1F3FB..0x1F3FF || Character.isWhitespace(c) -> Unit
            c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c in 0x2B00..0x2BFF || c in 0x2300..0x23FF -> n++
            else -> return false
        }
    }
    return n in 1..6
}

private class EtatConversation(private val boite: Boite, private val fil: Long) {
    var rangs by mutableStateOf<List<Rang>>(emptyList())
        private set
    var lue by mutableStateOf(false)
        private set
    /** Les bulles du début sont arrivées : celles qu'on fait défiler ensuite sont déjà à leur place. */
    var posee = false
    /** Ceux qui viennent d'arriver : ils entrent en rebondissant, une seule fois. */
    val neufs = HashSet<String>()
    private var messages = emptyList<Message>()
    private var suite = false
    private var occupe = false

    init { boite.enMemoire(fil)?.let { messages = it.liste; suite = it.suite; rangs = ranger(it.liste); lue = true } }

    /** Relit le bas de la conversation. Renvoie vrai si un message vient de s'y ajouter. */
    suspend fun relire(): Boolean {
        val (p, l, r) = withContext(Dispatchers.IO) {
            val p = boite.page(fil)
            val cles = p.liste.mapTo(HashSet()) { it.cle }
            val bas = p.liste.lastOrNull()?.date ?: 0
            val l = p.liste + messages.filter { it.date <= bas && it.cle !in cles && !it.cle.startsWith("a") }
            Triple(p, l, ranger(l))
        }
        val avant = messages.firstOrNull()?.cle
        val neuf = lue && l.isNotEmpty() && l[0].cle != avant && messages.none { it.cle == l[0].cle }
        if (neuf) l.takeWhile { it.cle != avant }.take(3).forEach { neufs += it.cle }
        if (messages.size <= p.liste.size) suite = p.suite
        messages = l
        rangs = r
        lue = true
        return neuf
    }

    suspend fun plus() {
        if (!suite || occupe) return
        occupe = true
        val (p, l, r) = withContext(Dispatchers.IO) {
            val p = boite.page(fil, messages.last().date)
            val l = (messages + p.liste).distinctBy { it.cle }
            Triple(p, l, ranger(l))
        }
        suite = p.suite && l.size > messages.size
        messages = l
        rangs = r
        occupe = false
    }
}

/** Une conversation, dans la couleur et sur le fond qu'on lui a choisis. */
@Composable
fun PageConversation(depart: Fil, texte: String = "", ids: List<String> = emptyList()) {
    val apparences by LocalActivite.current.app.boite.apparences.collectAsState()
    val allure = apparences[depart.id] ?: Apparence()
    Teinte(allure.couleur, allure.fond.isNotEmpty(), allure.sombre ?: couleurs.nuit) { Discussion(depart, texte, ids, allure) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Discussion(depart: Fil, texte: String, ids: List<String>, allure: Apparence) {
    val a = LocalActivite.current
    val boite = a.app.boite
    val fils by boite.fils.collectAsState()
    val f = remember(fils) { fils?.firstOrNull { it.id == depart.id } } ?: depart
    val version by boite.version.collectAsState()
    val etat = remember { EtatConversation(boite, depart.id) }
    val liste = rememberListe()
    val portee = rememberCoroutineScope()
    val densite = LocalDensity.current
    var ouverte by remember { mutableStateOf<Pair<Piece, Rect?>?>(null) }
    var echec by remember { mutableStateOf<Message?>(null) }
    var plus by remember { mutableStateOf<Piece?>(null) }
    var habiller by remember { mutableStateOf(false) }
    LaunchedEffect(a.aHabiller) { if (a.aHabiller == depart.id) { a.aHabiller = null; delay(300); habiller = true } }
    val lecture = rememberLecture()
    /** Agit sur une pièce jointe en arrière-plan, et dit ce qui n'a pas marché. */
    fun agir(f: suspend () -> Unit) = portee.launch { runCatching { f() }.onFailure { a.dire(it.message ?: "Ce fichier n'est plus lisible.") } }
    fun ailleurs(p: Piece) = agir { a.lancer(withContext(Dispatchers.IO) { Medias.ouvrir(a, p) }, "Aucune appli n'ouvre ce type de fichier.") }
    var basH by remember { mutableIntStateOf(with(densite) { 74.dp.roundToPx() }) }
    val rcs by produceState(false, version) { value = withContext(Dispatchers.IO) { boite.parNotification(depart.id) } }

    LaunchedEffect(version, a.autorisations) {
        val enBas = liste.firstVisibleItemIndex == 0
        if (etat.relire() && (enBas || etat.rangs[0].m.moi)) liste.requestScrollToItem(0)
        if (a.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) boite.lu(depart.id)
    }
    val finDeListe by remember { derivedStateOf { (liste.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= etat.rangs.size - 12 } }
    LaunchedEffect(finDeListe, etat.rangs.size) { if (finDeListe && etat.lue) etat.plus() }

    val barres = WindowInsets.systemBars.asPaddingValues()
    val clavier = WindowInsets.ime
    val navigation = WindowInsets.navigationBars
    val clavierVise = with(densite) { WindowInsets.imeAnimationTarget.getBottom(this).toDp() }
    val page = LocalEntree.current
    LaunchedEffect(etat.lue) { if (etat.lue) { delay(80); etat.posee = true } }
    // la photo de la liste s'envole et s'ouvre en en-tête
    val vol = rememberVol { Rect(6.dp.toPx(), 6.dp.toPx(), 44.dp.toPx(), 44.dp.toPx()) }
    val gEntete = rememberGoutte()
    val gChamp = rememberGoutte()
    val champ = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // l'heure et la batterie restent lisibles sur une photo, tant qu'aucune page ne la recouvre
    if (allure.photo != null && (a.pile.page as? Route.Conversation)?.fil?.id == depart.id) {
        val clair = !couleurs.nuit
        DisposableEffect(clair) {
            val barres = WindowCompat.getInsetsController(a.window, a.window.decorView)
            val avant = barres.isAppearanceLightStatusBars
            barres.isAppearanceLightStatusBars = clair
            barres.isAppearanceLightNavigationBars = clair
            onDispose { barres.isAppearanceLightStatusBars = avant; barres.isAppearanceLightNavigationBars = avant }
        }
    }
    // le fond choisi, que le haut de l'écran et le verre montrent à leur tour
    val papier = rememberDecor(LocalFond.current)
    var touche by remember { mutableStateOf(Offset(300f, 0f)) }
    val teinteHaut = if (allure.photo != null) couleurs.verreChamp else couleurs.verre // une photo peut être sombre ou chargée : le nom doit rester lisible
    // Toute la page monte avec le clavier, sans rien remesurer.
    val monte = Modifier.offset { IntOffset(0, -maxOf(0, clavier.getBottom(this) - navigation.getBottom(this))) }

    Ecran({ d ->
        Voile(88.dp, papier)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            BoutonVerre(d, Icones.Retour, "Retour", Modifier.duBord(page, x = (-80).dp), teinte = teinteHaut) { a.pile.fermer() }
            Box(Modifier.weight(1f), Alignment.Center) {
                val seul = !f.groupe && f.app.isEmpty()
                Row(
                    vol.modifier().fluide(gEntete, tenir = { habiller = true }) { if (seul) a.fiche(f.nums[0], "e${f.id}") else habiller = true }.height(50.dp).verre(d, teinte = teinteHaut, goutte = gEntete, cadre = vol.cadre).padding(start = 6.dp, end = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(f.nom, f.photo, 38.dp, groupe = f.groupe, vol = "e${f.id}")
                    Texte(f.nom, Modifier.padding(start = 10.dp), Style.nom, graisse = FontWeight.SemiBold, lignes = 1)
                }
            }
            if (!f.groupe && f.app.isEmpty() && estNumero(f.nums[0])) BoutonVerre(d, Icones.Appeler, "Appeler", Modifier.duBord(page, x = 80.dp), teinte = teinteHaut) { a.appeler(f.nums[0]) }
            else BoutonVerre(d, Icones.Palette, "Couleur et fond", Modifier.duBord(page, x = 80.dp), teinte = teinteHaut) { habiller = true }
        }
        val remonte by remember { derivedStateOf { liste.firstVisibleItemIndex > 6 } }
        val bas = animateFloatAsState(if (remonte) 1f else 0f, REBOND, label = "bas")
        // il sort de derrière le champ
        BoutonVerre(d, Icones.Bas, "Revenir en bas", Modifier.align(Alignment.BottomEnd).navigationBarsPadding().then(monte).padding(end = 14.dp, bottom = with(densite) { basH.toDp() } + 8.dp)
            .graphicsLayer { translationY = (1f - bas.value) * 170.dp.toPx() }, 44.dp, actif = remonte) { portee.launch { liste.animateScrollToItem(0) } }
        Redaction(
            d, f, if (rcs) if (f.app.isEmpty()) "Message RCS" else "Répondre sur ${f.app}" else if (f.groupe) "MMS au groupe" else "SMS", f.app.isEmpty(), texte, ids,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().then(monte).duBord(page, y = 150.dp), gChamp, { champ[0] = it }, { basH = it },
        ) { t, p ->
            portee.launch(Dispatchers.IO) { boite.ecrire(f, t, p) }
            gChamp.secouer(0f, 3800f) // le champ recule sous l'élan de la bulle
        }
        var garde by remember { mutableStateOf<Message?>(null) }
        echec?.let { garde = it }
        Feuille(d, echec != null, { echec = null }) {
            garde?.let { m ->
                Texte("Message non envoyé", Modifier.padding(start = 14.dp, top = 12.dp), Style.page)
                Texte(m.erreur ?: "Le réseau l'a refusé.", Modifier.padding(14.dp, 6.dp), couleur = couleurs.doux)
                Choix(Icones.Envoyer, "Renvoyer") { echec = null; portee.launch(Dispatchers.IO) { boite.reessayer(f, m) } }
                if (m.cle.startsWith("a")) Choix(Icones.Poubelle, "Supprimer", couleur = couleurs.rouge) { echec = null; boite.abandonner(m) }
            }
        }
        Feuille(d, plus != null, { plus = null }) {
            var gardee by remember { mutableStateOf(Piece("", "")) }
            plus?.let { gardee = it }
            Choix(Icones.Ailleurs, "Ouvrir avec une autre appli") { plus = null; ailleurs(gardee) }
            Choix(Icones.Partager, "Partager") { plus = null; agir { a.lancer(withContext(Dispatchers.IO) { Medias.partager(a, gardee) }) } }
            if (Build.VERSION.SDK_INT >= 29) Choix(Icones.Enregistrer, "Enregistrer sur le téléphone") { plus = null; agir { withContext(Dispatchers.IO) { Medias.enregistrer(a, gardee) }; a.dire("Enregistré dans les téléchargements") } }
        }
        Feuille(d, habiller, { habiller = false }) { ChoixAllure(f, allure) { touche = it } }
        ouverte?.let { (p, r) -> Visionneuse(p, r) { ouverte = null } }
    }) {
        Box(Modifier.fillMaxSize().decor(papier)) { Papier(allure) { touche } }
        LazyColumn(
            Modifier.fillMaxSize().then(monte), liste, reverseLayout = true,
            contentPadding = PaddingValues(10.dp, barres.calculateTopPadding() + 78.dp + clavierVise, 10.dp, barres.calculateBottomPadding() + with(densite) { basH.toDp() } + 6.dp),
        ) {
            itemsIndexed(etat.rangs, { _, r -> r.m.cle }, { _, r -> if (r.m.pieces.isEmpty()) 0 else 1 }) { i, r ->
                val neuf = remember { etat.neufs.remove(r.m.cle) }
                LigneMessage(r, neuf, Modifier.vague(page, i, remember { !etat.posee && !neuf }) { i - liste.firstVisibleItemIndex }, { champ[0] }, lecture, allure.fond.isNotEmpty(), { p, ou ->
                    when {
                        p.image || p.video -> { lecture.pause(); ouverte = p to ou }
                        p.pdf || p.texte -> a.pile.ouvrir(Route.Document(p), "p${p.id}")
                        else -> ailleurs(p)
                    }
                }, { plus = it }) { echec = r.m }
            }
        }
        if (etat.lue && etat.rangs.isEmpty()) Invitation(Icones.Bulle, "Dis bonjour", "Ce sera ton premier message à ${f.nom}.")
    }
}

private fun forme(moi: Boolean, haut: Boolean, bas: Boolean): Shape {
    val h = if (haut) 7.dp else 21.dp
    val b = if (bas) 7.dp else 21.dp
    return if (moi) RoundedCornerShape(21.dp, h, b, 21.dp) else RoundedCornerShape(h, 21.dp, 21.dp, b)
}
private val FORMES = Array(8) { forme(it and 1 != 0, it and 2 != 0, it and 4 != 0) }

/**
 * Les bulles suivent la page chacune avec un peu de retard sur celle du dessous, à l'arrivée comme au départ.
 * [visible] : combien de bulles la séparent du bas de l'écran.
 */
@Composable
private fun Modifier.vague(page: Entree<*>?, rang: Int, arrive: Boolean, visible: () -> Int): Modifier {
    if (page == null) return this
    val x = remember { Animatable(if (arrive) 1f else 0f) }
    LaunchedEffect(page.part) {
        if (page.part) { attendre(visible().coerceIn(0, 14) * 16L); x.animateTo(1f, DOUX) }
        else if (x.value != 0f) { attendre(30 + rang.coerceAtMost(14) * 22L); x.animateTo(0f, DOUX) }
    }
    return graphicsLayer { translationX = (x.value - page.x.value) * page.largeur }
}

@Composable
private fun LazyItemScope.LigneMessage(
    r: Rang, neuf: Boolean, modifier: Modifier, champ: () -> LayoutCoordinates?, lecture: Lecture, motif: Boolean, ouvrir: (Piece, Rect?) -> Unit, plus: (Piece) -> Unit, echec: () -> Unit,
) {
    val a = LocalActivite.current
    val m = r.m
    // Un nouveau message : le mien part du champ, sous le verre, et rejoint sa place en courbe ; celui de l'autre surgit de son coin.
    val ex = remember { Animatable(if (neuf) 1f else 0f) }
    val ey = remember { Animatable(if (neuf) 1f else 0f) }
    var ici: LayoutCoordinates? by remember { mutableStateOf(null) }
    if (neuf) LaunchedEffect(Unit) {
        if (m.moi) { launch { ex.animateTo(0f, LANCER) }; attendre(60); ey.animateTo(0f, DOUX) }
        else { attendre(40); ex.animateTo(0f, REBOND) }
    }
    val f = FORMES[(if (m.moi) 1 else 0) or (if (r.colleHaut) 2 else 0) or (if (r.colleBas) 4 else 0)]
    Column(
        Modifier.animateItem(null, PLACE, null).then(modifier).fillMaxWidth().padding(top = if (r.colleHaut) 2.dp else 9.dp),
        horizontalAlignment = if (m.moi) Alignment.End else Alignment.Start,
    ) {
        // sur un fond d'écran, ce qui n'est pas dans une bulle a sa propre étiquette
        val etiquette = if (motif) Modifier.background(couleurs.carte, CircleShape).padding(10.dp, 4.dp) else Modifier
        if (r.moment != null) Texte(r.moment, Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp, bottom = 9.dp).then(etiquette), Style.mini, couleurs.doux)
        if (r.auteur) Texte(m.de, Modifier.padding(start = if (motif) 0.dp else 14.dp, bottom = 3.dp).then(etiquette), Style.mini, teintes(m.de, couleurs.nuit).second)
        Column(
            (if (neuf) Modifier.onGloballyPositioned { ici = it } else Modifier).graphicsLayer {
                if (ex.value == 0f && ey.value == 0f) return@graphicsLayer
                val c = champ()?.takeIf { it.isAttached }
                val moi = ici?.takeIf { it.isAttached }
                if (!m.moi) {
                    transformOrigin = TransformOrigin(0f, 1f)
                    (1f - ex.value).coerceAtLeast(0f).let { scaleX = it; scaleY = it }
                } else if (c != null && moi != null) {
                    val d = moi.localPositionOf(c, Offset.Zero)
                    translationX = (d.x + 6.dp.toPx()) * ex.value
                    translationY = (d.y + (c.size.height - size.height) / 2) * ey.value
                } else alpha = 0f // pas encore mesuré
            },
            Arrangement.spacedBy(2.dp), if (m.moi) Alignment.End else Alignment.Start,
        ) {
            for (p in m.pieces) when {
                p.image -> Photo(p, f, ouvrir)
                p.video -> Video(p, remember(p) { mesure(p) }, f, ouvrir)
                p.son -> Son(p, m.moi, f, lecture) { plus(p) }
                else -> Fichier(p, m.moi, f, { plus(p) }) { ouvrir(p, null) }
            }
            if (m.texte.isNotEmpty()) {
                if (r.gros) Texte(m.texte, Modifier.padding(horizontal = 6.dp), taille = 42.sp, style = Style.corps.copy(lineHeight = 52.sp))
                else TexteAjuste(
                    lierTexte(m.texte, m.moi), Modifier.widthIn(max = 300.dp).background(if (m.moi) couleurs.accent else couleurs.carte, f)
                        .pointerInput(m.texte) { detectTapGestures(onLongPress = { a.copier(m.texte) }) }.padding(14.dp, 9.dp),
                    couleur = if (m.moi) Color.White else couleurs.texte,
                )
            }
        }
        when (m.sens) {
            Sens.ENCOURS -> Texte("Envoi…", Modifier.arrivee(echelle = 0f, retard = 200).padding(end = 6.dp, top = 3.dp).then(etiquette), Style.mini, couleurs.doux)
            Sens.ECHEC -> Texte("Non envoyé. Appuie pour réessayer.", Modifier.touche(clic = echec).padding(6.dp, 4.dp).then(etiquette), Style.mini, couleurs.rouge)
            else -> Unit
        }
    }
}

private val LIENS = Regex("""https?://[^\s<>"]+|www\.[^\s<>"]+\.[^\s<>"]+|[\w.+-]+@[\w-]+\.[\w.-]+|(?<![\d+])(?:\+\d{2,3}|0)[\s.-]?\d(?:[\s.-]?\d{2}){4}(?!\d)""")

/** Rend cliquables les liens, les adresses e-mail et les numéros. */
@Composable
private fun lierTexte(t: String, moi: Boolean): AnnotatedString {
    val a = LocalActivite.current
    val couleur = if (moi) Color.White else couleurs.lien
    return remember(t, couleur) {
        val style = TextLinkStyles(SpanStyle(color = couleur, textDecoration = TextDecoration.Underline))
        val b = AnnotatedString.Builder(t)
        for (x in LIENS.findAll(t)) {
            val v = x.value.trimEnd('.', ',', ')', '!', '?', ';', ':')
            val lien = when {
                v.startsWith("http") -> LinkAnnotation.Url(v, style)
                v.startsWith("www.") -> LinkAnnotation.Url("https://$v", style)
                '@' in v -> LinkAnnotation.Url("mailto:$v", style)
                else -> LinkAnnotation.Clickable("numero", style) { a.fiche(v) }
            }
            if (lien is LinkAnnotation.Url) b.addLink(lien, x.range.first, x.range.first + v.length)
            else if (lien is LinkAnnotation.Clickable) b.addLink(lien, x.range.first, x.range.first + v.length)
        }
        b.toAnnotatedString()
    }
}

/** La taille d'une photo dans la conversation, pour que rien ne saute quand elle arrive. */
private fun mesure(p: Piece): Pair<Float, Float> {
    if (p.l == 0 || p.h == 0) return 220f to 220f
    val k = minOf(260f / p.l, 330f / p.h)
    return maxOf(110f, p.l * k) to maxOf(90f, p.h * k)
}

@Composable
private fun Photo(p: Piece, f: Shape, ouvrir: (Piece, Rect?) -> Unit) {
    val (l, h) = remember(p) { mesure(p) }
    val i = image(p.id, Medias.COTE)
    val ou = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(Modifier.touche(enfonce = .97f) { ouvrir(p, ou[0]?.takeIf { it.isAttached }?.boundsInRoot()) }.onGloballyPositioned { ou[0] = it }.size(l.dp, h.dp).clip(f).background(couleurs.carte)) {
        if (i != null) Image(i, "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun Fichier(p: Piece, moi: Boolean, f: Shape, tenir: () -> Unit, clic: () -> Unit) {
    val encre = if (moi) Color.White else couleurs.texte
    Row(Modifier.touche(enfonce = .97f, tenir = tenir, clic = clic).widthIn(max = 280.dp).background(if (moi) couleurs.accent else couleurs.carte, f).padding(14.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icone(if ("vcard" in p.type) Icones.Personne else if (p.texte) Icones.Texte else Icones.Fichier, null, if (p.pdf || p.texte) Modifier.envolable("p${p.id}") else Modifier, encre, 24.dp)
        Column(Modifier.padding(start = 12.dp)) {
            Texte(p.nature, style = Style.nom, couleur = encre, lignes = 1)
            if (p.nom.isNotEmpty()) Texte(p.nom, style = Style.mini, couleur = encre.copy(alpha = .8f), lignes = 1)
        }
    }
}

// ---- Écrire

@Composable
private fun Redaction(
    d: Decor, f: Fil, indice: String, pieces: Boolean, depart: String, ids: List<String>, modifier: Modifier, g: Goutte, placer: (LayoutCoordinates) -> Unit, mesurer: (Int) -> Unit,
    envoyer: (String, List<String>) -> Unit,
) {
    val a = LocalActivite.current
    var t by remember { mutableStateOf(depart.ifEmpty { BROUILLONS[f.id] ?: "" }) }
    val joints = remember { mutableStateListOf<String>().apply { addAll(ids) } }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(t) { if (t.isBlank()) BROUILLONS.remove(f.id) else BROUILLONS[f.id] = t }
    fun joindre(l: List<Uri>) { joints += l.map(Uri::toString).filter { it !in joints } }
    val photos = rememberLauncherForActivityResult(PickMultipleVisualMedia(10)) { joindre(it) }
    val fichiers = rememberLauncherForActivityResult(OpenMultipleDocuments()) { joindre(it) }
    var cliche by remember { mutableStateOf<Uri?>(null) }
    val photo = rememberLauncherForActivityResult(TakePicture()) { oui -> if (oui) joindre(listOfNotNull(cliche)) }
    val plein = t.isNotBlank() || joints.isNotEmpty()
    val envoi = animateFloatAsState(if (plein) 1f else 0f, REBOND, label = "envoi")
    val tourne = animateFloatAsState(if (menu) 1f else 0f, REBOND, label = "menu")
    val menuLa by remember { derivedStateOf { tourne.value > .01f } }
    BackHandler(menu) { menu = false }

    Box(modifier.fillMaxWidth()) {
        // Le panneau sort du bouton + comme une goutte qui s'étire.
        if (menu || menuLa) Column(
            Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 10.dp)
                .graphicsLayer { (1f + (tourne.value - 1f).coerceAtLeast(0f)).let { scaleX = it; scaleY = it }; transformOrigin = TransformOrigin(.1f, .9f) }
                .width(250.dp).verre(d, teinte = couleurs.fond.copy(alpha = .5f), flou = 8.dp, ombre = 16.dp, cadre = { t ->
                    val v = tourne.value.coerceIn(0f, 1f)
                    RoundRect(lerp(Rect(0f, t.height - 52.dp.toPx(), 52.dp.toPx(), t.height), Rect(0f, 0f, t.width, t.height - 62.dp.toPx()), v), CornerRadius((26 + 4 * v).dp.toPx()))
                })
                .padding(8.dp).padding(bottom = 62.dp).graphicsLayer { (.5f + .5f * tourne.value).let { scaleX = it; scaleY = it }; transformOrigin = TransformOrigin(0f, 1f) },
        ) {
            Choix(Icones.Image, "Photos et vidéos") { menu = false; photos.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)) }
            Choix(Icones.Photo, "Appareil photo") {
                menu = false
                a.avec(Manifest.permission.CAMERA) {
                    val uri = Medias.fichier(a, "photo.jpg").second
                    cliche = uri
                    runCatching { photo.launch(uri) }.onFailure { a.dire("Aucun appareil photo trouvé.") }
                }
            }
            Choix(Icones.Fichier, "Fichier") { menu = false; fichiers.launch(arrayOf("*/*")) }
        }
        Column(Modifier.align(Alignment.BottomCenter).onSizeChanged { mesurer(it.height) }.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            if (joints.isNotEmpty()) LazyRow(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(joints, { it }) { id ->
                    Box(Modifier.animateItem(null, PLACE, null).arrivee(y = 100.dp).size(84.dp).clip(RoundedCornerShape(20.dp)).background(couleurs.appui), Alignment.Center) {
                        val i = image(id.takeIf { remember(id) { Medias.type(a, id).let { t -> t.startsWith("image/") || t.startsWith("video/") } } }, 260)
                        if (i != null) Image(i, "Pièce jointe", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icone(Icones.Fichier, null, couleur = couleurs.doux)
                            Texte(remember(id) { Medias.nom(a, id) }, Modifier.padding(top = 6.dp), Style.mini, couleurs.doux, 1, TextAlign.Center)
                        }
                        Icone(Icones.Croix, "Retirer", Modifier.align(Alignment.TopEnd).touche { joints -= id }.padding(5.dp).background(Color(0xB3000000), CircleShape).padding(5.dp), Color.White, 15.dp)
                    }
                }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                if (pieces) BoutonVerre(d, Icones.Plus, "Ajouter une pièce jointe", taille = 52.dp, dessin = Modifier.graphicsLayer { rotationZ = tourne.value * 45f }) { menu = !menu }
                Row(
                    Modifier.weight(1f).onGloballyPositioned(placer).elastique(g).heightIn(min = 52.dp).verre(d, RoundedCornerShape(26.dp), couleurs.verreChamp, 4.5.dp, goutte = g).padding(start = 19.dp, end = 6.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Champ(t, { t = it }, if (joints.isEmpty()) indice else "MMS", Modifier.weight(1f).padding(vertical = 14.5.dp), lignes = 6, options = KeyboardOptions(KeyboardCapitalization.Sentences))
                    Box(
                        Modifier.padding(bottom = 6.dp).graphicsLayer { translationX = (1f - envoi.value) * 52.dp.toPx(); rotationZ = (1f - envoi.value) * 90f }
                            .touche(plein) { envoyer(t.trim(), joints.toList()); t = ""; joints.clear(); menu = false }.size(40.dp).gel(couleurs.accent),
                        Alignment.Center,
                    ) { Icone(Icones.Envoyer, "Envoyer", couleur = Color.White, taille = 22.dp) }
                }
            }
        }
    }
}

/** Ce qu'on écrivait dans chaque conversation, tant que l'appli vit. */
private val BROUILLONS = HashMap<Long, String>()
