package fr.echosystem.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import fr.echosystem.Annonce
import fr.echosystem.BarreAccueil
import fr.echosystem.Carnet
import fr.echosystem.Demande
import fr.echosystem.EchoService
import fr.echosystem.FichiersActivity
import fr.echosystem.MOTEURS
import fr.echosystem.NavigateurActivity
import fr.echosystem.Onglet
import fr.echosystem.PageWeb
import fr.echosystem.Reglages
import fr.echosystem.Toile
import fr.echosystem.hoteDe
import fr.echosystem.iconeSite
import fr.echosystem.motsDe
import fr.echosystem.sansAccent
import fr.echosystem.versAdresse
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k
private val VIOLET = Color(0xFF7438F6)
/** Ce que la barre occupe en bas, sans la marge d'Android. */
private val PLACE = 74.dp

/** L'icône d'un site, sinon sa première lettre dans sa couleur. */
@Composable
internal fun Site(url: String, taille: Dp, modifier: Modifier = Modifier, b: Bitmap? = null, texte: String = "") {
    val ctx = LocalContext.current
    val i = remember(url, b) { (b ?: iconeSite(ctx, url) ?: texte.takeIf { it.startsWith("data:image/") }?.let { s -> runCatching { Base64.decode(s.substringAfter(','), Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull() })?.asImageBitmap() }
    val h = hoteDe(url)
    val (pale, vif) = teintes(h, couleurs.nuit)
    val grande = i != null && i.width >= 90
    Box(modifier.size(taille).clip(RoundedCornerShape(taille * .29f)).background(if (h.isEmpty() || grande) Color.Transparent else if (i != null) couleurs.carte else pale), Alignment.Center) {
        when {
            // une petite image agrandie serait floue : elle reste petite, au milieu de sa case
            i != null -> Image(i, null, if (grande || taille < 30.dp) Modifier.fillMaxSize() else Modifier.fillMaxSize(.56f), contentScale = ContentScale.Fit)
            h.isEmpty() -> Icone(Icones.Site, null, couleur = couleurs.doux, taille = taille * .8f)
            else -> Texte(h.take(1).uppercase(), couleur = vif, graisse = FontWeight.SemiBold, taille = with(LocalDensity.current) { (taille * .46f).toSp() })
        }
    }
}

@Composable
private fun Rond(icone: ImageVector, nom: String?, modifier: Modifier = Modifier) = Box(modifier.size(52.dp).background(couleurs.verreCarte, CircleShape), Alignment.Center) { Icone(icone, nom, taille = 22.dp) }

private class Bouton(val icone: ImageVector, val nom: String, val clic: () -> Unit)
private class Faute(val icone: ImageVector, val titre: String, val texte: String)
private fun faute(o: Onglet) = hoteDe(o.url).let { h ->
    when (o.faute) {
        "reseau" -> Faute(Icones.Site, "Pas de connexion", "Ce téléphone n'est plus relié à Internet.")
        "adresse" -> Faute(Icones.Site, "Adresse introuvable", "Aucun site ne s'appelle $h. Vérifie l'orthographe.")
        "securite" -> Faute(Icones.Bouclier, "Ce site n'est pas sûr", "Son certificat n'est pas bon : quelqu'un se fait peut-être passer pour $h. La page n'a pas été ouverte.")
        "arret" -> Faute(Icones.Info, "Cette page s'est arrêtée", "Elle demandait peut-être trop de mémoire.")
        else -> Faute(Icones.Info, "Pas de réponse", "$h ne répond pas. Vérifie ta connexion, ou réessaie dans un moment.")
    }
}

// ---- Le carrousel

private val RANGE = spring<Float>(.84f, 300f, .0005f)

/** Le décalage d'une carte par rapport au milieu de l'écran. [r] : son rang, compté depuis celle qui est devant. [v] : 0, les pages sont côte à côte ; 1, les cartes s'empilent vers la gauche. */
private fun decalage(r: Float, v: Float, l: Float, ecart: Float) = lerp(r * (l + ecart), l * (.05f + if (r <= 0f) .92f * (exp(.55f * r) - 1f) else .66f * r), v)
private fun echelle(r: Float, v: Float) = lerp(1f, .72f * (1f - .055f * (-r).coerceIn(0f, 4f)), v)
private const val HAUSSE = .035f

/** Les onglets, comme les applis ouvertes d'un téléphone : celui qu'on regarde devant, les autres empilés derrière. On les fait glisser vers la droite. */
@Stable
private class Carrousel(private val t: Toile, private val portee: CoroutineScope) {
    /** 0 : une page prend tout l'écran. 1 : les cartes. */
    var v by mutableFloatStateOf(0f)
    /** Le rang de la carte de devant. Entre deux : on glisse. */
    var p by mutableFloatStateOf(0f)
    /** Les autres cartes sont là. Sinon il n'y a que la page, et rien à calculer. */
    var ouvert by mutableStateOf(false)
        private set
    /** On s'y arrête. */
    var pose by mutableStateOf(false)
        private set
    private var course: Job? = null
    private var vide: Onglet? = null
    private val dernier get() = t.onglets.lastIndex.toFloat()

    /** Le doigt attrape la page, ou les cartes. */
    fun prendre() {
        course?.cancel()
        if (ouvert) return
        t.photographier()
        t.cartes = true
        p = t.onglets.indexOf(t.ici).toFloat()
        ouvert = true
    }
    /** Au bout, ça résiste. */
    fun glisser(x: Float) { p = if (x < 0f) x * .3f else if (x > dernier) dernier + (x - dernier) * .3f else x }
    /** Après le dernier onglet, une page neuve. */
    fun apres() { if (vide == null && t.onglets.last().url.isNotEmpty()) vide = Onglet("").also { t.onglets += it } }

    private fun aller(v1: Float, p1: Float, elanV: Float, elanP: Float, fin: () -> Unit) {
        course?.cancel()
        course = portee.launch {
            coroutineScope {
                launch { animate(v, v1, elanV, RANGE) { x, _ -> v = x } }
                launch { animate(p, p1, elanP, spring(.9f, 240f, .0005f)) { x, _ -> p = x } }
            }
            fin()
        }
    }
    fun ouvrir(elanV: Float = 0f, elanP: Float = 0f, vers: Float? = null) {
        prendre()
        pose = true
        oublierVide(null)
        aller(1f, (vers ?: p).roundToInt().toFloat().coerceIn(0f, dernier), elanV, elanP) {}
    }
    fun fermer(o: Onglet = t.ici, elanV: Float = 0f, elanP: Float = 0f) {
        prendre()
        pose = false
        oublierVide(o)
        t.choisir(o) // sa page se réveille pendant que sa carte grandit
        aller(0f, t.onglets.indexOf(o).toFloat(), elanV, elanP) { ouvert = false; t.cartes = false }
    }
    private fun oublierVide(garde: Onglet?) { vide?.let { if (it !== garde) t.onglets.remove(it) }; vide = null }

    /** La carte sous le doigt : celle de devant si plusieurs s'y trouvent. */
    fun sous(d: Offset, s: IntSize): Onglet? = t.onglets.withIndex().lastOrNull { (i, _) ->
        val r = i - p
        r > -5f && abs(d.x - s.width / 2f - decalage(r, 1f, s.width.toFloat(), 0f)) < s.width * echelle(r, 1f) / 2 && abs(d.y - s.height * (.5f - HAUSSE)) < s.height * echelle(r, 1f) / 2
    }?.value

    /** La carte part vers le haut, et les autres prennent sa place. */
    fun jeter(o: Onglet, h: Float, elan: Float = 0f) {
        portee.launch {
            animate(o.leve, h * 1.1f, elan.coerceAtLeast(h * 2f), spring(1f, 240f, 1f)) { x, _ -> if (x < h * .95f) o.leve = x else throw Parti() }
        }.invokeOnCompletion {
            val i = t.onglets.indexOf(o)
            if (i < 0) return@invokeOnCompletion
            t.fermer(o)
            if (t.onglets.all { it.url.isEmpty() && it.vue == null }) fermer(t.onglets.last())
            else if (pose) aller(1f, (p.roundToInt() - if (i < p.roundToInt()) 1 else 0).toFloat().coerceIn(0f, dernier), 0f, 0f) {}
        }
    }
    fun reposer(o: Onglet, elan: Float) { portee.launch { animate(o.leve, 0f, elan, spring(.72f, 420f, .5f)) { x, _ -> o.leve = x } } }
    /** On fait défiler les cartes : l'élan décide où elles s'arrêtent. */
    fun lancer(elan: Float) = aller(1f, (p + elan * .17f).roundToInt().toFloat().coerceIn(0f, dernier), 0f, elan) {}

    private class Parti : CancellationException()
}

/**
 * Le navigateur : une page qui prend tout l'écran, et une barre de verre posée dessus. Elle se ramasse en goutte quand on lit.
 * On glisse sur elle pour changer d'onglet ; on la tire vers le haut, et la page devient une carte parmi les autres.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccueilNavigateur() {
    val a = LocalActivite.current as NavigateurActivity
    val t = a.toile
    val o = t.ici
    val c = couleurs
    val portee = rememberCoroutineScope()
    val dp = LocalDensity.current
    var palette by remember { mutableStateOf(false) }
    /** La palette couvre la pilule de la barre, du départ au retour. */
    var paletteLa by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var trouver by remember { mutableStateOf(false) }
    /** Une liste de pages : « Tes favoris », ou ce qui est ouvert sur le PC. */
    var liste by remember { mutableStateOf<String?>(null) }
    var moteur by remember { mutableStateOf(false) }
    var lettres by remember { mutableStateOf(false) }
    var effacer by remember { mutableStateOf(false) }
    var replie by remember { mutableStateOf(false) }
    val repli = animateFloatAsState(if (replie) 1f else 0f, spring(.78f, 380f, .0005f), label = "repli")
    val k = remember { Carrousel(t, portee) }
    var taille by remember { mutableStateOf(IntSize.Zero) }
    val maison = o.url.isEmpty() && o.vue == null
    val clavier = WindowInsets.isImeVisible
    val haut = WindowInsets.statusBars.getTop(dp)
    val bas = WindowInsets.navigationBars.getBottom(dp)
    val favoris by t.carnet.favoris.collectAsState()
    val lointains by t.carnet.lointains.collectAsState()
    /** La page est finie : elle monte un peu, pour que la barre n'en cache pas le bas. */
    var auBout by remember { mutableStateOf(false) }

    SideEffect { t.cachee = bas + with(dp) { PLACE.roundToPx() } }
    t.defile = { dy, enHaut, enBas ->
        auBout = enBas && !enHaut
        if (enHaut || enBas) replie = false
        else if (abs(dy) < taille.height / 2 && !clavier && !trouver && !k.ouvert) { if (dy > 9) replie = true else if (dy < -14) replie = false } // un grand saut n'est pas un doigt
    }
    LaunchedEffect(o) { replie = false; trouver = false; auBout = false }

    fun ouvrir(url: String) { t.nouveau(url); if (k.ouvert) k.fermer() }
    fun envoyer(url: String, titre: String) = portee.tenter(a) {
        a.envoyer(PageWeb(url, titre))
        a.annoncer(Annonce(0, titre.ifBlank { hoteDe(url) }, "Ouverte sur ${Reglages.pc(a)?.nom ?: "ton PC"}", null, image = t.icone(url)))
    }

    /** La page est plus près de sa carte que de l'écran : la barre devient celle du carrousel. */
    val dessus by remember { derivedStateOf { k.v > .5f } }
    /** Elle a quitté le haut de l'écran. */
    val partie by remember { derivedStateOf { k.v > .05f } }
    val decouverte by remember { derivedStateOf { k.v > .2f } }
    // l'heure et la batterie se lisent sur la couleur de la page
    val claire = (if (partie || maison || o.faute.isNotEmpty()) c.fond else o.couleur ?: c.fond).luminance() > .4f
    LaunchedEffect(claire, c.nuit) { WindowCompat.getInsetsController(a.window, a.window.decorView).isAppearanceLightStatusBars = claire }

    Retour(t.peutReculer(o)) { t.reculer() }
    Retour(trouver) { trouver = false }
    Retour(k.pose) { k.fermer() }

    // sur une page sombre, le verre et ce qu'on y lit passent en mode nuit, et l'inverse
    val sombre = if (maison || decouverte || o.faute.isNotEmpty()) c.nuit else (o.pied ?: o.fond).luminance() < .3f
    /** Le bas de l'écran : ce que le verre de la barre a derrière lui. Toujours le même calque : une page web dessinée ailleurs d'un coup reste blanche un moment. */
    val dessous = rememberDecor(LocalFond.current)
    val calque = rememberGraphicsLayer()
    Ecran({ d ->
        if (maison && !k.ouvert) Voile()
        if (!k.ouvert && !maison) key(o.id) { Avancee(o, haut) }

        // la barre
        val cachee = animateFloatAsState(if (clavier && !paletteLa || t.plein != null || trouver) 1f else 0f, spring(.85f, 420f), label = "barre")
        val seul = animateFloatAsState(if (palette) 1f else 0f, spring(.8f, 420f), label = "seule")
        Teinte(0, false, sombre) { Row(
            Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = cachee.value * 160.dp.toPx() + repli.value * 6.dp.toPx() + PRESQUE }.arrivee(y = 120.dp).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth().height(54.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            val v = if (FLOU) dessous else d
            fun Modifier.rentre(sens: Float) = graphicsLayer { val r = maxOf(repli.value, seul.value); translationX = sens * 62.dp.toPx() * r + PRESQUE; val e = (1f - r).coerceIn(0f, 1.1f); scaleX = e; scaleY = e } // réduits à rien, ils ne se touchent plus
            if (dessus) BoutonVerre(v, Icones.Poubelle, "Tout fermer", Modifier.rentre(1f), 54.dp) { a.toutFermer = true }
            else BoutonVerre(v, Icones.Lignes, "Menu", Modifier.rentre(1f), 54.dp) { menu = true }
            if (paletteLa) Box(Modifier.weight(1f))
            else Pilule(v, t, o, k, dessus, { repli.value }, taille, Modifier.weight(1f), { replie = false }) { if (dessus) { t.nouveau(); k.fermer() } else if (replie) replie = false else { paletteLa = true; palette = true } }
            if (dessus && EchoService.connecte && lointains.isNotEmpty()) BoutonVerre(v, Icones.Ordinateur, "Onglets du PC", Modifier.arrivee(echelle = 0f), 54.dp) { liste = "Sur ${Reglages.pc(a)?.nom ?: "ton PC"}" }
            val g = rememberGoutte()
            Box(Modifier.rentre(-1f).fluide(g) { if (dessus) k.fermer() else k.ouvrir() }.size(54.dp).verre(v, flou = 2.dp, goutte = g).semantics { contentDescription = if (dessus) "Revenir à la page" else "Onglets" }, Alignment.Center) {
                if (dessus) Icone(Icones.Valider, null, taille = 25.dp)
                else Box(Modifier.size(24.dp).border(2.dp, couleurs.texte, RoundedCornerShape(8.dp)), Alignment.Center) { Texte("${t.onglets.size}", style = Style.mini, graisse = FontWeight.Bold, taille = if (t.onglets.size > 9) 10.sp else 12.5.sp, lignes = 1) }
            }
        } }

        if (trouver) Teinte(0, false, (o.couleur ?: c.fond).luminance() < .3f) { Trouver(d, o) { trouver = false } }
        if (paletteLa) Palette(d, t, palette, { palette = false }, { paletteLa = false }) { u -> replie = false; val x = t.onglets.firstOrNull { it.url == u && it !== o }; if (x != null) t.choisir(x) else t.aller(u) }

        Feuille(d, menu, { menu = false }) {
            val page = !maison
            val aime = favoris.any { it.url == o.url && !it.ote }
            Row(Modifier.fillMaxWidth()) {
                Geste(Icones.Retour, "Précédente", if (o.recule) c.texte else c.doux.copy(alpha = .4f)) { if (o.recule) { menu = false; t.reculer() } }
                Geste(Icones.Suivant, "Suivante", if (o.avancer) c.texte else c.doux.copy(alpha = .4f)) { if (o.avancer) { menu = false; o.vue?.goForward() } }
                Geste(if (o.avance < 1f) Icones.Croix else Icones.RondPoint, if (o.avance < 1f) "Arrêter" else "Recharger", if (page) c.texte else c.doux.copy(alpha = .4f)) { menu = false; t.recharger() }
                Geste(if (aime) Icones.EtoilePleine else Icones.Etoile, if (aime) "Favori" else "Favoris", if (!page) c.doux.copy(alpha = .4f) else if (aime) VIOLET else c.texte) { if (page) t.carnet.aimer(PageWeb(o.url, o.titre, t.enTexte(t.icone(o.url) ?: o.icone)), !aime) }
            }
            val libre = t.libre(o.url)
            listOfNotNull(
                Bouton(Icones.Enregistrer, "Téléchargements") { a.startActivity(FichiersActivity.telechargements(a)) },
                Bouton(Icones.EtoilePleine, "Tes favoris") { liste = "Tes favoris" },
                Bouton(Icones.Horloge, "Historique") { a.pile.ouvrir(Route.Historique) },
                if (page) Bouton(Icones.Ordinateur, "Sur ton PC") { envoyer(o.url, o.titre) } else null,
                if (page) Bouton(Icones.Partager, "Partager") { a.partager(o.url, o.titre) } else null,
                if (page) Bouton(Icones.Chercher, "Dans la page") { replie = false; trouver = true } else null,
                if (page) Bouton(if (o.bureau) Icones.Telephone else Icones.Appareils, if (o.bureau) "Version mobile" else "Version PC") { t.bureau() } else null,
                if (page) Bouton(Icones.Imprimer, "Imprimer") { t.imprimer() } else null,
                if (page) Bouton(Icones.Bouclier, if (libre) "Pubs permises" else "Pubs bloquées") { t.liberer(o.url, !libre); a.dire(if (libre) "Les pubs sont bloquées sur ce site." else "Tout passe sur ce site. À remettre si la page marchait déjà avant.") } else null,
                Bouton(Icones.Loupe, "Taille du texte") { lettres = true },
                Bouton(Icones.Site, (MOTEURS[t.carnet.moteur] ?: MOTEURS.getValue("google")).first) { moteur = true },
                Bouton(Icones.Poubelle, "Effacer") { effacer = true },
            ).chunked(3).forEach { l ->
                Row(Modifier.fillMaxWidth()) {
                    l.forEach { b ->
                        Column(Modifier.weight(1f).touche { menu = false; b.clic() }.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Rond(b.icone, null)
                            Texte(b.nom, Modifier.padding(top = 6.dp), Style.mini, lignes = 1)
                        }
                    }
                }
            }
            if (remember(menu) { BarreAccueil.proposable(a) }) Choix(Icones.Chercher, "Mettre la recherche sur l'accueil", "Une barre de verre sur l'écran de ton téléphone", VIOLET) { menu = false; BarreAccueil.poser(a) }
            if (!a.parDefaut) Choix(Icones.Lien, "Ouvrir tous les liens ici", "Navigateur devient celui de ton téléphone", VIOLET) { menu = false; a.devenirDefaut() }
        }
        Feuille(d, moteur, { moteur = false }) {
            Texte("Chercher avec", Modifier.padding(12.dp), Style.page)
            MOTEURS.forEach { (k, m) -> Choix(if (k == t.carnet.moteur) Icones.Valider else Icones.Chercher, m.first, couleur = if (k == t.carnet.moteur) VIOLET else c.texte) { moteur = false; t.carnet.chercherAvec(k) } }
        }
        Feuille(d, lettres, { lettres = false }) {
            Texte("Taille du texte", Modifier.padding(12.dp), Style.page)
            Row(Modifier.fillMaxWidth().padding(8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Rond(Icones.Moins, "Plus petit", Modifier.touche { t.ecrireEn(t.lettres - 10) })
                Texte("${t.lettres} %", Modifier.touche { t.ecrireEn(100) }.padding(14.dp), Style.page)
                Rond(Icones.Plus, "Plus grand", Modifier.touche { t.ecrireEn(t.lettres + 10) })
            }
        }
        Feuille(d, effacer, { effacer = false }) { Effacer(t) { effacer = false } }
        Feuille(d, a.toutFermer, { a.toutFermer = false }) {
            Question("Fermer les ${t.onglets.size} onglets ?", "Tu retrouveras leurs pages dans l'historique.", "Fermer", { a.toutFermer = false }, true) { t.toutFermer(); k.fermer() }
        }
        Feuille(d, liste != null, { liste = null }) {
            val titre = remember { mutableStateOf("") }.apply { liste?.let { value = it } }.value
            val l = if (titre == "Tes favoris") favoris.filter { !it.ote } else lointains.take(40)
            Texte(titre, Modifier.padding(12.dp), Style.page, lignes = 1)
            if (l.isEmpty()) Texte("Touche l'étoile du menu : la page se range ici, et sur ton PC.", Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp), couleur = c.doux)
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { l.forEach { p -> LignePage(t, p, false) { liste = null; ouvrir(p.url) } } }
        }
        Demandes(d, t, { ouvrir(it) }) { u, n -> envoyer(u, n) }
    }, ambiance = if (maison || k.ouvert) VIOLET else null) {
        val hauteur = with(dp) { bas + (PLACE + 26.dp).roundToPx() }
        Box(
            Modifier.fillMaxSize().onSizeChanged { taille = it }.drawWithContent {
                if (!FLOU) return@drawWithContent drawContent()
                // la page est dessinée telle quelle ; son bas l'est une fois de plus, à part, pour les trois pièces de verre
                calque.record { this@drawWithContent.drawContent() }
                drawLayer(calque)
                val y = size.height - hauteur
                dessous.calque.compositingStrategy = CompositingStrategy.Offscreen
                dessous.calque.record(IntSize(size.width.toInt(), hauteur)) { translate(0f, -y) { drawLayer(calque) } }
            },
        ) {
            val devant by remember { derivedStateOf { k.p.roundToInt() } }
            t.onglets.forEachIndexed { i, x ->
                if (x === o || k.ouvert && i in devant - 4..devant + 2) key(x.id) {
                    Carte(t, x, k, i) {
                        when {
                            x.url.isEmpty() && x.vue == null -> Maison(t, favoris.filter { !it.ote }) { t.aller(it) }
                            x === o -> Page(t, x, palette, k.ouvert, haut) { auBout }
                            else -> Vue(t, x)
                        }
                    }
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(with(dp) { hauteur.toDp() }).onGloballyPositioned { dessous.place = it })
        }
        if (k.ouvert) Box(Modifier.fillMaxSize().cartes(k))
    }

    t.plein?.let { (vue, sortir) ->
        BackHandler { sortir() }
        LaunchedEffect(Unit) {
            val w = WindowCompat.getInsetsController(a.window, a.window.decorView)
            w.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            w.hide(WindowInsetsCompat.Type.systemBars())
            try { kotlinx.coroutines.awaitCancellation() } finally { w.show(WindowInsetsCompat.Type.systemBars()) }
        }
        AndroidView({ FrameLayout(it).apply { setBackgroundColor(android.graphics.Color.BLACK) } }, Modifier.fillMaxSize(), update = { f -> if (vue.parent !== f) { (vue.parent as? ViewGroup)?.removeView(vue); f.removeAllViews(); f.addView(vue, FrameLayout.LayoutParams(-1, -1)) } })
    }
}

/** Les gestes du carrousel : glisser fait défiler, vers le haut ferme, toucher ouvre. */
private fun Modifier.cartes(k: Carrousel) = pointerInput(k) {
    val pas = size.width * .5f
    awaitEachGesture {
        val doigt = awaitFirstDown(false)
        doigt.consume()
        if (!k.pose) return@awaitEachGesture
        k.prendre()
        val debut = k.p
        val carte = k.sous(doigt.position, size)
        val vite = VelocityTracker()
        var sens = 0 // 1 : à l'horizontale ; 2 : à la verticale
        var x = 0f
        var y = 0f
        while (true) {
            val e = awaitPointerEvent().changes.firstOrNull { it.id == doigt.id } ?: break
            vite.addPointerInputChange(e)
            val q = e.positionChange()
            x += q.x
            y += q.y
            if (sens == 0 && maxOf(abs(x), abs(y)) > viewConfiguration.touchSlop) { sens = if (abs(x) > abs(y) || carte == null) 1 else 2; if (sens == 1) x = 0f else y = 0f }
            e.consume()
            if (sens == 1) k.glisser(debut - x / pas)
            if (sens == 2) carte!!.leve = if (y < 0f) -y else -y * .25f
            if (!e.pressed) break
        }
        val v = vite.calculateVelocity()
        when (sens) {
            0 -> k.fermer(carte ?: return@awaitEachGesture k.fermer())
            1 -> k.lancer(-v.x / pas)
            else -> if (carte!!.leve > size.height * .16f && v.y < 300f || v.y < -800f) k.jeter(carte, size.height.toFloat(), -v.y) else k.reposer(carte, -v.y)
        }
    }
}

/** Un onglet : une page qui prend tout l'écran, ou sa carte avec son nom au-dessus. Son contenu est toujours à la taille de l'écran ; c'est la carte entière qui rétrécit. */
@Composable
private fun Carte(t: Toile, o: Onglet, k: Carrousel, i: Int, contenu: @Composable BoxScope.() -> Unit) {
    val rang = animateFloatAsState(i.toFloat(), spring(.9f, 240f, .0005f), label = "rang")
    val c = couleurs
    val devant = o === t.ici
    Box(Modifier.fillMaxSize().graphicsLayer {
        translationX = PRESQUE
        if (k.ouvert) {
            val r = rang.value - k.p
            translationX = decalage(r, k.v, size.width, 20.dp.toPx()) + PRESQUE
            translationY = -HAUSSE * size.height * k.v - o.leve
            val e = echelle(r, k.v)
            scaleX = e
            scaleY = e
        }
    }.then(if (!k.ouvert) Modifier else Modifier.semantics(true) {
        contentDescription = "Onglet ${o.nom}"
        onClick { k.fermer(o); true }
        customActions = listOf(CustomAccessibilityAction("Fermer") { k.jeter(o, 1f); true })
    })) {
        if (k.ouvert) Row(
            Modifier.graphicsLayer { translationY = -50.dp.toPx(); alpha = k.v.coerceIn(0f, 1f) }.padding(start = 20.dp, end = 20.dp).height(38.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Site(o.url, 34.dp, b = o.icone)
            Texte(o.nom, Modifier.graphicsLayer { alpha = (1f + (rang.value - k.p) * 1.6f).coerceIn(0f, 1f) }, Style.nom, graisse = FontWeight.SemiBold, taille = 21.sp, lignes = 1) // sous une autre carte, il ne reste que l'icône
        }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val v = if (k.ouvert) k.v.coerceIn(0f, 1f) else 0f
                if (v > 0f) {
                    shape = RoundedCornerShape(COIN.toPx() * v)
                    clip = true
                    shadowElevation = 18.dp.toPx() * v
                    ambientShadowColor = c.ombre.copy(alpha = .5f)
                    spotShadowColor = c.ombre.copy(alpha = .6f)
                }
            }.drawWithContent {
                drawContent()
                val fonce = if (k.ouvert) (k.p - rang.value).coerceIn(0f, 3f) * .055f * k.v.coerceIn(0f, 1f) else 0f
                if (fonce > 0f) drawRect(Color(0xFF0B0D11), alpha = fonce) // plus loin, un peu moins de lumière
            },
            content = contenu,
        )
        // une fois les cartes en place, celle-ci se fait photographier : son image la remplacera quand une autre passera devant
        if (devant) {
            var ici: LayoutCoordinates? by remember { mutableStateOf(null, neverEqualPolicy()) }
            Box(Modifier.fillMaxSize().onGloballyPositioned { ici = it })
            val coin = with(LocalDensity.current) { COIN.toPx() }
            LaunchedEffect(k.pose) {
                if (!k.pose) return@LaunchedEffect
                snapshotFlow { k.v > .999f && k.v < 1.001f && abs(rang.value - k.p) < .001f && o.leve == 0f }.first { it }
                withFrameNanos { }
                withFrameNanos { }
                val b = ici?.takeIf { it.isAttached }?.boundsInWindow() ?: return@LaunchedEffect
                t.photographier(android.graphics.Rect(b.left.roundToInt(), b.top.roundToInt(), b.right.roundToInt(), b.bottom.roundToInt()), coin / ici!!.size.width)
            }
        }
    }
}
private val COIN = 34.dp

/** La page d'un onglet qui n'est pas devant : ce qu'on en a vu la dernière fois. */
@Composable
private fun Vue(t: Toile, o: Onglet) {
    val i = o.image
    LaunchedEffect(o) { t.retrouver(o) }
    if (i != null) Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
    else Box(Modifier.fillMaxSize().background(o.couleur ?: couleurs.carte), Alignment.Center) { Site(o.url, 96.dp, b = o.icone) }
}

/** La page du site, jusqu'en bas de l'écran. Si elle a elle-même posé quelque chose en bas, elle s'arrête au-dessus de la barre, sur un fond de la même couleur. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.Page(t: Toile, o: Onglet, palette: Boolean, rangee: Boolean, haut: Int, auBout: () -> Boolean) {
    val dp = LocalDensity.current
    val bas = WindowInsets.navigationBars.getBottom(dp)
    val ime = WindowInsets.imeAnimationTarget.getBottom(dp)
    val place = bas + with(dp) { PLACE.roundToPx() }
    val libre = when { ime > bas && !palette -> ime; o.pied != null -> place; else -> 0 }
    val teinte = animateColorAsState(o.couleur ?: o.fond, spring(1f, 500f), label = "teinte")
    val monte = animateFloatAsState(if (auBout() && libre == 0) place.toFloat() else 0f, spring(1f, 420f), label = "monte")
    val f = o.faute.takeIf(String::isNotEmpty)?.let { faute(o) }
    Box(Modifier.fillMaxSize().drawBehind { drawRect(o.pied ?: o.fond); drawRect(teinte.value, size = Size(size.width, haut.toFloat())) }) {
        val marges = with(dp) { PaddingValues(top = haut.toDp(), bottom = libre.toDp()) }
        // la page garde sa place d'un onglet à l'autre : on change seulement la vue qu'elle contient
        AndroidView({ FrameLayout(it) }, Modifier.fillMaxSize().padding(marges).clipToBounds().graphicsLayer { translationY = PRESQUE - monte.value; alpha = if (f != null) 0f else 1f }, update = { cadre ->
            val v = o.vue
            cadre.importantForAccessibility = if (rangee) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO // une carte se lit par son nom
            if (cadre.getChildAt(0) !== v) {
                cadre.removeAllViews()
                if (v != null) { (v.parent as? ViewGroup)?.removeView(v); cadre.addView(v) }
            }
        }, onRelease = { it.removeAllViews() })
        val i = o.image
        if (o.attend && i != null) Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        if (f != null) Box(Modifier.fillMaxSize().background(couleurs.fond)) { Invitation(f.icone, f.titre, f.texte, "Réessayer") { t.recharger() } }
    }
}

/** Le trait de lumière d'une page qui arrive, sous l'heure. Il va jusqu'au bout avant de disparaître. */
@Composable
private fun BoxScope.Avancee(o: Onglet, haut: Int) {
    val k = remember { Animatable(0f) }
    val la = remember { Animatable(0f) }
    LaunchedEffect(o.avance) {
        if (o.avance < 1f) {
            if (k.value >= .999f) k.snapTo(0f)
            la.snapTo(1f)
            k.animateTo(maxOf(o.avance, .12f), spring(1f, 90f))
        } else if (la.value > 0f) {
            k.animateTo(1f, spring(1f, 700f))
            la.animateTo(0f, spring(1f, 900f))
        }
    }
    Box(Modifier.align(Alignment.TopStart).padding(top = with(LocalDensity.current) { haut.toDp() }).fillMaxWidth().height(3.dp).graphicsLayer { transformOrigin = TransformOrigin(0f, 0f); scaleX = k.value; scaleY = la.value }.background(Brush.horizontalGradient(listOf(VIOLET, Color(0xFFC48CFF))), CircleShape))
}

/** Le milieu de la barre : le nom du site. Touchée, elle s'ouvre ; glissée, elle change d'onglet ; tirée vers le haut, elle range la page parmi les cartes. */
@Composable
private fun Pilule(d: Decor, t: Toile, o: Onglet, k: Carrousel, dessus: Boolean, repli: () -> Float, taille: IntSize, modifier: Modifier, deplier: () -> Unit, clic: () -> Unit) {
    val g = rememberGoutte()
    Box(
        modifier.fillMaxHeight().layout { m, c ->
            // en goutte : juste le nom du site
            val r = repli()
            val l = lerp(c.maxWidth.toFloat(), 172.dp.toPx(), r).roundToInt()
            val h = lerp(54.dp.toPx(), 34.dp.toPx(), r).roundToInt()
            val p = m.measure(c.copy(l, l, h, h))
            layout(c.maxWidth, c.maxHeight) { p.place((c.maxWidth - l) / 2, c.maxHeight - h) }
        }.fluide(g, clic = clic).pointerInput(taille) {
            awaitEachGesture {
                val doigt = awaitFirstDown(false)
                if (k.pose || taille.width == 0) return@awaitEachGesture
                val vite = VelocityTracker()
                val course = taille.height * .45f // ce que le doigt monte pour ranger la page
                var tire = false
                var descend = false
                var debut = 0f
                var depart = 0f
                var x = 0f
                var y = 0f
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == doigt.id } ?: break
                    vite.addPointerInputChange(e)
                    val q = e.positionChange()
                    x += q.x
                    y += q.y
                    if (!tire && !descend && maxOf(abs(x), abs(y)) > viewConfiguration.touchSlop) {
                        if (y > abs(x)) descend = true
                        else { tire = true; k.prendre(); debut = k.p; depart = k.v; x = 0f; y = 0f }
                    }
                    if (tire || descend) e.consume()
                    if (tire) {
                        k.v = (depart - y / course).coerceIn(0f, 1.15f)
                        val p = debut - x / (taille.width * lerp(1f, .5f, k.v.coerceAtMost(1f)))
                        if (p > t.onglets.lastIndex) k.apres()
                        k.glisser(p)
                    }
                    if (!e.pressed) break
                }
                val v = vite.calculateVelocity()
                if (descend) deplier()
                if (!tire) return@awaitEachGesture
                val elanP = -v.x / taille.width
                if (k.v > .3f && v.y < 600f || v.y < -900f && -v.y > abs(v.x)) k.ouvrir(-v.y / course, elanP, k.p + elanP * .1f)
                else {
                    val i = debut.roundToInt()
                    val part = abs(x) > taille.width * .2f || abs(v.x) > 600f && v.x * x > 0
                    k.fermer(t.onglets[(if (!part) i else if (x < 0) i + 1 else i - 1).coerceIn(0, t.onglets.lastIndex)], -v.y / course, elanP)
                }
            }
        }.verre(d, teinte = couleurs.verreChamp, flou = 3.6.dp, goutte = g).clipToBounds(),
        Alignment.Center,
    ) {
        val clair = o.url.startsWith("http:")
        val mots = motsDe(o.url)
        val nom = when { dessus -> "Nouvel onglet"; o.url.isEmpty() -> "Chercher sur le web"; else -> mots ?: hoteDe(o.url) }
        key(nom) {
            Row(Modifier.arrivee(y = 30.dp).padding(horizontal = 14.dp).semantics(true) { contentDescription = nom }, Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                if (dessus) Icone(Icones.Plus, null, taille = 21.dp)
                else if (o.url.isEmpty() || mots != null) Icone(Icones.Chercher, null, couleur = couleurs.doux, taille = 19.dp)
                else Site(o.url, 21.dp, b = o.icone)
                Texte(nom, Modifier.weight(1f, false), if (repli() > .5f) Style.petit else Style.nom, if (o.url.isEmpty() && !dessus) couleurs.doux else couleurs.texte, 1)
                if (clair && !dessus && repli() < .5f) Texte("non sécurisé", style = Style.mini, couleur = couleurs.rouge, lignes = 1)
            }
        }
    }
}

// ---- Chercher

internal class Idee(val icone: ImageVector?, val page: PageWeb?, val titre: String, val detail: String, val url: String)

/** [ouverts] : les onglets où l'on n'est pas. */
internal fun idees(carnet: Carnet, ouverts: List<PageWeb>, q: String, pc: String): List<Idee> {
    val mots = sansAccent(q).lowercase().split(' ').filter(String::isNotEmpty)
    fun va(p: PageWeb) = mots.isNotEmpty() && sansAccent("${p.titre} ${p.url}").lowercase().let { s -> mots.all { it in s } }
    fun adresse(u: String) = u.substringAfter("://").removePrefix("www.").removeSuffix("/")
    val l = ArrayList<Idee>()
    val u = versAdresse(q)
    if (u != null) l += Idee(Icones.Site, null, q.trim(), "Aller à cette adresse", u)
    if (q.isNotBlank() && u == null) l += Idee(Icones.Chercher, null, q.trim(), "Chercher avec ${(MOTEURS[carnet.moteur] ?: MOTEURS.getValue("google")).first}", q)
    ouverts.filter(::va).forEach { l += Idee(null, it, it.nom, "Déjà ouvert", it.url) }
    carnet.lointains.value.filter(::va).forEach { l += Idee(null, it, it.nom, "Ouvert sur $pc", it.url) }
    carnet.favoris.value.filter { !it.ote && va(it) }.forEach { l += Idee(null, it, it.nom, "Favori", it.url) }
    carnet.proposer(q, 8).forEach { l += Idee(null, it, it.nom, adresse(it.url), it.url) }
    return l.distinctBy { it.url }.take(6)
}

/** La barre s'ouvre en une grande pièce de verre : la case en bas, près du pouce, et les idées au-dessus. */
@Composable
private fun BoxScope.Palette(d: Decor, t: Toile, ouverte: Boolean, fermer: () -> Unit, rangee: () -> Unit, aller: (String) -> Unit) {
    val a = LocalActivite.current as NavigateurActivity
    val p = remember { Animatable(0f) }
    LaunchedEffect(ouverte) { if (ouverte) p.animateTo(1f, spring(.68f, 330f, .0005f)) else { p.animateTo(0f, spring(1f, 800f, .002f)); rangee() } }
    val c = couleurs
    val clavier = LocalSoftwareKeyboardController.current
    val foyer = remember { FocusRequester() }
    var s by remember { val u = motsDe(t.ici.url) ?: t.ici.url; mutableStateOf(TextFieldValue(u, TextRange(0, u.length))) }
    var touche by remember { mutableStateOf(false) }
    val q = if (touche) s.text else ""
    val pc = Reglages.pc(a)?.nom ?: "ton PC"
    var l by remember { mutableStateOf(emptyList<Idee>()) }
    LaunchedEffect(q) { l = withContext(Dispatchers.Default) { idees(t.carnet, t.onglets.toList().filter { it !== t.ici && it.url.isNotEmpty() }.map { PageWeb(it.url, it.titre) }, q, pc) } }
    LaunchedEffect(Unit) { foyer.requestFocus(); clavier?.show() }
    fun partir(u: String) { clavier?.hide(); fermer(); aller(u) }
    BackHandler(ouverte, fermer)
    if (ouverte) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { fermer() } })
    Column(
        Modifier.align(Alignment.BottomCenter).imePadding().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth()
            .verre(d, teinte = c.fond.copy(alpha = if (c.nuit) .62f else .6f), flou = 9.dp, ombre = 22.dp, cadre = { z ->
                val k = p.value
                val cote = 64.dp.toPx() * (1f - k)
                RoundRect(cote, lerp(z.height - 54.dp.toPx(), 0f, k), z.width - cote, z.height, CornerRadius(lerp(27f, 30f, k) * density))
            }).pointerInput(Unit) { detectTapGestures { } }.animateContentSize(spring(.8f, 420f), Alignment.BottomStart),
    ) {
        if (q.isEmpty() && t.ici.url.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(5.dp)) {
            Geste(Icones.Copier, "Copier le lien") { a.copier(t.ici.url); fermer() }
            Geste(Icones.Partager, "Partager") { fermer(); a.partager(t.ici.url, t.ici.titre) }
        }
        Column(Modifier.padding(horizontal = 6.dp).padding(top = 6.dp)) { Idees(l, ::partir) }
        Case(s, foyer, Modifier, { if (it.text != s.text) touche = true; s = it }, ::partir)
    }
}

/** Les idées. La meilleure est la plus proche de la case. */
@Composable
internal fun Idees(l: List<Idee>, partir: (String) -> Unit) = l.asReversed().forEach { i ->
    key(i.url) {
        Rangee({ partir(i.url) }) {
            Box(Modifier.padding(start = 12.dp, end = 14.dp, top = 11.dp, bottom = 11.dp).size(30.dp), Alignment.Center) { if (i.page != null) Site(i.page.url, 30.dp, texte = i.page.icone) else Icone(i.icone!!, null, couleur = couleurs.lien, taille = 22.dp) }
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Texte(i.titre, style = Style.nom, lignes = 1)
                Texte(i.detail, style = Style.mini, couleur = couleurs.doux, lignes = 1)
            }
        }
    }
}

/** La case où l'on tape une recherche ou une adresse. */
@Composable
internal fun Case(s: TextFieldValue, foyer: FocusRequester, modifier: Modifier, changer: (TextFieldValue) -> Unit, partir: (String) -> Unit, invite: Color = couleurs.doux) {
    val c = couleurs
    Row(modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icone(Icones.Chercher, null, couleur = invite, taille = 20.dp)
        BasicTextField(
            s, changer, Modifier.weight(1f).focusRequester(foyer), textStyle = Style.nom.copy(color = c.texte), singleLine = true, cursorBrush = SolidColor(c.lien),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions { if (s.text.isNotBlank()) partir(s.text) },
            decorationBox = { champ -> Box(contentAlignment = Alignment.CenterStart) { if (s.text.isEmpty()) Texte("Une recherche ou une adresse", style = Style.nom, couleur = invite, lignes = 1); champ() } },
        )
        if (s.text.isNotEmpty()) Box(Modifier.touche { changer(TextFieldValue("")) }.size(44.dp), Alignment.Center) { Icone(Icones.Croix, "Effacer", couleur = c.doux, taille = 19.dp) }
    }
}

/** Chercher un mot dans la page. */
@Composable
private fun BoxScope.Trouver(d: Decor, o: Onglet, fermer: () -> Unit) {
    var q by remember { mutableStateOf("") }
    var n by remember { mutableStateOf(0 to 0) }
    val foyer = remember { FocusRequester() }
    androidx.compose.runtime.DisposableEffect(o.vue) {
        val v = o.vue
        v?.setFindListener { i, total, _ -> n = (if (total > 0) i + 1 else 0) to total }
        onDispose { v?.setFindListener(null); v?.clearMatches() }
    }
    LaunchedEffect(Unit) { foyer.requestFocus() }
    Row(Modifier.align(Alignment.TopCenter).arrivee(y = (-130).dp).statusBarsPadding().padding(12.dp).fillMaxWidth().height(54.dp).verre(d, teinte = couleurs.verreChamp, flou = 5.dp).padding(start = 20.dp, end = 5.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        Champ(q, { q = it; if (it.isEmpty()) { o.vue?.clearMatches(); n = 0 to 0 } else o.vue?.findAllAsync(it) }, "Chercher dans la page", Modifier.weight(1f).focusRequester(foyer), Style.nom, options = KeyboardOptions(imeAction = ImeAction.Search), actions = KeyboardActions { o.vue?.findNext(true) })
        if (q.isNotEmpty()) Texte("${n.first} sur ${n.second}", Modifier.padding(horizontal = 6.dp), Style.mini, couleurs.doux, 1)
        Box(Modifier.touche { o.vue?.findNext(false) }.size(42.dp).graphicsLayer { rotationZ = 180f }, Alignment.Center) { Icone(Icones.Bas, "Précédent", taille = 21.dp) }
        Box(Modifier.touche { o.vue?.findNext(true) }.size(42.dp), Alignment.Center) { Icone(Icones.Bas, "Suivant", taille = 21.dp) }
        Box(Modifier.touche(clic = fermer).size(42.dp), Alignment.Center) { Icone(Icones.Croix, "Fermer la recherche", taille = 20.dp) }
    }
}

// ---- L'accueil et la grille

@Composable
private fun Titre(texte: String, modifier: Modifier = Modifier, bout: @Composable () -> Unit = {}) = Row(modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 24.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) { Texte(texte, Modifier.weight(1f), Style.nom, graisse = FontWeight.SemiBold, lignes = 1); bout() }

/** Des pages, dans une carte de verre. */
@Composable
private fun ListePages(t: Toile, l: List<PageWeb>, dates: Boolean, clic: (String) -> Unit) = Column(Modifier.padding(horizontal = 14.dp).fillMaxWidth().carte().padding(6.dp)) {
    for (p in l) key(p.url) { LignePage(t, p, dates) { clic(p.url) } }
}

@Composable
private fun LignePage(t: Toile, p: PageWeb, dates: Boolean, clic: () -> Unit) = Rangee(clic) {
    Site(p.url, 36.dp, Modifier.padding(start = 10.dp, end = 13.dp, top = 10.dp, bottom = 10.dp), texte = p.icone)
    Column(Modifier.weight(1f)) {
        Texte(p.nom, style = Style.nom, lignes = 1)
        Texte(p.hote, style = Style.mini, couleur = couleurs.doux, lignes = 1)
    }
    if (dates) Texte(quand(p.date), Modifier.padding(horizontal = 12.dp), Style.mini, couleurs.doux, 1)
}

@Composable
private fun Maison(t: Toile, favoris: List<PageWeb>, aller: (String) -> Unit) {
    val a = LocalActivite.current as NavigateurActivity
    val lointains by t.carnet.lointains.collectAsState()
    val la = if (EchoService.connecte) lointains else emptyList()
    val recentes = remember { t.carnet.proposer("", 6) }
    val fond = LocalFond.current
    val neutre = couleurs.fond
    Box(Modifier.fillMaxSize().drawBehind { if (FLOU && fond != null) drawLayer(fond.calque) else drawRect(neutre) })
    if (favoris.isEmpty() && la.isEmpty() && recentes.isEmpty()) Box(Modifier.fillMaxSize()) { Invitation(Icones.Site, "On va où ?", "Tape une adresse ou une recherche en bas. Les pages que tu marques d'une étoile se rangeront ici, et sur ton PC.") }
    else LazyColumn(Modifier.fillMaxSize(), contentPadding = margesPage(92.dp)) {
        item { Texte("Navigateur", Modifier.padding(start = 24.dp, top = 22.dp, bottom = 12.dp), Style.titre) }
        items(favoris.chunked(4), { it[0].url }) { l ->
            Row(Modifier.padding(horizontal = 12.dp)) {
                l.forEachIndexed { i, f ->
                    key(f.url) {
                        Column(Modifier.weight(1f).arrivee(y = 500.dp, retard = 24L * i).touche(tenir = { a.aRetirer = f }) { aller(f.url) }.padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(62.dp).verre(LocalFond.current, RoundedCornerShape(20.dp), couleurs.verreCarte, 0.dp, 4.dp), Alignment.Center) { Site(f.url, 46.dp, texte = f.icone) }
                            Texte(f.nom.substringBefore(" | ").substringBefore(" - ").substringBefore(" – "), Modifier.padding(top = 7.dp, start = 3.dp, end = 3.dp), Style.mini, lignes = 1)
                        }
                    }
                }
                repeat(4 - l.size) { Box(Modifier.weight(1f)) }
            }
        }
        if (la.isNotEmpty()) item { Titre("Ouvert sur ${Reglages.pc(a)?.nom ?: "ton PC"}"); ListePages(t, la.take(5), false, aller) }
        if (recentes.isNotEmpty()) item {
            Titre("Récemment") { Texte("Tout voir", Modifier.touche { a.pile.ouvrir(Route.Historique) }.padding(8.dp), Style.petit, couleurs.lien, graisse = FontWeight.SemiBold) }
            ListePages(t, recentes, true, aller)
        }
    }
}

// ---- Ce que demandent les pages

@Composable
private fun BoxScope.Demandes(d: Decor, t: Toile, ouvrir: (String) -> Unit, envoyer: (String, String) -> Unit) {
    val a = LocalActivite.current as NavigateurActivity
    val ici = t.demande
    var garde: Demande? by remember { mutableStateOf(null) }
    if (ici != null) garde = ici
    var texte by remember(garde) { mutableStateOf((garde as? Demande.Dire)?.champ ?: "") }
    var repondu by remember(garde) { mutableStateOf(false) }
    fun fin(f: () -> Unit) { if (!repondu) { repondu = true; t.demande = null; f() } }
    fun fermer() = fin { when (val g = garde) { is Demande.Dire -> g.reponse(null); is Demande.Droit -> g.reponse(false); else -> {} } }
    Feuille(d, ici != null, ::fermer) {
        when (val g = garde) {
            is Demande.Dire -> {
                Texte(g.hote, Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp), Style.page, lignes = 1)
                Texte(g.texte, Modifier.padding(horizontal = 12.dp, vertical = 8.dp).heightIn(max = 300.dp).verticalScroll(rememberScrollState()))
                if (g.champ != null) Box(Modifier.padding(horizontal = 6.dp).fillMaxWidth().background(couleurs.appui.copy(alpha = .6f), RoundedCornerShape(22.dp)).padding(horizontal = 18.dp, vertical = 15.dp)) { Champ(texte, { texte = it }, "Ta réponse", Modifier.fillMaxWidth()) }
                Deux(if (g.choix) "Annuler" else null, "D'accord", ::fermer) { fin { g.reponse(texte) } }
            }
            is Demande.Droit -> {
                Texte("Autoriser ${g.hote} ?", Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp), Style.page)
                Texte("Ce site veut utiliser ${g.quoi}. Il pourra le faire tant que sa page est ouverte.", Modifier.padding(horizontal = 12.dp, vertical = 8.dp), couleur = couleurs.doux)
                Deux("Refuser", "Autoriser", ::fermer) { fin { g.reponse(true) } }
            }
            is Demande.Telecharger -> {
                Texte("Télécharger ce fichier ?", Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp), Style.page)
                Texte(g.nom, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), Style.nom, lignes = 2)
                Texte(g.detail, Modifier.padding(horizontal = 12.dp, vertical = 2.dp), couleur = couleurs.doux)
                Deux("Annuler", "Télécharger", ::fermer) { fin { g.oui() } }
            }
            is Demande.Lien -> {
                Texte(g.url.ifEmpty { g.image ?: "" }, Modifier.padding(12.dp), Style.petit, couleurs.doux, 2)
                if (g.url.isNotEmpty()) {
                    Choix(Icones.Plus, "Ouvrir dans un nouvel onglet") { fin { ouvrir(g.url) } }
                    if (EchoService.connecte) Choix(Icones.Ordinateur, "Ouvrir sur ton PC") { fin { envoyer(g.url, hoteDe(g.url)) } }
                    Choix(Icones.Copier, "Copier le lien") { fin { a.copier(g.url) } }
                    Choix(Icones.Partager, "Partager le lien") { fin { a.partager(g.url, "") } }
                }
                if (g.image != null) Choix(Icones.Image, "Enregistrer l'image") { fin { t.telecharger(g.image, type = "image/*") } }
            }
            null -> {}
        }
    }
    val r = a.aRetirer
    var tenu: PageWeb? by remember { mutableStateOf(null) }
    if (r != null) tenu = r
    Feuille(d, r != null, { a.aRetirer = null }) {
        tenu?.let { f ->
            Texte(f.nom, Modifier.padding(12.dp), Style.page, lignes = 1)
            Choix(Icones.Plus, "Ouvrir dans un nouvel onglet") { a.aRetirer = null; ouvrir(f.url) }
            Choix(Icones.Poubelle, "Retirer des favoris", "Ici et sur ton PC", couleurs.rouge) { a.aRetirer = null; t.carnet.aimer(f, false) }
        }
    }
}

@Composable
private fun ColumnScope.Deux(non: String?, oui: String, refuser: () -> Unit, accepter: () -> Unit) = Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
    if (non != null) BoutonPlein(non, Modifier.weight(1f), couleurs.verreCarte, couleurs.texte, clic = refuser)
    BoutonPlein(oui, Modifier.weight(1f), clic = accepter)
}

@Composable
private fun ColumnScope.Effacer(t: Toile, fini: () -> Unit) {
    val a = LocalActivite.current
    Texte("Effacer", Modifier.padding(12.dp), Style.page)
    Choix(Icones.Horloge, "L'historique", "Les pages que tu as vues sur ce téléphone. Tes favoris restent.") { t.carnet.oublier(); a.dire("C'est effacé."); fini() }
    Choix(Icones.Poubelle, "Tout ce que les sites ont gardé", "Tu seras déconnecté des sites où tu t'es identifié.", couleurs.rouge) { t.carnet.oublier(); t.toutOublier(); a.dire("C'est effacé."); fini() }
}

// ---- L'historique

@Composable
fun PageHistorique() {
    val a = LocalActivite.current as NavigateurActivity
    val t = a.toile
    var q by remember { mutableStateOf("") }
    var n by remember { mutableIntStateOf(0) }
    var effacer by remember { mutableStateOf(false) }
    val l = remember(q, n) { t.carnet.proposer(q, 500).let { if (q.isBlank()) it else it.sortedByDescending(PageWeb::date) } }
    Ecran({ d ->
        Voile(74.dp)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            BoutonVerre(d, Icones.Retour, "Retour") { a.pile.fermer() }
            Box(Modifier.weight(1f).height(50.dp).verre(d, teinte = couleurs.verreChamp, flou = 3.6.dp).padding(horizontal = 20.dp), Alignment.CenterStart) { Champ(q, { q = it }, "Chercher dans l'historique", Modifier.fillMaxWidth(), Style.nom) }
            BoutonVerre(d, Icones.Poubelle, "Effacer") { effacer = true }
        }
        Feuille(d, effacer, { effacer = false }) {
            Effacer(t) { effacer = false; n++ }
        }
    }) {
        LazyColumn(Modifier.fillMaxSize(), rememberListe(), margesPage(20.dp, 78.dp)) {
            l.groupBy { jourDe(it.date) }.forEach { (jour, pages) ->
                item(jour) { Texte(jour, Modifier.padding(start = 24.dp, top = 18.dp, bottom = 6.dp), Style.nom, graisse = FontWeight.SemiBold) }
                items(pages, { it.url }) { p ->
                    Rangee({ a.pile.fermer(); t.nouveau(p.url) }, Modifier.animateItem(null, spring(.85f, 380f, androidx.compose.ui.unit.IntOffset(1, 1)), null).padding(horizontal = 8.dp), tenir = { t.carnet.oublier(p.url); n++; a.dire("Retirée de l'historique") }) {
                        Site(p.url, 36.dp, Modifier.padding(start = 14.dp, end = 13.dp, top = 9.dp, bottom = 9.dp))
                        Column(Modifier.weight(1f).padding(end = 10.dp)) {
                            Texte(p.nom, style = Style.nom, lignes = 1)
                            Texte(p.hote, style = Style.mini, couleur = couleurs.doux, lignes = 1)
                        }
                        Texte(heure(p.date), Modifier.padding(end = 14.dp), Style.mini, couleurs.doux, 1)
                    }
                }
            }
        }
        if (l.isEmpty()) Invitation(Icones.Horloge, if (q.isBlank()) "Rien pour l'instant" else "Rien trouvé", if (q.isBlank()) "Les pages que tu liras ici se rangeront par jour." else "Essaie avec d'autres mots.")
    }
}
