package fr.echosystem.ui

import android.graphics.SurfaceTexture
import android.os.Build
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import fr.echosystem.Medias
import fr.echosystem.Piece
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ce qui sépare deux photos quand on passe de l'une à l'autre. */
private val ENTRE = 18.dp

/**
 * La photo ou la vidéo en grand. Elle part de sa place dans la conversation ([depart]) et y retourne.
 * Deux doigts ou deux touches pour zoomer, vers le bas ou le haut pour fermer, une touche pour cacher les boutons.
 * [outils] : partager et enregistrer. [gestes] : d'autres boutons à la place.
 * [avant] et [apres] : ses voisines dans la galerie ; un doigt vers le côté passe à l'une d'elles, [changer] reçoit -1 ou 1.
 */
@Composable
fun Visionneuse(
    p: Piece, depart: Rect?, outils: Boolean = true, gestes: (@Composable RowScope.(Decor) -> Unit)? = null,
    avant: Piece? = null, apres: Piece? = null, changer: (Int) -> Unit = {}, fermer: () -> Unit,
) {
    val a = LocalActivite.current
    val portee = rememberCoroutineScope()
    val petite = image(p.id, Medias.COTE) ?: remember(p.id) { Medias.enMemoire(p.id, 384)?.asImageBitmap() } // celle de la grille est déjà là
    val grande = if (p.video) null else image(p.id, 3000)
    val voisines = listOf(avant?.let { image(it.id, Medias.COTE) }, apres?.let { image(it.id, Medias.COTE) })
    val cote = remember { Animatable(0f) } // de combien on l'a poussée vers sa voisine
    val lies by rememberUpdatedState(Triple(avant, apres, changer))
    // La vidéo est transparente tant qu'elle n'a rien montré : sa première image, dessinée dessous, fait le lien.
    val film = if (p.video) key(p.id) { rememberLecture() } else null
    var ecran by remember(p.id) { mutableStateOf<TextureView?>(null) }
    var surface by remember(p.id) { mutableStateOf<Surface?>(null) }
    var fige by remember(p.id) { mutableStateOf<ImageBitmap?>(null) }
    var boutons by remember { mutableStateOf(true) }
    val barre = remember { Animatable(0f) }
    val t = remember { Animatable(0f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var glisse by remember { mutableStateOf(Offset.Zero) }
    var posee by remember { mutableStateOf(false) }
    var part by remember { mutableStateOf(false) }
    val trace = remember { Path() }
    val d = rememberDecor()

    LaunchedEffect(Unit) { t.animateTo(1f, spring(.78f, 420f, .001f)); posee = true }
    if (film != null) {
        LaunchedEffect(p.id, surface, posee) { surface?.let { if (film.id != null) film.surface(it) else if (posee) film.charger(p.id, it) } }
        // pendant la lecture, les boutons se retirent d'eux-mêmes
        LaunchedEffect(p.id, boutons, film.joue, film.saut) { if (boutons && film.joue) { delay(3200); boutons = false } }
    }
    LaunchedEffect(boutons, part) { if (barre.value == 0f && !part) attendre(150); barre.animateTo(if (boutons && !part) 1f else 0f, if (part) spring(1f, 900f) else REBOND) }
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
        if (film != null && film.duree > 0) { fige = ecran?.bitmap?.asImageBitmap(); film.arreter() }
        part = true
        portee.launch {
            val (z0, p0, g0) = Triple(zoom, pan, glisse)
            t.animateTo(0f, spring(.82f, 480f, .002f)) { val k = value.coerceIn(0f, 1f); zoom = 1f + (z0 - 1f) * k; pan = p0 * k; glisse = g0 * k }
            fermer()
        }
    }
    BackHandler { quitter() }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().decor(d)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { boutons = !boutons }, onDoubleTap = { ou ->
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
                        var couche = false // vers le côté : on change de photo
                        val vitesse = VelocityTracker()
                        do {
                            val e = awaitPointerEvent()
                            val doigts = e.changes.count { it.pressed }
                            val z = e.calculateZoom()
                            val d = e.calculatePan()
                            chemin += d
                            if (!bouge && (chemin.getDistance() > viewConfiguration.touchSlop || doigts > 1)) {
                                bouge = true
                                couche = doigts == 1 && zoom <= 1f && abs(chemin.x) > abs(chemin.y) && (lies.first != null || lies.second != null)
                            }
                            if (bouge && !part) {
                                if (couche) {
                                    e.changes.firstOrNull()?.let { vitesse.addPosition(it.uptimeMillis, it.position) }
                                    val bout = cote.value + d.x > 0 && lies.first == null || cote.value + d.x < 0 && lies.second == null
                                    portee.launch { cote.snapTo(cote.value + d.x * if (bout) .3f else 1f) }
                                } else if (doigts > 1 || zoom > 1f) {
                                    val c = e.calculateCentroid(useCurrent = false).let { if (it == Offset.Unspecified) centre else it }
                                    val neuf = (zoom * z).coerceIn(.7f, 6f)
                                    pan = (pan + centre - c) * (neuf / zoom) + c - centre + d
                                    zoom = neuf
                                } else glisse += d
                                e.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (e.changes.any { it.pressed })
                        if (!bouge || part) return@awaitEachGesture
                        if (couche) {
                            val v = vitesse.calculateVelocity().x
                            val x = cote.value
                            val sens = if (x > 0 && lies.first != null && (x > size.width * .3f || v > 700)) -1 else if (x < 0 && lies.second != null && (x < -size.width * .3f || v < -700)) 1 else 0
                            portee.launch {
                                cote.animateTo(-sens * (size.width + ENTRE.toPx()), spring(1f, 420f, .5f), v)
                                if (sens != 0) { lies.third(sens); zoom = 1f; pan = Offset.Zero }
                                cote.snapTo(0f)
                            }
                            return@awaitEachGesture
                        }
                        if (zoom <= 1f) { if (abs(glisse.y) > 90.dp.toPx()) quitter() else poser(1f, Offset.Zero) }
                        else {
                            val (l, h) = (size.width * (zoom - 1) / 2) to (size.height * (zoom - 1) / 2)
                            val garde = Offset(pan.x.coerceIn(-l, l), pan.y.coerceIn(-h, h))
                            if (garde != pan) poser(zoom, garde)
                        }
                    }
                },
            Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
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
                    val i = fige ?: grande ?: petite ?: return@clipPath
                    val r = i.width.toFloat() / i.height
                    val rogne = if (dep.width / dep.height > r) Size(dep.width, dep.width / r) else Size(dep.height * r, dep.height)
                    val entiere = if (size.width / size.height > r) Size(size.height * r, size.height) else Size(size.width, size.width / r)
                    val k = zoom * recul
                    val l = (rogne.width + (entiere.width - rogne.width) * v) * k
                    val h = (rogne.height + (entiere.height - rogne.height) * v) * k
                    val c = cadre.center + pan * v + Offset(cote.value, 0f)
                    drawImage(i, dstOffset = IntOffset((c.x - l / 2).roundToInt(), (c.y - h / 2).roundToInt()), dstSize = IntSize(l.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.High)
                }
                if (cote.value != 0f) voisines[if (cote.value > 0) 0 else 1]?.let { i ->
                    val k = minOf(size.width / i.width, size.height / i.height)
                    val (l, h) = i.width * k to i.height * k
                    val x = center.x + cote.value - (size.width + ENTRE.toPx()) * if (cote.value > 0) 1 else -1
                    drawImage(i, dstOffset = IntOffset((x - l / 2).roundToInt(), (center.y - h / 2).roundToInt()), dstSize = IntSize(l.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.High)
                }
            }
            if (film != null && !part) key(p.id) { AndroidView({ c ->
                TextureView(c).apply {
                    isOpaque = false
                    ecran = this
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(s: SurfaceTexture, l: Int, h: Int) { surface = Surface(s) }
                        override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { film.surface(null); surface = null; return true }
                        override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, l: Int, h: Int) = Unit
                        override fun onSurfaceTextureUpdated(s: SurfaceTexture) = Unit
                    }
                }
            }, Modifier.aspectRatio(if (p.l > 0 && p.h > 0) p.l.toFloat() / p.h else petite?.let { it.width.toFloat() / it.height } ?: (16f / 9)).graphicsLayer {
                val k = zoom * (1f - (abs(glisse.y) / a.window.decorView.height).coerceAtMost(.35f)) // le même recul que le cadre
                scaleX = k
                scaleY = k
                translationX = pan.x + glisse.x + cote.value
                translationY = pan.y + glisse.y
                clip = glisse != Offset.Zero
                shape = RoundedCornerShape(26.dp)
            }, update = { it.keepScreenOn = film.joue }) }
        }
        // Les boutons viennent des bords et laissent voir la photo à travers eux.
        val duHaut = Modifier.graphicsLayer { translationY = (barre.value - 1f) * 140.dp.toPx() }.statusBarsPadding().padding(12.dp)
        val duBas = Modifier.graphicsLayer { translationY = (1f - barre.value) * 170.dp.toPx() }.navigationBarsPadding().padding(12.dp)
        Theme(true) {
            BoutonVerre(d, Icones.Croix, "Fermer", Modifier.align(Alignment.TopStart).then(duHaut), 54.dp) { quitter() }
            if (outils || gestes != null) Row(Modifier.align(if (p.video) Alignment.TopEnd else Alignment.BottomCenter).then(if (p.video) duHaut else duBas), Arrangement.spacedBy(14.dp)) {
                if (gestes != null) gestes(d) else {
                    fun agir(f: suspend () -> Unit) = portee.launch { runCatching { f() }.onFailure { a.dire(it.message ?: "Ce fichier n'est plus lisible.") } }
                    BoutonVerre(d, Icones.Partager, "Partager", taille = 54.dp) { agir { a.lancer(withContext(Dispatchers.IO) { Medias.partager(a, p) }) } }
                    if (Build.VERSION.SDK_INT >= 29) BoutonVerre(d, Icones.Enregistrer, "Enregistrer dans la galerie", taille = 54.dp) { agir { withContext(Dispatchers.IO) { Medias.enregistrer(a, p) }; a.dire("Enregistrée dans la galerie") } }
                }
            }
            if (film != null) BarreLecture(d, film, p.id, Modifier.align(Alignment.BottomCenter).then(duBas))
        }
    }
}
