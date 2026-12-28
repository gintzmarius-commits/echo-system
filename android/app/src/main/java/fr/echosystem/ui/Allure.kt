package fr.echosystem.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import fr.echosystem.Apparence
import fr.echosystem.Fil
import fr.echosystem.Medias
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Les fonds proposés : leur nom de code, le même que sur le PC (allure.js), et ce qu'on lit. */
private val FONDS = listOf("" to "Uni", "courbes" to "Courbes", "degrade" to "Dégradé", "gouttes" to "Gouttes", "vagues" to "Vagues")

/** La même couleur, un peu plus loin sur le cercle des teintes. */
private fun Color.tourner(degres: Float): Color {
    val t = FloatArray(3).also { android.graphics.Color.colorToHSV(toArgb(), it) }
    return Color.hsv((t[0] + degres + 360f) % 360f, t[1], t[2])
}

// Où sont les gouttes du fond « gouttes » : x et y dans l'écran, rayon par rapport à sa largeur.
private val PLUIE = floatArrayOf(
    .16f, .1f, .085f, .62f, .06f, .035f, .84f, .16f, .11f, .4f, .2f, .05f, .08f, .3f, .04f, .7f, .33f, .06f, .28f, .4f, .12f, .92f, .44f, .045f, .58f, .5f, .085f,
    .1f, .56f, .06f, .8f, .62f, .125f, .36f, .66f, .04f, .18f, .76f, .1f, .6f, .79f, .055f, .9f, .86f, .07f, .42f, .92f, .09f, .06f, .95f, .045f,
)

/** Un des fonds dessinés, dans la couleur [vif] de la conversation. */
private fun DrawScope.motif(nom: String, vif: Color, c: Couleurs) {
    fun pale(k: Float, d: Float = 0f) = lerp(c.fond, vif.tourner(d), if (c.nuit) k * 1.5f else k)
    val (l, h) = size
    when (nom) {
        "courbes" -> { drawRect(pale(.05f)); courbes(vif, c, 1f) } // teinté partout : les bulles blanches se voient aussi entre deux courbes
        "degrade" -> drawRect(Brush.linearGradient(listOf(pale(.26f, -16f), pale(.1f, 26f)), Offset.Zero, Offset(l * .7f, h)))
        "gouttes" -> {
            drawRect(pale(.05f))
            for (i in PLUIE.indices step 3) {
                val o = Offset(PLUIE[i] * l, PLUIE[i + 1] * h)
                val r = PLUIE[i + 2] * l
                drawCircle(Brush.radialGradient(listOf(pale(.05f), pale(.22f, if (i % 2 == 0) 14f else -12f)), o + Offset(-r * .34f, -r * .4f), r * 1.55f), r, o)
                drawCircle(Color.White.copy(alpha = if (c.nuit) .16f else .9f), r * .13f, o + Offset(-r * .4f, -r * .44f))
            }
        }
        "vagues" -> {
            drawRect(pale(.04f))
            for (i in 0..3) {
                val y = h * (.46f + .15f * i)
                val long = l * (1.5f - .2f * i)
                val vague = Path().apply {
                    moveTo(0f, h)
                    for (p in 0..32) { val x = l * p / 32; lineTo(x, y + sin(x / long * 2 * PI.toFloat() + 1.9f * i) * h * .035f) }
                    lineTo(l, h)
                    close()
                }
                drawPath(vague, pale(.09f + .055f * i, i * 9f))
            }
        }
        else -> drawRect(c.fond)
    }
}

/** La photo remplit l'écran, centrée. */
private fun DrawScope.photo(i: ImageBitmap) {
    val k = maxOf(size.width / i.width, size.height / i.height)
    val (l, h) = i.width * k to i.height * k
    drawImage(i, dstOffset = IntOffset(((size.width - l) / 2).roundToInt(), ((size.height - h) / 2).roundToInt()), dstSize = IntSize(l.roundToInt(), h.roundToInt()))
}

/** Le fond d'une conversation. Un nouveau s'étale comme une goutte depuis [depuis], l'endroit qu'on vient de toucher. */
@Composable
fun Papier(a: Apparence, depuis: () -> Offset) {
    val c = couleurs
    val vif = c.accent
    val photo = image(a.photo, Medias.ECRAN)
    // ce qui se dessine : le nom du motif, sa couleur, et la photo une fois lue
    val voulu = remember(a.fond, vif, photo, c.nuit) { if (a.photo != null && photo == null) null else Triple(if (a.photo == null) a.fond else "", vif, photo) }
    var pose by remember { mutableStateOf(voulu) }
    val etale = remember { Animatable(0f) }
    LaunchedEffect(voulu) {
        if (voulu == null || voulu == pose) return@LaunchedEffect
        etale.animateTo(1f, spring(1f, 70f, .002f))
        pose = voulu
        etale.snapTo(0f)
    }
    val trace = remember { Path() }
    fun DrawScope.poser(x: Triple<String, Color, ImageBitmap?>?) { val i = x?.third; if (i != null) photo(i) else motif(x?.first ?: "", x?.second ?: vif, c) }
    Canvas(Modifier.fillMaxSize()) {
        poser(pose)
        if (voulu == null || voulu == pose || etale.value == 0f) return@Canvas
        val o = depuis()
        val loin = hypot(maxOf(o.x, size.width - o.x), maxOf(o.y, size.height - o.y))
        trace.rewind()
        trace.addOval(Rect(o, loin * etale.value))
        clipPath(trace) { poser(voulu) }
    }
}

/** Les couleurs sur une ligne. L'anneau glisse de l'une à l'autre. */
@Composable
fun ChoixCouleur(actuelle: Int, choisir: (Int) -> Unit) {
    val c = couleurs
    val rang = animateFloatAsState(actuelle.toFloat(), REBOND, label = "couleur")
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp).drawBehind {
            drawCircle(c.texte, 23.dp.toPx(), Offset((24 + 52 * rang.value).dp.toPx(), center.y), style = Stroke(2.4.dp.toPx()))
        },
    ) {
        for (i in TEINTES.indices) Box(Modifier.size(52.dp, 56.dp).touche { choisir(i) }.semantics { contentDescription = "Couleur ${i + 1}"; selected = i == actuelle }, Alignment.CenterStart) {
            Box(Modifier.padding(start = 6.dp).size(36.dp).gel(if (i == 0) accentDorigine() else TEINTES[i].second, CircleShape))
        }
    }
}

/** Le choix de la couleur et du fond. Tout change derrière à chaque appui, ici et sur le PC. [toucher] : l'endroit d'où le nouveau fond s'étale. */
@Composable
fun ChoixAllure(f: Fil, actuelle: Apparence, toucher: (Offset) -> Unit) {
    val a = LocalActivite.current
    val portee = rememberCoroutineScope()
    val c = couleurs
    fun habiller(x: Apparence, image: ByteArray? = null) { portee.launch { withContext(Dispatchers.IO) { runCatching { a.app.boite.habiller(f.id, x, image) } }.onFailure { a.dire(it.message ?: "Cette photo n'est pas lisible.") } } }
    val photo = rememberLauncherForActivityResult(PickVisualMedia()) { u -> if (u != null) portee.launch { runCatching { withContext(Dispatchers.IO) { Medias.octets(a, "$u") } }.onSuccess { habiller(actuelle, it) }.onFailure { a.dire("Cette photo n'est pas lisible.") } } }

    Texte("Couleur", Modifier.padding(start = 14.dp, top = 10.dp, bottom = 8.dp), Style.nom, graisse = FontWeight.SemiBold)
    ChoixCouleur(actuelle.couleur) { habiller(actuelle.copy(couleur = it)) }

    Texte("Fond", Modifier.padding(start = 14.dp, top = 12.dp, bottom = 10.dp), Style.nom, graisse = FontWeight.SemiBold)
    val ici = if (actuelle.photo != null) FONDS.size else FONDS.indexOfFirst { it.first == actuelle.fond }.coerceAtLeast(0)
    val place = animateFloatAsState(ici.toFloat(), REBOND, label = "fond")
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp).padding(bottom = 6.dp).drawBehind {
            val t = Size(80.dp.toPx(), 118.dp.toPx())
            drawRoundRect(c.texte, Offset((1 + 88 * place.value).dp.toPx(), 1.dp.toPx()), t, CornerRadius(23.dp.toPx()), style = Stroke(2.4.dp.toPx()))
        },
    ) {
        for (i in 0..FONDS.size) {
            val (nom, titre) = FONDS.getOrNull(i) ?: ("photo" to "Ta photo")
            val moi = remember { arrayOfNulls<LayoutCoordinates>(1) }
            Column(
                Modifier.width(88.dp).touche(enfonce = .93f) {
                    moi[0]?.takeIf { it.isAttached }?.let { toucher(it.boundsInRoot().center) }
                    if (i < FONDS.size) habiller(actuelle.copy(fond = nom)) else photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                }.semantics { selected = i == ici },
            ) {
                Box(Modifier.padding(start = 5.dp, top = 5.dp).onGloballyPositioned { moi[0] = it }.size(72.dp, 110.dp).clip(RoundedCornerShape(19.dp)).background(c.carte), Alignment.Center) {
                    val image = if (i == FONDS.size) image(actuelle.photo, 330) else null
                    Canvas(Modifier.fillMaxSize()) {
                        if (image != null) photo(image) else if (i < FONDS.size) motif(nom, c.accent, c)
                        if (i == FONDS.size && image == null) return@Canvas
                        // deux bulles, pour juger
                        val r = CornerRadius(7.dp.toPx())
                        drawRoundRect(if (nom.isEmpty() || c.nuit) c.carte else Color.White, Offset(8.dp.toPx(), 58.dp.toPx()), Size(36.dp.toPx(), 15.dp.toPx()), r)
                        drawRoundRect(c.accent, Offset(26.dp.toPx(), 80.dp.toPx()), Size(38.dp.toPx(), 15.dp.toPx()), r)
                    }
                    if (i == FONDS.size && image == null) Icone(Icones.Image, null, couleur = c.doux)
                }
                Texte(titre, Modifier.padding(start = 9.dp, top = 9.dp), Style.mini, if (i == ici) c.texte else c.doux, 1)
            }
        }
    }
}
