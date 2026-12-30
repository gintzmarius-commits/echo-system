package fr.echosystem.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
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
import fr.echosystem.sansAccent
import fr.echosystem.versAdresse
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k
private val VIOLET = Color(0xFF7438F6)
/** Ce que la barre occupe en bas, sans la marge d'Android. */
private val PLACE = 74.dp

/** L'icône d'un site, sinon sa première lettre dans sa couleur. */
@Composable
private fun Site(t: Toile, url: String, taille: Dp, modifier: Modifier = Modifier, b: Bitmap? = null, texte: String = "") {
    val i = remember(url, b) { (b ?: t.icone(url) ?: texte.takeIf { it.startsWith("data:image/") }?.let { s -> runCatching { Base64.decode(s.substringAfter(','), Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull() })?.asImageBitmap() }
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

/**
 * Le navigateur : une page qui prend tout l'écran, et une barre de verre posée dessus. Elle se ramasse en goutte quand on lit.
 * On glisse sur elle pour changer d'onglet ; on la tire vers le haut, et la page rentre dans la grille.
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
    var menu by remember { mutableStateOf(false) }
    var trouver by remember { mutableStateOf(false) }
    var replie by remember { mutableStateOf(false) }
    val repli = animateFloatAsState(if (replie) 1f else 0f, spring(.72f, 380f, .0005f), label = "repli")
    /** 0 : la page. 1 : la grille des onglets. */
    val vitrine = remember { Animatable(0f) }
    var grille by remember { mutableStateOf(false) }
    val glisse = remember { Animatable(0f) }
    var taille by remember { mutableStateOf(IntSize.Zero) }
    var racine: LayoutCoordinates? by remember { mutableStateOf(null, neverEqualPolicy()) }
    val cartes = remember { HashMap<Long, LayoutCoordinates>() }
    val maison = o.url.isEmpty() && o.vue == null
    val clavier = WindowInsets.isImeVisible
    val haut = WindowInsets.statusBars.getTop(dp)
    val favoris by t.carnet.favoris.collectAsState()

    t.defile = { dy, enHaut ->
        if (enHaut) replie = false
        else if (abs(dy) < taille.height / 2 && !clavier && !trouver) { if (dy > 9) replie = true else if (dy < -14) replie = false } // un grand saut n'est pas un doigt
    }
    LaunchedEffect(o) { replie = false; trouver = false }

    fun versGrille() {
        grille = true
        portee.launch { withFrameNanos { }; withFrameNanos { }; vitrine.animateTo(1f, REBOND); t.photographier() }
    }
    fun versPage(x: Onglet? = null) {
        if (x != null && x !== t.ici) t.choisir(x)
        portee.launch { withFrameNanos { }; vitrine.animateTo(0f, spring(.8f, 340f, .0005f)); grille = false }
    }
    fun ouvrir(url: String) { t.nouveau(url); if (grille) versPage() }
    fun envoyer(url: String, titre: String) = portee.tenter(a) {
        a.envoyer(PageWeb(url, titre))
        a.annoncer(Annonce(0, titre.ifBlank { hoteDe(url) }, "Ouverte sur ${Reglages.pc(a)?.nom ?: "ton PC"}", null, image = t.icone(url)))
    }

    /** La page est plus près de sa carte que de l'écran : la barre devient celle de la grille. */
    val dessus by remember { derivedStateOf { vitrine.value > .5f } }
    // l'heure et la batterie se lisent sur la couleur de la page
    val teinte = if (maison || o.faute.isNotEmpty()) c.fond else o.couleur ?: c.fond
    val claire = (if (dessus) c.fond else teinte).luminance() > .4f
    LaunchedEffect(claire, c.nuit) { WindowCompat.getInsetsController(a.window, a.window.decorView).isAppearanceLightStatusBars = claire }

    Retour(t.peutReculer(o)) { t.reculer() }
    Retour(trouver) { trouver = false }
    Retour(grille) { versPage() }

    // sur une page sombre, le verre et ce qu'on y lit passent en mode nuit, et l'inverse
    val sombre = if (maison || dessus || o.faute.isNotEmpty()) c.nuit else o.fond.luminance() < .3f
    Ecran({ d ->
        if (maison || dessus) Voile()
        o.takeIf { !grille && it.avance < 1f && !maison }?.let { Avancee(it, haut) }

        // la barre
        val cachee = animateFloatAsState(if (clavier || t.plein != null || trouver) 1f else 0f, spring(.85f, 420f), label = "barre")
        Teinte(0, false, sombre) { Row(
            Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = cachee.value * 160.dp.toPx() + repli.value * 6.dp.toPx() + PRESQUE }.arrivee(y = 120.dp).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth().height(54.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            fun Modifier.rentre(sens: Float) = graphicsLayer { translationX = sens * 62.dp.toPx() * repli.value + PRESQUE; val k = (1f - repli.value).coerceIn(0f, 1.1f); scaleX = k; scaleY = k } // réduits à rien, ils ne se touchent plus
            if (dessus) BoutonVerre(d, Icones.Poubelle, "Tout fermer", Modifier.rentre(1f), 54.dp) { a.toutFermer = true }
            else BoutonVerre(d, Icones.Lignes, "Menu", Modifier.rentre(1f), 54.dp) { menu = true }
            Pilule(d, t, o, dessus, repli = { repli.value }, taille = taille, glisse = glisse, vitrine = vitrine, Modifier.weight(1f),
                grille = { grille = true }, versGrille = ::versGrille, versPage = { versPage() }, deplier = { replie = false },
            ) { if (dessus) { t.nouveau(); versPage() } else if (replie) replie = false else palette = true }
            val g = rememberGoutte()
            Box(Modifier.rentre(-1f).fluide(g) { if (dessus) versPage() else versGrille() }.size(54.dp).verre(d, flou = 2.dp, goutte = g).semantics { contentDescription = if (dessus) "Revenir à la page" else "Onglets" }, Alignment.Center) {
                if (dessus) Icone(Icones.Valider, null, taille = 25.dp)
                else Box(Modifier.size(24.dp).border(2.dp, couleurs.texte, RoundedCornerShape(8.dp)), Alignment.Center) { Texte("${t.onglets.size}", style = Style.mini, graisse = FontWeight.Bold, taille = if (t.onglets.size > 9) 10.sp else 12.5.sp, lignes = 1) }
            }
        } }

        if (trouver) Teinte(0, false, (o.couleur ?: c.fond).luminance() < .3f) { Trouver(d, o) { trouver = false } }
        Palette(d, t, palette, { palette = false }) { u -> replie = false; val x = t.onglets.firstOrNull { it.url == u && it !== o }; if (x != null) t.choisir(x) else t.aller(u) }

        Feuille(d, menu, { menu = false }) {
            val page = !maison
            val aime = favoris.any { it.url == o.url && !it.ote }
            Row(Modifier.fillMaxWidth()) {
                Geste(Icones.Retour, "Précédente", if (o.recule) c.texte else c.doux.copy(alpha = .4f)) { if (o.recule) { menu = false; t.reculer() } }
                Geste(Icones.Suivant, "Suivante", if (o.avancer) c.texte else c.doux.copy(alpha = .4f)) { if (o.avancer) { menu = false; o.vue?.goForward() } }
                Geste(if (o.avance < 1f) Icones.Croix else Icones.RondPoint, if (o.avance < 1f) "Arrêter" else "Recharger", if (page) c.texte else c.doux.copy(alpha = .4f)) { menu = false; t.recharger() }
                Geste(if (aime) Icones.EtoilePleine else Icones.Etoile, if (aime) "Favori" else "Favoris", if (!page) c.doux.copy(alpha = .4f) else if (aime) VIOLET else c.texte) { if (page) t.carnet.aimer(PageWeb(o.url, o.titre, t.enTexte(t.icone(o.url) ?: o.icone)), !aime) }
            }
            if (page) {
                Choix(Icones.Ordinateur, "Continuer sur ton PC", if (EchoService.connecte) Reglages.pc(a)?.nom ?: "" else "Il n'est pas relié pour l'instant") { menu = false; envoyer(o.url, o.titre) }
                Choix(Icones.Partager, "Partager") { menu = false; a.partager(o.url, o.titre) }
                Choix(Icones.Chercher, "Chercher dans la page") { menu = false; replie = false; trouver = true }
                Choix(if (o.bureau) Icones.Telephone else Icones.Appareils, if (o.bureau) "Version pour téléphone" else "Version pour ordinateur") { menu = false; t.bureau() }
            }
            Choix(Icones.Horloge, "Historique") { menu = false; a.pile.ouvrir(Route.Historique) }
            Choix(Icones.Enregistrer, "Téléchargements") { menu = false; a.startActivity(FichiersActivity.telechargements(a)) }
            if (!a.parDefaut) Choix(Icones.Site, "Ouvrir tous les liens ici", "Navigateur devient celui de ton téléphone", VIOLET) { menu = false; a.devenirDefaut() }
        }
        Feuille(d, a.toutFermer, { a.toutFermer = false }) {
            Question("Fermer les ${t.onglets.size} onglets ?", "Tu retrouveras leurs pages dans l'historique.", "Fermer", { a.toutFermer = false }, true) { t.toutFermer(); versPage() }
        }
        Demandes(d, t, { ouvrir(it) }) { u, n -> envoyer(u, n) }
    }, ambiance = if (maison || grille) VIOLET else null) {
        if (grille) Vitrine(t, { vitrine.value }, cartes, { versPage(it) }, ::ouvrir)

        val couleurPage = if (maison) Color.Transparent else teinte
        Box(
            Modifier.fillMaxSize().onSizeChanged { taille = it }.onGloballyPositioned { racine = it }.graphicsLayer {
                val p = vitrine.value
                translationX = glisse.value + PRESQUE
                // la page rentre dans sa carte, ou en sort
                if (grille && p != 0f) {
                    val r = cartes[o.id]?.takeIf { it.isAttached }?.let { racine?.takeIf { r -> r.isAttached }?.localBoundingBoxOf(it, false) } ?: Rect(Offset(size.width * .29f, size.height * .3f), Size(size.width * .42f, size.width * .42f * FORME))
                    val k = lerp(1f, r.width / size.width, p)
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = k
                    scaleY = k
                    val debut = if (maison) 0f else haut * p.coerceIn(0f, 1f)
                    translationX = r.left * p
                    translationY = (r.top - (if (maison) 0f else haut * r.width / size.width)) * p
                    val fin = lerp(size.height, debut + r.height / (r.width / size.width), p.coerceIn(0f, 1f))
                    shape = Decoupe(RoundRect(0f, debut, size.width, fin, CornerRadius(24.dp.toPx() * p.coerceIn(0f, 1f) / k)))
                    clip = true
                    // une fois rangée, c'est son image qu'on voit dans la carte : elle suit la grille
                    alpha = if (p == 1f && !vitrine.isRunning && (o.image != null || maison)) 0f else 1f
                }
            },
        ) {
            if (maison) Maison(t, favoris.filter { !it.ote }, { t.aller(it) })
            else Page(t, o, couleurPage, replie, palette, haut)
        }
        // l'onglet d'à côté, pendant qu'on glisse sur la barre
        if (glisse.value != 0f) {
            val v = t.onglets.getOrNull(t.onglets.indexOf(o) + if (glisse.value < 0f) 1 else -1)
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = glisse.value + (if (glisse.value < 0f) 1 else -1) * (size.width + 20.dp.toPx()) }.background(v?.couleur ?: c.fond)) {
                if (v?.image != null) Image(v.image!!, null, Modifier.padding(top = with(dp) { haut.toDp() }).fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.FillWidth)
                else Box(Modifier.align(Alignment.Center)) { if (v == null) Icone(Icones.Plus, null, couleur = c.doux, taille = 44.dp) else Site(t, v.url, 72.dp, b = v.icone) }
            }
        }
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

/** La page du site. Elle s'arrête au-dessus de la barre, pour que rien n'y soit caché ; dessous, son reflet donne au verre de quoi se courber. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Page(t: Toile, o: Onglet, teinte: Color, replie: Boolean, palette: Boolean, haut: Int) {
    val dp = LocalDensity.current
    val bas = WindowInsets.navigationBars.getBottom(dp)
    val ime = WindowInsets.imeAnimationTarget.getBottom(dp)
    val trouble = remember(dp) { if (FLOU) flouter(with(dp) { 9.dp.toPx() }).asComposeRenderEffect() else null }
    val libre = when { ime > bas && !palette -> ime; replie -> 0; else -> bas + with(dp) { PLACE.roundToPx() } }
    val calque = rememberGraphicsLayer()
    val reflet = rememberGraphicsLayer()
    val fond = if (o.faute.isEmpty()) o.fond else couleurs.fond
    Box(
        Modifier.fillMaxSize().drawWithContent {
            drawRect(teinte)
            if (!FLOU) return@drawWithContent drawContent()
            // un seul dessin de la page, montré trois fois : à sa place, en reflet, et sous le verre
            calque.compositingStrategy = CompositingStrategy.Offscreen
            calque.record { this@drawWithContent.drawContent() }
            drawLayer(calque)
            if (libre > 0) {
                // la page se reflète dessous comme dans l'eau : on devine ses couleurs, on n'y lit rien
                val y = size.height - libre
                reflet.renderEffect = trouble
                reflet.record(IntSize(size.width.toInt(), libre)) { drawRect(fond); translate(0f, -y) { scale(1f, -1f, Offset(0f, y)) { drawLayer(calque) } } }
                clipRect(top = y) { translate(0f, y) { drawLayer(reflet) } }
                drawRect(Brush.verticalGradient(listOf(fond.copy(alpha = .1f), fond.copy(alpha = .8f)), y, size.height), Offset(0f, y), Size(size.width, libre.toFloat()))
            }
        },
    ) {
        val f = o.faute.takeIf(String::isNotEmpty)?.let { faute(o) }
        val marges = with(dp) { PaddingValues(top = haut.toDp(), bottom = libre.toDp()) }
        // la page garde sa place d'un onglet à l'autre : on change seulement la vue qu'elle contient
        AndroidView({ FrameLayout(it) }, Modifier.fillMaxSize().padding(marges).graphicsLayer { alpha = if (f != null) 0f else 1f }, update = { cadre ->
            val v = o.vue
            if (cadre.getChildAt(0) !== v) {
                cadre.removeAllViews()
                if (v != null) { (v.parent as? ViewGroup)?.removeView(v); cadre.addView(v) }
            }
        })
        val i = o.image
        if (o.attend && i != null) Image(i, null, Modifier.fillMaxSize().padding(top = with(dp) { haut.toDp() }), alignment = Alignment.TopCenter, contentScale = ContentScale.FillWidth)
        if (f != null) Box(Modifier.fillMaxSize().background(couleurs.fond)) { Invitation(f.icone, f.titre, f.texte, "Réessayer") { t.recharger() } }
    }
}

/** Le trait de lumière d'une page qui arrive, sous l'heure. */
@Composable
private fun BoxScope.Avancee(o: Onglet, haut: Int) {
    val k = animateFloatAsState(o.avance.coerceAtLeast(.08f), spring(1f, 120f), label = "avance")
    Box(Modifier.align(Alignment.TopStart).padding(top = with(LocalDensity.current) { haut.toDp() }).fillMaxWidth().height(3.dp).graphicsLayer { transformOrigin = TransformOrigin(0f, .5f); scaleX = k.value }.background(Brush.horizontalGradient(listOf(VIOLET, Color(0xFFC48CFF))), CircleShape))
}

/** Le milieu de la barre : le nom du site. Touchée, elle s'ouvre ; glissée, elle change d'onglet ; tirée vers le haut, elle range la page. */
@Composable
private fun Pilule(
    d: Decor, t: Toile, o: Onglet, dessus: Boolean, repli: () -> Float, taille: IntSize, glisse: Animatable<Float, *>, vitrine: Animatable<Float, *>, modifier: Modifier,
    grille: () -> Unit, versGrille: () -> Unit, versPage: () -> Unit, deplier: () -> Unit, clic: () -> Unit,
) {
    val g = rememberGoutte()
    val portee = rememberCoroutineScope()
    val rangee by rememberUpdatedState(dessus)
    Box(
        modifier.fillMaxHeight().layout { m, c ->
            // en goutte : juste le nom du site
            val r = repli()
            val l = lerp(c.maxWidth.toFloat(), 172.dp.toPx(), r).roundToInt()
            val h = lerp(54.dp.toPx(), 34.dp.toPx(), r).roundToInt()
            val p = m.measure(c.copy(l, l, h, h))
            layout(c.maxWidth, c.maxHeight) { p.place((c.maxWidth - l) / 2, c.maxHeight - h) }
        }.fluide(g, clic = clic).pointerInput(o, taille) {
            awaitEachGesture {
                val doigt = awaitFirstDown(false)
                if (rangee) return@awaitEachGesture
                val vite = VelocityTracker()
                var sens = 0 // 1 : à l'horizontale ; 2 : vers le haut ; 3 : vers le bas
                var x = 0f
                var y = 0f
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == doigt.id } ?: break
                    vite.addPointerInputChange(e)
                    val q = e.positionChange()
                    x += q.x
                    y += q.y
                    if (sens == 0 && (abs(x) > viewConfiguration.touchSlop || abs(y) > viewConfiguration.touchSlop)) {
                        sens = if (abs(x) > abs(y)) 1 else if (y < 0) 2 else 3
                        if (sens == 1) t.photographier()
                        if (sens == 2) grille()
                    }
                    if (sens != 0) e.consume()
                    val i = t.onglets.indexOf(o)
                    if (sens == 1) portee.launch { glisse.snapTo(if (x > 0 && i == 0) x * .25f else x * 1.15f) }
                    if (sens == 2) portee.launch { vitrine.snapTo((-y / (size.height * 5f)).coerceIn(0f, 1f)) }
                    if (!e.pressed) break
                }
                val v = vite.calculateVelocity()
                if (sens == 1) portee.launch {
                    val i = t.onglets.indexOf(o)
                    val s = if (x < 0) 1 else -1
                    val part = (abs(x) > taille.width * .28f || abs(v.x) > 900f && v.x * x > 0) && (s > 0 || i > 0) && !(s > 0 && i == t.onglets.lastIndex && o.url.isEmpty())
                    if (part) {
                        glisse.animateTo(-s * (taille.width + 20.dp.toPx()), spring(1f, 500f, 1f), v.x)
                        t.onglets.getOrNull(i + s)?.let(t::choisir) ?: t.nouveau()
                        glisse.snapTo(0f)
                    } else glisse.animateTo(0f, spring(.7f, 400f, .5f), v.x)
                }
                if (sens == 2) { if (-y > size.height * 1.4f || v.y < -700f) versGrille() else versPage() }
                if (sens == 3) deplier()
            }
        }.verre(d, teinte = couleurs.verreChamp, flou = 3.6.dp, goutte = g).clipToBounds(),
        Alignment.Center,
    ) {
        val clair = o.url.startsWith("http:")
        val nom = when { dessus -> "Nouvel onglet"; o.url.isEmpty() -> "Chercher sur le web"; else -> hoteDe(o.url) }
        key(nom) {
            Row(Modifier.arrivee(y = 30.dp).padding(horizontal = 14.dp).semantics(true) { contentDescription = nom }, Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                if (dessus) Icone(Icones.Plus, null, taille = 21.dp)
                else if (o.url.isEmpty()) Icone(Icones.Chercher, null, couleur = couleurs.doux, taille = 19.dp)
                else Site(t, o.url, 21.dp, b = o.icone)
                Texte(nom, Modifier.weight(1f, false), if (repli() > .5f) Style.petit else Style.nom, if (o.url.isEmpty() && !dessus) couleurs.doux else couleurs.texte, 1)
                if (clair && !dessus && repli() < .5f) Texte("non sécurisé", style = Style.mini, couleur = couleurs.rouge, lignes = 1)
            }
        }
    }
}

// ---- Chercher

private class Idee(val icone: ImageVector?, val page: PageWeb?, val titre: String, val detail: String, val url: String)

private fun idees(t: Toile, q: String, pc: String): List<Idee> {
    val mots = sansAccent(q).lowercase().split(' ').filter(String::isNotEmpty)
    fun va(p: PageWeb) = mots.isNotEmpty() && sansAccent("${p.titre} ${p.url}").lowercase().let { s -> mots.all { it in s } }
    fun adresse(u: String) = u.substringAfter("://").removePrefix("www.").removeSuffix("/")
    val l = ArrayList<Idee>()
    val u = versAdresse(q)
    if (u != null) l += Idee(Icones.Site, null, q.trim(), "Aller à cette adresse", u)
    if (q.isNotBlank() && u == null) l += Idee(Icones.Chercher, null, q.trim(), "Chercher avec ${(MOTEURS[t.carnet.moteur] ?: MOTEURS.getValue("google")).first}", q)
    t.onglets.filter { it !== t.ici && it.url.isNotEmpty() }.map { PageWeb(it.url, it.titre) }.filter(::va).forEach { l += Idee(null, it, it.nom, "Déjà ouvert", it.url) }
    t.carnet.lointains.value.filter(::va).forEach { l += Idee(null, it, it.nom, "Ouvert sur $pc", it.url) }
    t.carnet.favoris.value.filter { !it.ote && va(it) }.forEach { l += Idee(null, it, it.nom, "Favori", it.url) }
    t.carnet.proposer(q, 8).forEach { l += Idee(null, it, it.nom, adresse(it.url), it.url) }
    return l.distinctBy { it.url }.take(6)
}

/** La barre s'ouvre en une grande pièce de verre : la case en bas, près du pouce, et les idées au-dessus. */
@Composable
private fun BoxScope.Palette(d: Decor, t: Toile, ouverte: Boolean, fermer: () -> Unit, aller: (String) -> Unit) {
    val a = LocalActivite.current as NavigateurActivity
    val p = remember { Animatable(0f) }
    var la by remember { mutableStateOf(false) }
    LaunchedEffect(ouverte) { if (ouverte) { la = true; p.animateTo(1f, spring(.68f, 330f, .0005f)) } else if (la) { p.animateTo(0f, spring(1f, 800f, .002f)); la = false } }
    if (!la) return
    val c = couleurs
    val clavier = LocalSoftwareKeyboardController.current
    val foyer = remember { FocusRequester() }
    var s by remember { mutableStateOf(TextFieldValue(t.ici.url, TextRange(0, t.ici.url.length))) }
    var touche by remember { mutableStateOf(false) }
    val q = if (touche) s.text else ""
    val pc = Reglages.pc(a)?.nom ?: "ton PC"
    var l by remember { mutableStateOf(emptyList<Idee>()) }
    LaunchedEffect(q) { l = withContext(Dispatchers.Default) { idees(t, q, pc) } }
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
            }).pointerInput(Unit) { detectTapGestures { } }.animateContentSize(spring(.8f, 420f)),
    ) {
        if (q.isEmpty() && t.ici.url.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(5.dp)) {
            Geste(Icones.Copier, "Copier le lien") { a.copier(t.ici.url); fermer() }
            Geste(Icones.Partager, "Partager") { fermer(); a.partager(t.ici.url, t.ici.titre) }
        }
        Column(Modifier.padding(horizontal = 6.dp).padding(top = 6.dp)) {
            // la meilleure idée est la plus proche de la case
            l.asReversed().forEach { i ->
                key(i.url) {
                    Rangee({ partir(i.url) }) {
                        Box(Modifier.padding(start = 12.dp, end = 14.dp, top = 11.dp, bottom = 11.dp).size(30.dp), Alignment.Center) { if (i.page != null) Site(t, i.page.url, 30.dp, texte = i.page.icone) else Icone(i.icone!!, null, couleur = c.lien, taille = 22.dp) }
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Texte(i.titre, style = Style.nom, lignes = 1)
                            Texte(i.detail, style = Style.mini, couleur = c.doux, lignes = 1)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icone(Icones.Chercher, null, couleur = c.doux, taille = 20.dp)
            BasicTextField(
                s, { if (it.text != s.text) touche = true; s = it }, Modifier.weight(1f).focusRequester(foyer), textStyle = Style.nom.copy(color = c.texte), singleLine = true, cursorBrush = SolidColor(c.lien),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions { if (s.text.isNotBlank()) partir(s.text) },
                decorationBox = { champ -> Box(contentAlignment = Alignment.CenterStart) { if (s.text.isEmpty()) Texte("Une recherche ou une adresse", style = Style.nom, couleur = c.doux, lignes = 1); champ() } },
            )
            if (s.text.isNotEmpty()) Box(Modifier.touche { s = TextFieldValue(""); touche = true }.size(44.dp), Alignment.Center) { Icone(Icones.Croix, "Effacer", couleur = c.doux, taille = 19.dp) }
        }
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
    for (p in l) key(p.url) {
        Rangee({ clic(p.url) }) {
            Site(t, p.url, 36.dp, Modifier.padding(start = 10.dp, end = 13.dp, top = 10.dp, bottom = 10.dp), texte = p.icone)
            Column(Modifier.weight(1f)) {
                Texte(p.nom, style = Style.nom, lignes = 1)
                Texte(p.hote, style = Style.mini, couleur = couleurs.doux, lignes = 1)
            }
            if (dates) Texte(quand(p.date), Modifier.padding(horizontal = 12.dp), Style.mini, couleurs.doux, 1)
        }
    }
}

@Composable
private fun Maison(t: Toile, favoris: List<PageWeb>, aller: (String) -> Unit) {
    val a = LocalActivite.current as NavigateurActivity
    val lointains by t.carnet.lointains.collectAsState()
    val la = if (EchoService.connecte) lointains else emptyList()
    val recentes = remember(t.onglets.size) { t.carnet.proposer("", 6) }
    if (favoris.isEmpty() && la.isEmpty() && recentes.isEmpty()) Box(Modifier.fillMaxSize()) { Invitation(Icones.Site, "On va où ?", "Tape une adresse ou une recherche en bas. Les pages que tu marques d'une étoile se rangeront ici, et sur ton PC.") }
    else LazyColumn(Modifier.fillMaxSize(), contentPadding = margesPage(92.dp)) {
        item { Texte("Navigateur", Modifier.padding(start = 24.dp, top = 22.dp, bottom = 12.dp), Style.titre) }
        items(favoris.chunked(4), { it[0].url }) { l ->
            Row(Modifier.padding(horizontal = 12.dp)) {
                l.forEachIndexed { i, f ->
                    key(f.url) {
                        Column(Modifier.weight(1f).arrivee(y = 500.dp, retard = 24L * i).touche(tenir = { a.aRetirer = f }) { aller(f.url) }.padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(62.dp).verre(LocalFond.current, RoundedCornerShape(20.dp), couleurs.verreCarte, 0.dp, 4.dp), Alignment.Center) { Site(t, f.url, 46.dp, texte = f.icone) }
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

private const val FORME = 1.32f

/** Tous les onglets, et ceux du PC. La page en cours vole de l'écran à sa carte : elle n'est donc pas dessinée ici tant qu'elle bouge. */
@Composable
private fun Vitrine(t: Toile, ouverte: () -> Float, cartes: HashMap<Long, LayoutCoordinates>, choisir: (Onglet) -> Unit, ouvrir: (String) -> Unit) {
    val a = LocalActivite.current as NavigateurActivity
    val lointains by t.carnet.lointains.collectAsState()
    val la = if (EchoService.connecte) lointains else emptyList()
    val etat = rememberLazyGridState(maxOf(0, t.onglets.indexOf(t.ici) + 1))
    LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize().graphicsLayer { val k = lerp(.92f, 1f, ouverte()); scaleX = k; scaleY = k }, etat, margesPage(92.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = { GridItemSpan(2) }) { Texte(if (t.onglets.size > 1) "${t.onglets.size} onglets" else "Onglets", Modifier.padding(start = 24.dp, top = 22.dp, bottom = 4.dp), Style.titre) }
        items(t.onglets, { it.id }) { o ->
            val gauche = t.onglets.indexOf(o) % 2 == 0
            Column(Modifier.animateItem(null, spring(.78f, 380f, androidx.compose.ui.unit.IntOffset(1, 1)), null).padding(start = if (gauche) 14.dp else 0.dp, end = if (gauche) 0.dp else 14.dp).touche(enfonce = .96f) { choisir(o) }.semantics(true) { contentDescription = "Onglet ${o.nom}" }) {
                Box(Modifier.fillMaxWidth().aspectRatio(1 / FORME).onGloballyPositioned { cartes[o.id] = it }.clip(RoundedCornerShape(24.dp)).background(couleurs.carte)) {
                    val i = o.image
                    if (i != null) Image(i, null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.FillWidth)
                    else Box(Modifier.align(Alignment.Center)) { Site(t, o.url, 54.dp, b = o.icone) }
                }
                Row(Modifier.padding(start = 6.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Site(t, o.url, 19.dp, b = o.icone)
                    Texte(o.nom, Modifier.weight(1f).padding(start = 8.dp), Style.petit, graisse = if (o === t.ici) FontWeight.SemiBold else null, lignes = 1)
                    Box(Modifier.touche { t.fermer(o) }.size(40.dp), Alignment.Center) { Icone(Icones.Croix, "Fermer ${o.nom}", couleur = couleurs.doux, taille = 17.dp) }
                }
            }
        }
        if (la.isNotEmpty()) item(span = { GridItemSpan(2) }) { Column { Titre("Sur ${Reglages.pc(a)?.nom ?: "ton PC"}"); ListePages(t, la.take(12), false, ouvrir) } }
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
            Texte("Effacer", Modifier.padding(12.dp), Style.page)
            Choix(Icones.Horloge, "L'historique", "Les pages que tu as vues sur ce téléphone. Tes favoris restent.") { effacer = false; t.carnet.oublier(); n++ }
            Choix(Icones.Poubelle, "Tout ce que les sites ont gardé", "Tu seras déconnecté des sites où tu t'es identifié.", couleurs.rouge) { effacer = false; t.carnet.oublier(); t.toutOublier(); n++; a.dire("C'est effacé.") }
        }
    }) {
        LazyColumn(Modifier.fillMaxSize(), rememberListe(), margesPage(20.dp, 78.dp)) {
            l.groupBy { jourDe(it.date) }.forEach { (jour, pages) ->
                item(jour) { Texte(jour, Modifier.padding(start = 24.dp, top = 18.dp, bottom = 6.dp), Style.nom, graisse = FontWeight.SemiBold) }
                items(pages, { it.url }) { p ->
                    Rangee({ a.pile.fermer(); t.nouveau(p.url) }, Modifier.animateItem(null, spring(.85f, 380f, androidx.compose.ui.unit.IntOffset(1, 1)), null).padding(horizontal = 8.dp), tenir = { t.carnet.oublier(p.url); n++; a.dire("Retirée de l'historique") }) {
                        Site(t, p.url, 36.dp, Modifier.padding(start = 14.dp, end = 13.dp, top = 9.dp, bottom = 9.dp))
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
