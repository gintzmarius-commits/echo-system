package fr.echosystem.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import fr.echosystem.Medias
import fr.echosystem.Piece
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * La photo en grand. Elle part de sa place dans la conversation ([depart]) et y retourne.
 * Deux doigts ou deux touches pour zoomer, vers le bas ou le haut pour fermer.
 */
@Composable
fun Visionneuse(p: Piece, depart: Rect?, fermer: () -> Unit) {
    val a = LocalActivite.current
    val portee = rememberCoroutineScope()
    val petite = image(p.id, Medias.COTE)
    val grande = image(p.id, 3000)
    val t = remember { Animatable(0f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var glisse by remember { mutableStateOf(Offset.Zero) }
    var part by remember { mutableStateOf(false) }
    val trace = remember { Path() }

    LaunchedEffect(Unit) { t.animateTo(1f, spring(.78f, 420f, .001f)) }
    DisposableEffect(Unit) {
        val barres = WindowCompat.getInsetsController(a.window, a.window.decorView)
        val clair = barres.isAppearanceLightStatusBars
        barres.isAppearanceLightStatusBars = false
        barres.isAppearanceLightNavigationBars = false
        onDispose { barres.isAppearanceLightStatusBars = clair; barres.isAppearanceLightNavigationBars = clair }
    }

    /** Ramène le zoom et la position vers ces valeurs, avec un petit rebond. */
    fun poser(z: Float, o: Offset) = portee.launch {
        val (z0, p0, g0) = Triple(zoom, pan, glisse)
        Animatable(0f).animateTo(1f, REBOND) { zoom = z0 + (z - z0) * value; pan = lerp(p0, o, value); glisse = lerp(g0, Offset.Zero, value) }
    }
    fun quitter() {
        if (part) return
        part = true
        portee.launch {
            val (z0, p0, g0) = Triple(zoom, pan, glisse)
            t.animateTo(0f, spring(.82f, 480f, .002f)) { val k = value.coerceIn(0f, 1f); zoom = 1f + (z0 - 1f) * k; pan = p0 * k; glisse = g0 * k }
            fermer()
        }
    }
    BackHandler { quitter() }

    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { ou ->
                        val centre = Offset(size.width / 2f, size.height / 2f)
                        if (zoom > 1.2f) poser(1f, Offset.Zero) else poser(2.6f, (centre - ou) * 1.6f)
                    })
                }
                .pointerInput(Unit) {
                    val centre = Offset(size.width / 2f, size.height / 2f)
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var chemin = Offset.Zero
                        var bouge = false
                        do {
                            val e = awaitPointerEvent()
                            val doigts = e.changes.count { it.pressed }
                            val z = e.calculateZoom()
                            val d = e.calculatePan()
                            chemin += d
                            if (chemin.getDistance() > viewConfiguration.touchSlop || doigts > 1) bouge = true
                            if (bouge && !part) {
                                if (doigts > 1 || zoom > 1f) {
                                    val c = e.calculateCentroid(useCurrent = false).let { if (it == Offset.Unspecified) centre else it }
                                    val neuf = (zoom * z).coerceIn(.7f, 6f)
                                    pan = (pan + centre - c) * (neuf / zoom) + c - centre + d
                                    zoom = neuf
                                } else glisse += d
                                e.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (e.changes.any { it.pressed })
                        if (!bouge || part) return@awaitEachGesture
                        if (zoom <= 1f) { if (abs(glisse.y) > 90.dp.toPx()) quitter() else poser(1f, Offset.Zero) }
                        else {
                            val (l, h) = (size.width * (zoom - 1) / 2) to (size.height * (zoom - 1) / 2)
                            val garde = Offset(pan.x.coerceIn(-l, l), pan.y.coerceIn(-h, h))
                            if (garde != pan) poser(zoom, garde)
                        }
                    }
                },
        ) {
            val v = t.value
            val plein = Rect(Offset.Zero, size)
            val dep = depart ?: Rect(center, size.minDimension * .04f)
            // Le cadre noir grandit avec la photo ; quand on la tire, il rétrécit un peu et la suit.
            val recul = 1f - (abs(glisse.y) / size.height).coerceAtMost(.35f)
            var cadre = lerp(dep, plein, v)
            if (glisse != Offset.Zero) { val c = cadre.center + glisse; val m = Size(cadre.width * recul, cadre.height * recul); cadre = Rect(c - Offset(m.width / 2, m.height / 2), m) }
            val rayon = (21.dp.toPx() * (1 - v) + if (glisse != Offset.Zero) 34.dp.toPx() * v else 0f).coerceAtLeast(0f)
            trace.rewind()
            trace.addRoundRect(RoundRect(cadre, CornerRadius(rayon)))
            clipPath(trace) {
                drawRect(Color.Black, cadre.topLeft, cadre.size)
                val i = grande ?: petite ?: return@clipPath
                val r = i.width.toFloat() / i.height
                val rogne = if (dep.width / dep.height > r) Size(dep.width, dep.width / r) else Size(dep.height * r, dep.height)
                val entiere = if (size.width / size.height > r) Size(size.height * r, size.height) else Size(size.width, size.width / r)
                val k = zoom * recul
                val l = (rogne.width + (entiere.width - rogne.width) * v) * k
                val h = (rogne.height + (entiere.height - rogne.height) * v) * k
                val c = cadre.center + pan * v
                drawImage(i, dstOffset = IntOffset((c.x - l / 2).roundToInt(), (c.y - h / 2).roundToInt()), dstSize = IntSize(l.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.High)
            }
        }
        val boutons = Modifier.graphicsLayer { ((t.value - .6f) / .4f).coerceAtLeast(0f).let { scaleX = it; scaleY = it } }
        Rond(Icones.Croix, "Fermer", Modifier.align(Alignment.TopStart).statusBarsPadding().then(boutons)) { quitter() }
        Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding(), Arrangement.spacedBy(14.dp)) {
            fun agir(f: suspend () -> Unit) = portee.launch { runCatching { f() }.onFailure { a.dire(it.message ?: "Cette image n'est plus lisible.") } }
            Rond(Icones.Partager, "Partager", boutons) { agir { a.lancer(withContext(Dispatchers.IO) { Medias.partager(a, p) }) } }
            if (Build.VERSION.SDK_INT >= 29) Rond(Icones.Enregistrer, "Enregistrer dans la galerie", boutons) { agir { withContext(Dispatchers.IO) { Medias.enregistrer(a, p) }; a.dire("Enregistrée dans la galerie") } }
        }
    }
}

@Composable
private fun Rond(icone: ImageVector, nom: String, modifier: Modifier, clic: () -> Unit) =
    Box(modifier.padding(12.dp).touche(enfonce = 1.12f, clic = clic).size(52.dp).background(Color(0xCC2A2E36), CircleShape), Alignment.Center) { Icone(icone, nom, couleur = Color.White, taille = 23.dp) }
