package fr.echosystem.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.echosystem.Medias
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Tout bouge avec des ressorts, rien n'apparaît en fondu.
/** Les pages : net, sans dépasser. */
val GLISSE = spring<Float>(1f, 380f, .0005f)
/** Le verre : il dépasse un peu, puis se pose. */
val REBOND = spring<Float>(.58f, 420f, .001f)
/** Sous le doigt. */
val VIF = spring<Float>(.5f, 900f, .001f)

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

/** Une ligne de liste : le fond change sous le doigt, d'un coup. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Rangee(clic: () -> Unit, modifier: Modifier = Modifier, forme: Shape = RoundedCornerShape(22.dp), fond: Color = Color.Transparent, tenir: (() -> Unit)? = null, contenu: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val presse by source.collectIsPressedAsState()
    Row(
        modifier.fillMaxWidth().clip(forme).background(if (presse) couleurs.appui else fond)
            .combinedClickable(source, null, onLongClick = tenir, onClick = clic),
        verticalAlignment = Alignment.CenterVertically, content = contenu,
    )
}

/** La photo, sinon la première lettre du prénom dans sa couleur. */
@Composable
fun Avatar(nom: String, photo: String?, taille: Dp, modifier: Modifier = Modifier, groupe: Boolean = false) {
    val cote = with(LocalDensity.current) { taille.roundToPx() }
    val i = image(photo, cote)
    val (disque, lettre) = teintes(nom, couleurs.nuit)
    Box(modifier.size(taille).clip(CircleShape).background(disque), Alignment.Center) {
        val l = if (groupe) null else initiale(nom)
        when {
            i != null -> Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            l != null -> Texte(l, style = Style.nom, couleur = lettre, graisse = FontWeight.SemiBold, taille = with(LocalDensity.current) { (taille * .43f).toSp() })
            else -> Icone(if (groupe) Icones.Gens else Icones.Personne, null, couleur = lettre, taille = taille * .5f)
        }
    }
}

@Composable
fun BoutonVerre(d: Decor, icone: ImageVector, nom: String, modifier: Modifier = Modifier, taille: Dp = 50.dp, couleur: Color = couleurs.texte, teinte: Color = couleurs.verre, actif: Boolean = true, dessin: Modifier = Modifier, clic: () -> Unit) =
    Box(modifier.touche(actif, 1.12f, clic = clic).size(taille).verre(d, teinte = teinte), Alignment.Center) { Icone(icone, nom, dessin, couleur, taille * .46f) }

@Composable
fun BoutonPlein(texte: String, modifier: Modifier = Modifier, couleur: Color = couleurs.accent, encre: Color = Color.White, actif: Boolean = true, clic: () -> Unit) =
    Box(modifier.touche(actif, .96f, clic = clic).height(54.dp).clip(CircleShape).background(if (actif) couleur else couleurs.appui).padding(horizontal = 26.dp), Alignment.Center) {
        Texte(texte, style = Style.nom, couleur = if (actif) encre else couleurs.doux, graisse = FontWeight.SemiBold, lignes = 1)
    }

@Composable
fun Champ(
    valeur: String, changer: (String) -> Unit, indice: String, modifier: Modifier = Modifier, style: TextStyle = Style.corps, lignes: Int = 1,
    options: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default,
) = BasicTextField(
    valeur, changer, modifier, textStyle = style.copy(color = couleurs.texte), singleLine = lignes == 1, maxLines = lignes,
    keyboardOptions = options, keyboardActions = actions, cursorBrush = SolidColor(couleurs.lien),
    decorationBox = { champ -> Box(contentAlignment = Alignment.CenterStart) { if (valeur.isEmpty()) Texte(indice, style = style, couleur = couleurs.doux, lignes = 1); champ() } },
)

@Composable
fun Interrupteur(oui: Boolean, modifier: Modifier = Modifier) {
    val x = animateFloatAsState(if (oui) 1f else 0f, REBOND, label = "interrupteur")
    Box(modifier.size(52.dp, 32.dp).clip(CircleShape).background(if (oui) couleurs.accent else couleurs.appui).padding(3.dp)) {
        Box(Modifier.graphicsLayer { translationX = x.value * 20.dp.toPx() }.size(26.dp).background(Color.White, CircleShape))
    }
}

/** Rend le haut de l'écran lisible quand la liste passe sous l'heure, la batterie et les boutons. */
@Composable
fun BoxScope.Voile(hauteur: Dp = 18.dp) {
    val f = couleurs.fond
    Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(f.copy(alpha = .94f)))
        // deux dégradés simples plutôt qu'un seul à plusieurs couleurs, qui fait planter l'émulateur
        Box(Modifier.fillMaxWidth().height(hauteur * .4f).background(Brush.verticalGradient(listOf(f.copy(alpha = .94f), f.copy(alpha = .8f)))))
        Box(Modifier.fillMaxWidth().height(hauteur * .6f).background(Brush.verticalGradient(listOf(f.copy(alpha = .8f), f.copy(alpha = 0f)))))
    }
}

/** L'espace à laisser autour d'une liste : les barres du téléphone, le clavier s'il est ouvert, et ce qui flotte. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun margesPage(bas: Dp, haut: Dp = 0.dp): PaddingValues {
    val b = WindowInsets.systemBars.union(WindowInsets.imeAnimationTarget).asPaddingValues()
    return PaddingValues(top = b.calculateTopPadding() + haut, bottom = b.calculateBottomPadding() + bas)
}

/** Une page et ce qui flotte dessus. Le verre de [dessus] laisse voir [contenu]. */
@Composable
fun Ecran(dessus: @Composable BoxScope.(Decor) -> Unit, contenu: @Composable BoxScope.() -> Unit) {
    val d = rememberDecor()
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().decor(d).background(couleurs.fond), content = contenu)
        dessus(d)
    }
}

/** Arrive en rebondissant depuis [x], [y] (en points) ou en grossissant depuis [echelle]. */
@Composable
fun Modifier.arrivee(x: Dp = 0.dp, y: Dp = 0.dp, echelle: Float = 1f): Modifier {
    val a = remember { Animatable(1f) }
    LaunchedEffect(Unit) { a.animateTo(0f, REBOND) }
    return graphicsLayer {
        translationX = x.toPx() * a.value
        translationY = y.toPx() * a.value
        (1f - (1f - echelle) * a.value).let { scaleX = it; scaleY = it }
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
            .verre(d, RoundedCornerShape(34.dp), couleurs.fond.copy(alpha = if (couleurs.nuit) .74f else .78f), 18.dp, 24.dp)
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
        BoutonPlein("Annuler", Modifier.weight(1f), couleurs.appui, couleurs.texte, clic = fermer)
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
        Box(Modifier.arrivee(echelle = .4f).size(84.dp).background(couleurs.carte, CircleShape), Alignment.Center) { Icone(icone, null, couleur = couleurs.lien, taille = 36.dp) }
        Texte(titre, Modifier.padding(top = 20.dp), Style.page, align = TextAlign.Center)
        Texte(texte, Modifier.padding(top = 8.dp), couleur = couleurs.doux, align = TextAlign.Center)
        if (bouton != null) BoutonPlein(bouton, Modifier.padding(top = 22.dp), clic = clic)
    }

// ---- Les pages

@Stable
class Entree<T : Any>(val page: T, depart: Float) {
    val x = Animatable(depart)
    /** Fermée : elle repart vers la droite. */
    var part by mutableStateOf(false)
    /** S'efface dès que celle qui la recouvre est en place. */
    var remplacee by mutableStateOf(false)
}

/** La pile des pages ouvertes. La nouvelle arrive de la droite et pousse un peu l'ancienne. */
@Stable
class Pile<T : Any>(premiere: T) {
    val entrees = mutableStateListOf(Entree(premiere, 0f))
    val page: T get() = entrees.last { !it.part }.page
    val dessous: T? get() = entrees.filter { !it.part && !it.remplacee }.dropLast(1).lastOrNull()?.page
    val seule get() = dessous == null

    fun ouvrir(p: T) { entrees += Entree(p, 1f) }
    fun fermer() { if (!seule) entrees.last { !it.part }.part = true }

    /** Revient à la première page, puis ouvre celle-ci par-dessus. */
    fun depuisLeDebut(p: T) {
        while (entrees.size > 1) entrees.removeAt(entrees.lastIndex)
        ouvrir(p)
    }

    /** Ouvre une page à la place de celle-ci : le retour ne repassera pas par elle. */
    fun remplacer(p: T) { entrees.last { !it.part }.remplacee = true; ouvrir(p) }
}

@Composable
fun <T : Any> Pages(pile: Pile<T>, contenu: @Composable (T) -> Unit) {
    val portee = rememberCoroutineScope()
    PredictiveBackHandler(!pile.seule) { gestes ->
        val e = pile.entrees.last { !it.part }
        try {
            gestes.collect { e.x.snapTo(it.progress * .35f) }
            pile.fermer()
        } catch (c: CancellationException) {
            portee.launch { e.x.animateTo(0f, REBOND) }
            throw c
        }
    }
    val large = 18.dp
    Box(Modifier.fillMaxSize().background(couleurs.fond)) {
        pile.entrees.forEachIndexed { i, e ->
            key(e) {
                val dessus = pile.entrees.getOrNull(i + 1)
                val cachee by remember(dessus) { derivedStateOf { dessus != null && !dessus.part && dessus.x.value == 0f } }
                LaunchedEffect(e.part) {
                    if (e.part) { e.x.animateTo(1f, GLISSE); pile.entrees.remove(e) }
                    else { e.x.animateTo(0f, GLISSE); if (!e.remplacee) pile.entrees.removeAll { it.remplacee } }
                }
                Box(
                    Modifier.fillMaxSize()
                        .layout { m, c ->
                            val p = m.measure(c)
                            // une page entièrement recouverte n'est ni dessinée ni touchable, mais garde son état
                            layout(p.width, p.height) {
                                if (!cachee) p.placeWithLayer(0, 0) {
                                    translationX = p.width * (e.x.value - .26f * (1f - (dessus?.x?.value ?: 1f)))
                                    shadowElevation = if (e.x.value > 0f) large.toPx() else 0f
                                }
                            }
                        }
                        .pointerInput(Unit) { },
                ) { contenu(e.page) }
            }
        }
    }
}

fun Context.dire(texte: String) = Toast.makeText(this, texte, Toast.LENGTH_LONG).show()
