package fr.echosystem.ui

import android.Manifest
import android.net.Uri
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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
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
import androidx.lifecycle.Lifecycle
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

private val PLACE = spring(.72f, 420f, IntOffset.VisibilityThreshold)

// ---- La liste

@Composable
fun AccueilMessages() {
    val a = LocalActivite.current
    val boite = a.app.boite
    val fils by boite.fils.collectAsState()
    var q by remember { mutableStateOf("") }
    val etat = rememberLazyListState()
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

    Ecran({ d ->
        Voile()
        if (autorise) BarreRecherche(d, q, { q = it }, "Chercher", Icones.Crayon, "Nouveau message") { a.pile.ouvrir(Route.Nouveau()) }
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
                items(l, { it.id }, { 1 }) { f ->
                    LigneFil(f, f.extrait, f.date, Modifier.animateItem(null, PLACE, null), { menu = f }) { a.pile.ouvrir(Route.Conversation(f)) }
                }
                if (trouves.isNotEmpty()) {
                    item("dans", 2) { Texte("Dans les messages", Modifier.padding(start = 24.dp, top = 18.dp, bottom = 6.dp), Style.petit, couleurs.doux, graisse = FontWeight.SemiBold) }
                    items(trouves, { it.second.cle }, { 1 }) { (f, m) -> LigneFil(f, autour(m.texte, q.trim()), m.date, Modifier, null) { a.pile.ouvrir(Route.Conversation(f)) } }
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

@Composable
private fun LigneFil(f: Fil, extrait: String, date: Long, modifier: Modifier, tenir: (() -> Unit)?, clic: () -> Unit) =
    Rangee(clic, modifier.padding(horizontal = 6.dp), tenir = tenir) {
        Avatar(f.nom, f.photo, Medias.VISAGE.dp, Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp), f.groupe)
        Column(Modifier.padding(horizontal = 14.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Texte(f.nom, Modifier.weight(1f), Style.nom, graisse = if (f.nonlu) FontWeight.Bold else null, lignes = 1)
                Texte(remember(date) { quand(date) }, Modifier.padding(start = 10.dp), Style.mini, if (f.nonlu) couleurs.lien else couleurs.doux)
            }
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Texte(if (f.app.isEmpty()) extrait else "${f.app} : $extrait", Modifier.weight(1f), Style.petit, if (f.nonlu) couleurs.texte else couleurs.doux, 1, graisse = if (f.nonlu) FontWeight.SemiBold else null)
                if (f.nonlu) Box(Modifier.padding(start = 10.dp).size(10.dp).background(couleurs.accent, CircleShape))
            }
        }
    }

// ---- À qui écrire

@Composable
fun PageNouveau(texte: String, ids: List<String>) {
    val a = LocalActivite.current
    val tous by a.app.repertoire.liste.collectAsState()
    var q by remember { mutableStateOf("") }
    val etat = rememberLazyListState()
    val avecNumero = remember(tous) { tous?.filter { it.nums.isNotEmpty() } ?: emptyList() }
    val l = remember(avecNumero, q) { chercherPersonnes(avecNumero, q) }
    val saisi = q.filterNot(Char::isWhitespace).takeIf { it.count(Char::isDigit) >= 3 && it.all { c -> c.isDigit() || c in "+.-()" } }
    var lequel by remember { mutableStateOf<fr.echosystem.Personne?>(null) }
    val vise = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(260); vise.requestFocus() }
    LaunchedEffect(q) { etat.scrollToItem(0) }
    fun ecrire(num: String) { a.avec(*Activite.SMS) { a.pile.remplacer(Route.Conversation(a.app.boite.filPour(listOf(num)), texte, ids)) } }
    Ecran({ d ->
        Voile(88.dp)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp)) {
            BoutonVerre(d, Icones.Retour, "Retour") { a.pile.fermer() }
            Row(Modifier.weight(1f).height(50.dp).verre(d).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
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
        }) { p -> if (p.nums.size == 1) ecrire(p.nums[0]) else lequel = p }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PageConversation(depart: Fil, texte: String = "", ids: List<String> = emptyList()) {
    val a = LocalActivite.current
    val boite = a.app.boite
    val fils by boite.fils.collectAsState()
    val f = remember(fils) { fils?.firstOrNull { it.id == depart.id } } ?: depart
    val version by boite.version.collectAsState()
    val etat = remember { EtatConversation(boite, depart.id) }
    val liste = rememberLazyListState()
    val portee = rememberCoroutineScope()
    val densite = LocalDensity.current
    var ouverte by remember { mutableStateOf<Pair<Piece, Rect?>?>(null) }
    var echec by remember { mutableStateOf<Message?>(null) }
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
    // Toute la page monte avec le clavier, sans rien remesurer.
    val monte = Modifier.offset { IntOffset(0, -maxOf(0, clavier.getBottom(this) - navigation.getBottom(this))) }

    Ecran({ d ->
        Voile(88.dp)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            BoutonVerre(d, Icones.Retour, "Retour", Modifier.arrivee(x = 40.dp)) { a.pile.fermer() }
            Box(Modifier.weight(1f), Alignment.Center) {
                Row(Modifier.arrivee(x = 70.dp).touche(!f.groupe && f.app.isEmpty(), 1.06f) { a.fiche(f.nums[0]) }.height(50.dp).verre(d).padding(start = 6.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(f.nom, f.photo, 38.dp, groupe = f.groupe)
                    Texte(f.nom, Modifier.padding(start = 10.dp), Style.nom, graisse = FontWeight.SemiBold, lignes = 1)
                }
            }
            if (!f.groupe && f.app.isEmpty() && estNumero(f.nums[0])) BoutonVerre(d, Icones.Appeler, "Appeler", Modifier.arrivee(x = 100.dp)) { a.appeler(f.nums[0]) }
            else Spacer(Modifier.width(50.dp))
        }
        val remonte by remember { derivedStateOf { liste.firstVisibleItemIndex > 6 } }
        val bas = animateFloatAsState(if (remonte) 1f else 0f, REBOND, label = "bas")
        BoutonVerre(d, Icones.Bas, "Revenir en bas", Modifier.align(Alignment.BottomEnd).navigationBarsPadding().then(monte).padding(end = 14.dp, bottom = with(densite) { basH.toDp() } + 8.dp)
            .graphicsLayer { scaleX = bas.value; scaleY = bas.value }, 44.dp, actif = remonte) { portee.launch { liste.animateScrollToItem(0) } }
        Redaction(
            d, f, if (rcs) if (f.app.isEmpty()) "Message RCS" else "Répondre sur ${f.app}" else if (f.groupe) "MMS au groupe" else "SMS", f.app.isEmpty(), texte, ids,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().then(monte), { basH = it },
        ) { t, p -> portee.launch(Dispatchers.IO) { boite.ecrire(f, t, p) } }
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
        ouverte?.let { (p, r) -> Visionneuse(p, r) { ouverte = null } }
    }) {
        LazyColumn(
            Modifier.fillMaxSize().then(monte), liste, reverseLayout = true,
            contentPadding = PaddingValues(10.dp, barres.calculateTopPadding() + 78.dp + clavierVise, 10.dp, barres.calculateBottomPadding() + with(densite) { basH.toDp() } + 6.dp),
        ) {
            items(etat.rangs, { it.m.cle }, { if (it.m.pieces.isEmpty()) 0 else 1 }) { r ->
                LigneMessage(r, remember { etat.neufs.remove(r.m.cle) }, { p, ou ->
                    if (p.image) ouverte = p to ou else portee.launch { runCatching { withContext(Dispatchers.IO) { Medias.ouvrir(a, p) } }.onSuccess { a.lancer(it, "Aucune appli n'ouvre ce type de fichier.") }.onFailure { a.dire("Ce fichier n'est plus lisible.") } }
                }) { echec = r.m }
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

@Composable
private fun LazyItemScope.LigneMessage(r: Rang, neuf: Boolean, ouvrir: (Piece, Rect?) -> Unit, echec: () -> Unit) {
    val a = LocalActivite.current
    val m = r.m
    val entree = remember { Animatable(if (neuf) 1f else 0f) }
    if (neuf) LaunchedEffect(Unit) { entree.animateTo(0f, REBOND) }
    val f = FORMES[(if (m.moi) 1 else 0) or (if (r.colleHaut) 2 else 0) or (if (r.colleBas) 4 else 0)]
    Column(
        Modifier.animateItem(null, PLACE, null).fillMaxWidth().padding(top = if (r.colleHaut) 2.dp else 9.dp),
        horizontalAlignment = if (m.moi) Alignment.End else Alignment.Start,
    ) {
        if (r.moment != null) Texte(r.moment, Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp, bottom = 9.dp), Style.mini, couleurs.doux)
        if (r.auteur) Texte(m.de, Modifier.padding(start = 14.dp, bottom = 3.dp), Style.mini, teintes(m.de, couleurs.nuit).second)
        Column(
            Modifier.graphicsLayer {
                translationY = entree.value * 64.dp.toPx()
                (1f - .22f * entree.value).let { scaleX = it; scaleY = it }
                transformOrigin = TransformOrigin(if (m.moi) 1f else 0f, 1f)
            },
            Arrangement.spacedBy(2.dp), if (m.moi) Alignment.End else Alignment.Start,
        ) {
            for (p in m.pieces) if (p.image) Photo(p, f, ouvrir) else Fichier(p, m.moi, f) { ouvrir(p, null) }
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
            Sens.ENCOURS -> Texte("Envoi…", Modifier.padding(end = 6.dp, top = 3.dp), Style.mini, couleurs.doux)
            Sens.ECHEC -> Texte("Non envoyé. Appuie pour réessayer.", Modifier.touche(clic = echec).padding(6.dp, 4.dp), Style.mini, couleurs.rouge)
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
private fun Fichier(p: Piece, moi: Boolean, f: Shape, clic: () -> Unit) {
    val encre = if (moi) Color.White else couleurs.texte
    Row(Modifier.touche(enfonce = .97f, clic = clic).widthIn(max = 280.dp).background(if (moi) couleurs.accent else couleurs.carte, f).padding(14.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icone(if (p.type.startsWith("video/")) Icones.Reprendre else if (p.type.startsWith("audio/")) Icones.Micro else if ("vcard" in p.type) Icones.Personne else Icones.Fichier, null, couleur = encre, taille = 24.dp)
        Column(Modifier.padding(start = 12.dp)) {
            Texte(p.nature, style = Style.nom, couleur = encre, lignes = 1)
            if (p.nom.isNotEmpty()) Texte(p.nom, style = Style.mini, couleur = encre.copy(alpha = .8f), lignes = 1)
        }
    }
}

// ---- Écrire

@Composable
private fun Redaction(d: Decor, f: Fil, indice: String, pieces: Boolean, depart: String, ids: List<String>, modifier: Modifier, mesurer: (Int) -> Unit, envoyer: (String, List<String>) -> Unit) {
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
        if (menu || menuLa) Column(
            Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 74.dp).graphicsLayer { scaleX = tourne.value; scaleY = tourne.value; transformOrigin = TransformOrigin(.1f, 1f) }
                .width(250.dp).verre(d, RoundedCornerShape(30.dp), couleurs.fond.copy(alpha = .74f), 16.dp, 18.dp).padding(8.dp),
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
                    Box(Modifier.animateItem(null, PLACE, null).arrivee(echelle = .4f).size(84.dp).clip(RoundedCornerShape(20.dp)).background(couleurs.appui), Alignment.Center) {
                        val i = image(id.takeIf { remember(id) { Medias.type(a, id).startsWith("image/") } }, 260)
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
                if (pieces) BoutonVerre(d, Icones.Plus, "Ajouter une pièce jointe", Modifier.arrivee(y = 70.dp), 52.dp, dessin = Modifier.graphicsLayer { rotationZ = tourne.value * 45f }) { menu = !menu }
                Row(Modifier.arrivee(y = 90.dp).weight(1f).heightIn(min = 52.dp).verre(d, RoundedCornerShape(26.dp)).padding(start = 19.dp, end = 6.dp), verticalAlignment = Alignment.Bottom) {
                    Champ(t, { t = it }, if (joints.isEmpty()) indice else "MMS", Modifier.weight(1f).padding(vertical = 14.5.dp), lignes = 6, options = KeyboardOptions(KeyboardCapitalization.Sentences))
                    Box(
                        Modifier.padding(bottom = 6.dp).graphicsLayer { scaleX = envoi.value; scaleY = envoi.value }
                            .touche(plein) { envoyer(t.trim(), joints.toList()); t = ""; joints.clear(); menu = false }.size(40.dp).background(couleurs.accent, CircleShape),
                        Alignment.Center,
                    ) { Icone(Icones.Envoyer, "Envoyer", couleur = Color.White, taille = 22.dp) }
                }
            }
        }
    }
}

/** Ce qu'on écrivait dans chaque conversation, tant que l'appli vit. */
private val BROUILLONS = HashMap<Long, String>()
