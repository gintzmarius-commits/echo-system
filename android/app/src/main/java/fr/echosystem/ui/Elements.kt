package fr.echosystem.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.echosystem.Medias
import kotlin.math.abs
import kotlin.math.tanh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Tout bouge avec des ressorts, rien n'apparaît en fondu. Mêmes réglages que sur le PC (mouvement.js).
/** Ce qui traverse l'écran : dépasse de 4 %, puis se pose. */
val DOUX = spring<Float>(.715f, 330f, .0005f)
/** Une page qui s'ouvre ou se ferme : tout glisse d'un bloc et s'arrête sans rebond. */
val NET = spring<Float>(1f, 300f, .0005f)
/** Ce qui surgit. */
val REBOND = spring<Float>(.575f, 400f, .001f)
/** Sous le doigt. */
val VIF = spring<Float>(.5f, 900f, .001f)
/** Une goutte qu'on vient de lâcher : elle tremble avant de s'arrêter. */
val GELEE = spring<Float>(.36f, 460f, .002f)
internal val GELEE_2D = spring(.36f, 460f, Offset(.4f, .4f))

/** Une attente entre deux mouvements. Elle suit la vitesse d'animation réglée dans Android. */
suspend fun attendre(ms: Long) = delay((ms * (currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f)).toLong())

private val lecteurs = Dispatchers.IO.limitedParallelism(4)

/** L'image demandée, dès qu'elle est lue. Celles déjà vues s'affichent dès la première image. */
@Composable
fun image(id: String?, cote: Int): ImageBitmap? {
    if (id == null) return null
    val ctx = LocalContext.current.applicationContext
    var b by remember(id, cote) { mutableStateOf(Medias.enMemoire(id, cote)?.asImageBitmap()) }
    LaunchedEffect(id, cote) { if (b == null) b = withContext(lecteurs) { Medias.lire(ctx, id, cote)?.asImageBitmap() } }
    return b
}

@Composable
fun Icone(v: ImageVector, nom: String?, modifier: Modifier = Modifier, couleur: Color = couleurs.texte, taille: Dp = 24.dp) =
    Image(rememberVectorPainter(v), nom, modifier.size(taille), colorFilter = ColorFilter.tint(couleur))

/** S'enfonce sous le doigt puis rebondit. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.touche(actif: Boolean = true, enfonce: Float = .92f, tenir: (() -> Unit)? = null, clic: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val presse by source.collectIsPressedAsState()
    val k = animateFloatAsState(if (presse) enfonce else 1f, VIF, label = "touche")
    return graphicsLayer { scaleX = k.value; scaleY = k.value }
        .combinedClickable(source, null, actif, role = Role.Button, onLongClick = tenir, onClick = clic)
}

/** Ce qui déforme une pièce de verre : le doigt posé dessus, son élan, et le tremblement quand il la lâche. */
@Stable
class Goutte(internal val portee: CoroutineScope) {
    internal val presse = Animatable(0f)
    internal val tire = Animatable(Offset.Zero, Offset.VectorConverter)
    internal var doigt by mutableStateOf(Offset.Zero)

    /** Une secousse sans doigt : quelque chose vient de partir d'ici, ou d'y arriver. */
    fun secouer(x: Float, y: Float) { portee.launch { tire.animateTo(Offset.Zero, GELEE_2D, Offset(x, y)) } }
}

@Composable
fun rememberGoutte(): Goutte {
    val portee = rememberCoroutineScope()
    return remember { Goutte(portee) }
}

/** Le verre sous le doigt : il gonfle, s'étire vers lui comme une goutte, puis tremble en reprenant sa forme. */
fun Modifier.elastique(g: Goutte): Modifier = graphicsLayer {
    val t = g.tire.value
    val n = t.getDistance()
    val e = if (n > 0f) tanh(n / 80.dp.toPx()) else 0f
    val u = if (n > 0f) t / n else Offset.Zero
    val recul = 14.dp.toPx() * e
    translationX = u.x * recul
    translationY = u.y * recul
    // il s'allonge dans le sens où on tire et s'amincit de l'autre, d'autant de points quelle que soit sa taille
    val gonfle = 8.dp.toPx() * g.presse.value
    val long = 14.dp.toPx() * e
    val sens = u.x * u.x - u.y * u.y
    if (size.width > 0f && size.height > 0f) {
        scaleX = 1f + (gonfle + long * if (sens > 0) sens else sens * .6f) / size.width
        scaleY = 1f + (gonfle - long * if (sens > 0) sens * .6f else sens) / size.height
    }
}.pointerInput(g) {
    awaitEachGesture {
        val d = awaitFirstDown(false, PointerEventPass.Initial)
        g.doigt = d.position
        g.portee.launch { g.presse.animateTo(1f, VIF) }
        while (true) {
            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == d.id } ?: break
            if (!c.pressed) break
            g.doigt = c.position
            val t = c.position - d.position
            g.portee.launch { g.tire.snapTo(t) }
        }
        g.portee.launch { g.presse.animateTo(0f, GELEE) }
        g.portee.launch { g.tire.animateTo(Offset.Zero, GELEE_2D) }
    }
}

/** Une pièce de verre sur laquelle on appuie. L'étirer lentement n'est pas la tenir. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.fluide(g: Goutte, actif: Boolean = true, tenir: (() -> Unit)? = null, clic: () -> Unit): Modifier {
    val pas = LocalViewConfiguration.current.touchSlop
    return (if (actif) elastique(g) else this).combinedClickable(remember { MutableInteractionSource() }, null, actif, role = Role.Button,
        onLongClick = tenir?.let { f -> { if (g.tire.value.getDistance() < pas) f() } }, onClick = clic)
}

/** Une ligne de liste : elle s'enfonce sous le doigt, puis revient. [toucher] : dès qu'il se pose, pour prendre de l'avance. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Rangee(
    clic: () -> Unit, modifier: Modifier = Modifier, forme: Shape = RoundedCornerShape(22.dp), fond: Color = Color.Transparent, tenir: (() -> Unit)? = null,
    toucher: (() -> Unit)? = null, contenu: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val presse by source.collectIsPressedAsState()
    val k = animateFloatAsState(if (presse) .955f else 1f, VIF, label = "rangee")
    if (toucher != null) LaunchedEffect(presse) { if (presse) toucher() }
    Row(
        modifier.graphicsLayer { scaleX = k.value; scaleY = k.value }.fillMaxWidth().clip(forme).background(if (presse) couleurs.appui else fond)
            .combinedClickable(source, null, onLongClick = tenir, onClick = clic),
        verticalAlignment = Alignment.CenterVertically, content = contenu,
    )
}

/** La photo, sinon la première lettre du prénom dans sa couleur. [vol] : son nom si elle peut s'envoler vers la page suivante. */
@Composable
fun Avatar(nom: String, photo: String?, taille: Dp, modifier: Modifier = Modifier, groupe: Boolean = false, vol: Any? = null, nuit: Boolean = couleurs.nuit) {
    val cote = with(LocalDensity.current) { taille.roundToPx() }
    val i = image(photo, cote)
    val (disque, lettre) = teintes(nom, nuit)
    Box(modifier.then(if (vol == null) Modifier else Modifier.envolable(vol)).size(taille).clip(CircleShape).background(disque), Alignment.Center) {
        val l = if (groupe) null else initiale(nom)
        when {
            i != null -> Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            l != null -> Texte(l, style = Style.nom, couleur = lettre, graisse = FontWeight.SemiBold, taille = with(LocalDensity.current) { (taille * .43f).toSp() })
            else -> Icone(if (groupe) Icones.Gens else Icones.Personne, null, couleur = lettre, taille = taille * .5f)
        }
    }
}

@Composable
fun BoutonVerre(d: Decor?, icone: ImageVector, nom: String, modifier: Modifier = Modifier, taille: Dp = 50.dp, couleur: Color = couleurs.texte, teinte: Color = couleurs.verre, actif: Boolean = true, dessin: Modifier = Modifier, clic: () -> Unit) {
    val g = rememberGoutte()
    Box(modifier.fluide(g, actif, clic = clic).size(taille).verre(d, teinte = teinte, flou = 2.dp, goutte = g), Alignment.Center) { Icone(icone, nom, dessin, couleur, taille * .46f) }
}

/** Un bouton de verre coloré, avec son texte. */
@Composable
fun BoutonPlein(texte: String, modifier: Modifier = Modifier, couleur: Color = couleurs.accent, encre: Color = Color.White, actif: Boolean = true, clic: () -> Unit) {
    val g = rememberGoutte()
    Box(modifier.fluide(g, actif, clic = clic).height(54.dp).verre(LocalFond.current, teinte = if (actif) couleur.copy(alpha = .84f) else couleurs.verre, flou = 0.dp, ombre = 5.dp, goutte = g).padding(horizontal = 26.dp), Alignment.Center) {
        Texte(texte, style = Style.nom, couleur = if (actif) encre else couleurs.doux, graisse = FontWeight.SemiBold, lignes = 1)
    }
}

/** Une carte de verre posée dans la page. */
@Composable
fun Modifier.carte(rayon: Dp = 28.dp): Modifier = verre(LocalFond.current, RoundedCornerShape(rayon), couleurs.verreCarte, 0.dp, 4.dp)

@Composable
fun Champ(
    valeur: String, changer: (String) -> Unit, indice: String, modifier: Modifier = Modifier, style: TextStyle = Style.corps, lignes: Int = 1,
    options: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default,
) = BasicTextField(
    valeur, changer, modifier, textStyle = style.copy(color = couleurs.texte), singleLine = lignes == 1, maxLines = lignes,
    keyboardOptions = options, keyboardActions = actions, cursorBrush = SolidColor(couleurs.lien),
    decorationBox = { champ -> Box(contentAlignment = Alignment.CenterStart) { if (valeur.isEmpty()) Texte(indice, style = style, couleur = couleurs.doux, lignes = 1); champ() } },
)

/** Rend le haut de l'écran lisible quand la liste passe sous l'heure, la batterie et les boutons : le [fond] revient par-dessus, de plus en plus fort. */
@Composable
fun BoxScope.Voile(hauteur: Dp = 18.dp, fond: Decor? = LocalFond.current) {
    val c = couleurs.fond
    val heure = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var ici: LayoutCoordinates? by remember { mutableStateOf(null, neverEqualPolicy()) }
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(heure + hauteur).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; clip = true }
            .onGloballyPositioned { ici = it }.drawBehind {
                drawRect(c)
                val a = ici
                if (fond != null && a != null && a.isAttached) montrer(fond, a)
                // deux dégradés simples plutôt qu'un seul à plusieurs couleurs, qui fait planter l'émulateur
                val h = heure.toPx()
                val m = h + (size.height - h) * .4f
                fun masque(y: Float, bas: Float, de: Float, a: Float) =
                    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = de), Color.Black.copy(alpha = a)), y, bas), Offset(0f, y), Size(size.width, bas - y), blendMode = BlendMode.DstIn)
                masque(0f, h, .94f, .94f)
                masque(h, m, .94f, .8f)
                masque(m, size.height, .8f, 0f)
            },
    )
}

/** Une liste qui prépare d'avance ce qui va apparaître et garde un moment ce qui vient de sortir : presque rien à fabriquer pendant qu'elle défile. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberListe(): LazyListState = rememberLazyListState(LazyLayoutCacheWindow(700.dp, 350.dp))

/** L'espace à laisser autour d'une liste : les barres du téléphone, le clavier s'il est ouvert, et ce qui flotte. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun margesPage(bas: Dp, haut: Dp = 0.dp): PaddingValues {
    val b = WindowInsets.systemBars.union(WindowInsets.imeAnimationTarget).asPaddingValues()
    return PaddingValues(top = b.calculateTopPadding() + haut, bottom = b.calculateBottomPadding() + bas)
}

/**
 * Une page et ce qui flotte dessus. Le verre de [dessus] laisse voir [contenu], et derrière lui le fond de l'appli.
 * [ambiance] : la couleur des grandes courbes du fond, pour les pages faites de cartes de verre, et leur [dose]. Les listes restent sur un fond uni.
 */
@Composable
fun Ecran(dessus: @Composable BoxScope.(Decor) -> Unit, ambiance: Color? = null, dose: () -> Float = { 1f }, contenu: @Composable BoxScope.() -> Unit) {
    val e = LocalEntree.current
    val d = rememberDecor(LocalFond.current, e)
    SideEffect { if (e != null) { e.decor = d; e.ambiance = ambiance; e.dose = dose } }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().decor(d), content = contenu)
        CompositionLocalProvider(LocalFond provides (LocalFond.current ?: d)) { dessus(d) }
    }
}

/** Arrive en rebondissant depuis [x], [y] (en points) ou en grossissant depuis [echelle]. S'étire dans le sens où il va. */
@Composable
fun Modifier.arrivee(x: Dp = 0.dp, y: Dp = 0.dp, echelle: Float = 1f, retard: Long = 0): Modifier {
    val a = remember { Animatable(1f) }
    LaunchedEffect(Unit) { attendre(retard); a.animateTo(0f, REBOND) }
    return graphicsLayer {
        translationX = x.toPx() * a.value
        translationY = y.toPx() * a.value
        val k = 1f - (1f - echelle) * a.value
        val e = if (echelle == 1f) (abs(a.velocity) * .011f).coerceAtMost(.12f) else 0f
        val couche = abs(x.value) > abs(y.value)
        scaleX = k * if (couche) 1f + e else 1f - e * .5f
        scaleY = k * if (couche) 1f - e * .5f else 1f + e
    }
}

/** Un panneau de verre qui monte du bas. */
@Composable
fun BoxScope.Feuille(d: Decor, ouverte: Boolean, fermer: () -> Unit, contenu: @Composable ColumnScope.() -> Unit) {
    val y = remember { Animatable(1f) }
    var la by remember { mutableStateOf(false) }
    LaunchedEffect(ouverte) {
        if (ouverte) { la = true; y.animateTo(0f, REBOND) } else if (la) { y.animateTo(1f, spring(1f, 700f, .002f)); la = false }
    }
    if (!la) return
    BackHandler(ouverte, fermer)
    if (ouverte) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { fermer() } })
    Column(
        Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = y.value * size.height }
            .imePadding().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth()
            .verre(d, RoundedCornerShape(34.dp), couleurs.fond.copy(alpha = if (couleurs.nuit) .62f else .6f), 11.dp, 24.dp)
            .pointerInput(Unit) { detectTapGestures { } }.padding(12.dp),
        content = contenu,
    )
}

/** Une question avec une réponse qui agit et une autre qui ferme. */
@Composable
fun ColumnScope.Question(titre: String, texte: String, oui: String, fermer: () -> Unit, danger: Boolean = false, action: () -> Unit) {
    Texte(titre, Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp), Style.page)
    Texte(texte, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), couleur = couleurs.doux)
    Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
        BoutonPlein("Annuler", Modifier.weight(1f), couleurs.verreCarte, couleurs.texte, clic = fermer)
        BoutonPlein(oui, Modifier.weight(1f), if (danger) couleurs.rouge else couleurs.accent) { action(); fermer() }
    }
}

@Composable
fun Choix(icone: ImageVector, texte: String, detail: String = "", couleur: Color = couleurs.texte, clic: () -> Unit) = Rangee(clic) {
    Icone(icone, null, Modifier.padding(14.dp), couleur, 22.dp)
    Column(Modifier.weight(1f).padding(vertical = 13.dp)) {
        Texte(texte, style = Style.nom, couleur = couleur, lignes = 1)
        if (detail.isNotEmpty()) Texte(detail, style = Style.petit, couleur = couleurs.doux, lignes = 1)
    }
}

/** Quand il n'y a rien à montrer : on dit quoi faire. */
@Composable
fun BoxScope.Invitation(icone: ImageVector, titre: String, texte: String, bouton: String? = null, clic: () -> Unit = {}) =
    Column(Modifier.align(Alignment.Center).padding(horizontal = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val g = rememberGoutte()
        Box(Modifier.arrivee(y = (-420).dp).elastique(g).size(96.dp).verre(LocalFond.current, flou = 0.dp, goutte = g), Alignment.Center) { Icone(icone, null, couleur = couleurs.lien, taille = 38.dp) }
        Texte(titre, Modifier.padding(top = 20.dp), Style.page, align = TextAlign.Center)
        Texte(texte, Modifier.padding(top = 8.dp), couleur = couleurs.doux, align = TextAlign.Center)
        if (bouton != null) BoutonPlein(bouton, Modifier.padding(top = 22.dp), clic = clic)
    }

// ---- Les pages

/** Une page ouverte. [vol] : la photo d'où elle est partie, et où elle reviendra. */
@Stable
class Entree<T : Any>(val page: T, depart: Float, val vol: Any? = null) {
    val x = Animatable(depart)
    /** Le geste de retour, tant que le doigt la tire. */
    val geste = Animatable(0f)
    /** Fermée : elle repart vers la droite. */
    var part by mutableStateOf(false)
    /** S'efface dès que celle qui la recouvre est en place. */
    var remplacee by mutableStateOf(false)
    var ambiance: Color? by mutableStateOf(null)
    internal var dose: () -> Float = { 1f }
    /** 1 hors de l'écran, 0 à sa place. */
    val place: Float get() = x.value + geste.value * (1f - x.value)

    internal var sous: Entree<*>? = null
    internal var decor: Decor? = null
    internal var coin: LayoutCoordinates? = null
    internal var largeur = 0
    /** La pièce qui part de [vol] est prête : la photo de départ peut lui laisser la place. */
    internal var enVol by mutableStateOf(false)
}

val LocalEntree = staticCompositionLocalOf<Entree<*>?> { null }

/** La pile des pages ouvertes, comme sur une pellicule : la nouvelle arrive de la droite et pousse l'ancienne. */
@Stable
class Pile<T : Any>(premiere: T) {
    val entrees = mutableStateListOf(Entree(premiere, 0f))
    val page: T get() = entrees.last { !it.part }.page
    val dessous: T? get() = entrees.filter { !it.part && !it.remplacee }.dropLast(1).lastOrNull()?.page
    val seule get() = dessous == null
    /** Où sont les photos qui peuvent s'envoler. */
    internal val photos = HashMap<Any, LayoutCoordinates>()

    fun ouvrir(p: T, vol: Any? = null) { entrees += Entree(p, 1f, vol) }
    fun fermer() { if (!seule) entrees.last { !it.part }.part = true }

    /** Revient à la première page, puis ouvre celle-ci par-dessus. */
    fun depuisLeDebut(p: T) {
        while (entrees.size > 1) entrees.removeAt(entrees.lastIndex)
        ouvrir(p)
    }

    /** Ouvre une page à la place de celle-ci : le retour ne repassera pas par elle. */
    fun remplacer(p: T) { entrees.last { !it.part }.remplacee = true; ouvrir(p) }

    /** La place de la photo d'où [e] est partie, dans sa page. Null si elle n'est plus à l'écran. */
    internal fun depart(e: Entree<*>): Rect? {
        val c = photos[e.vol ?: return null]?.takeIf { it.isAttached } ?: return null
        return e.sous?.coin?.takeIf { it.isAttached }?.localBoundingBoxOf(c, false)
    }
}

/** Une photo qui peut s'envoler vers la page suivante. Pendant ce temps, sa place reste vide : une seule photo à l'écran. */
@Composable
fun Modifier.envolable(vol: Any): Modifier {
    val pile = LocalActivite.current.pile
    val moi = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(vol) { onDispose { if (pile.photos[vol] === moi[0]) pile.photos.remove(vol) } }
    return onGloballyPositioned { moi[0] = it; pile.photos[vol] = it }.graphicsLayer { alpha = if (pile.entrees.any { it.vol == vol && it.enVol }) 0f else 1f }
}

private val COURBES = arrayOf(Triple(-.1f, -.066f, .8f), Triple(1.046f, .61f, .73f), Triple(.146f, 1.07f, .8f))

/** Trois grandes courbes, pâles mais nettes : le fond reste calme, et le verre a des lignes à courber. */
internal fun DrawScope.courbes(teinte: Color, c: Couleurs, k: Float) {
    if (k <= 0f) return
    val tsl = FloatArray(3).also { android.graphics.Color.colorToHSV(teinte.toArgb(), it) }
    val l = maxOf(size.width, size.height * .45f)
    COURBES.forEachIndexed { i, (x, y, r) ->
        val vive = Color.hsv((tsl[0] + intArrayOf(0, 26, -22)[i] + 360f) % 360f, tsl[1], tsl[2])
        val o = Offset(size.width * x, size.height * y)
        val bord = lerp(c.fond, vive, if (c.nuit) .24f else .14f)
        val coeur = lerp(c.fond, vive, if (c.nuit) .13f else .06f)
        drawCircle(Brush.radialGradient(listOf(coeur, bord), o, l * r * k), l * r * k, o)
    }
}

@Composable
fun <T : Any> Pages(pile: Pile<T>, contenu: @Composable (T) -> Unit) {
    val portee = rememberCoroutineScope()
    PredictiveBackHandler(!pile.seule) { gestes ->
        val e = pile.entrees.last { !it.part }
        try {
            gestes.collect { e.geste.snapTo(it.progress * .35f) }
            pile.fermer()
        } catch (c: CancellationException) {
            portee.launch { e.geste.animateTo(0f, REBOND) }
            throw c
        }
    }
    val c = couleurs
    val fond = rememberDecor()
    Box(Modifier.fillMaxSize()) {
        // Le fond ne glisse pas avec les pages : ses courbes gonflent et se retirent avec elles.
        Box(Modifier.fillMaxSize().decor(fond).background(c.fond).drawBehind {
            pile.entrees.forEachIndexed { i, e -> e.ambiance?.let { courbes(it, c, e.dose() * (1f - e.place) * (pile.entrees.getOrNull(i + 1)?.place ?: 1f)) } }
        })
        CompositionLocalProvider(LocalFond provides fond) {
            pile.entrees.forEachIndexed { i, e ->
                key(e) {
                    val dessus = pile.entrees.getOrNull(i + 1)
                    e.sous = pile.entrees.getOrNull(i - 1)
                    val cachee by remember(dessus) { derivedStateOf { dessus != null && !dessus.part && dessus.place == 0f } }
                    LaunchedEffect(e.part) {
                        if (e.part) { e.x.animateTo(1f, NET); pile.entrees.remove(e) }
                        else { e.x.animateTo(0f, NET); if (!e.remplacee) pile.entrees.removeAll { it.remplacee } }
                    }
                    Box(
                        Modifier.fillMaxSize()
                            .layout { m, k ->
                                val p = m.measure(k)
                                e.largeur = p.width
                                // une page poussée hors de l'écran n'est ni dessinée ni touchable, mais garde son état
                                layout(p.width, p.height) { if (!cachee) p.placeWithLayer(0, 0) { translationX = p.width * (e.place - 1f + (dessus?.place ?: 1f)) } }
                            }
                            .onGloballyPositioned { e.coin = it }
                            .pointerInput(Unit) { },
                    ) { CompositionLocalProvider(LocalEntree provides e) { contenu(e.page) } }
                }
            }
        }
    }
}

fun Context.dire(texte: String) = Toast.makeText(this, texte, Toast.LENGTH_LONG).show()
