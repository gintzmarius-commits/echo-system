package fr.echosystem.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.view.Surface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import fr.echosystem.Medias
import fr.echosystem.Piece
import fr.echosystem.SurPC
import kotlin.math.exp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ce qui se lit en ce moment : un message vocal, une musique ou une vidéo. Un seul à la fois : lancer le suivant arrête le premier. */
@Stable
class Lecture(ctx: Context) {
    private val ctx = ctx.applicationContext
    private val son = ctx.getSystemService(AudioManager::class.java)
    private var lecteur: MediaPlayer? = null
    var id: String? by mutableStateOf(null)
        private set
    var joue by mutableStateOf(false)
        private set
    /** En millisecondes. 0 tant que la pièce n'est pas prête. */
    var duree by mutableIntStateOf(0)
        private set
    val position: Int get() = if (duree > 0) lecteur?.currentPosition ?: 0 else 0
    /** Le dernier endroit où on a sauté : un objet neuf à chaque fois, pour que deux sauts au même endroit comptent. */
    class Saut(val ms: Int)
    var saut by mutableStateOf(Saut(0))
        private set

    private val attributs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val parole = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributs).setOnAudioFocusChangeListener { if (it < 0) pause() }.build()

    fun charger(piece: String, surface: Surface? = null) {
        arreter()
        id = piece
        val m = MediaPlayer()
        lecteur = m
        m.setAudioAttributes(attributs)
        m.setOnPreparedListener { if (lecteur === m) { duree = maxOf(1, m.duration); lancer() } }
        m.setOnCompletionListener { joue = false; aller(0f); son.abandonAudioFocusRequest(parole) }
        m.setOnErrorListener { _, _, _ -> if (lecteur === m) rate(); true }
        runCatching { if (piece.startsWith(Medias.PC)) m.setDataSource(SurPC.Flux(ctx, SurPC.chemin(piece))) else m.setDataSource(ctx, Medias.adresse(ctx, piece)); if (surface != null) m.setSurface(surface); m.prepareAsync() }.onFailure { rate() }
    }

    private fun rate() { arreter(); ctx.dire("Ce fichier ne se lit pas ici. Appuie longtemps dessus pour l'ouvrir ailleurs.") }

    fun lancer() { if (duree > 0 && son.requestAudioFocus(parole) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { lecteur?.start(); joue = true } }
    fun pause() { if (joue) { lecteur?.pause(); joue = false; son.abandonAudioFocusRequest(parole) } }
    fun basculer(piece: String) = if (piece != id) charger(piece) else if (joue) pause() else lancer()
    fun aller(part: Float) { if (duree > 0) { saut = Saut((part.coerceIn(0f, 1f) * duree).toInt()); lecteur?.seekTo(saut.ms.toLong(), MediaPlayer.SEEK_CLOSEST) } }
    /** La vidéo change d'écran quand on quitte l'appli puis qu'on y revient. */
    fun surface(s: Surface?) { runCatching { lecteur?.setSurface(s) } }
    fun volume(v: Float) { lecteur?.setVolume(v, v) }
    fun arreter() { joue = false; duree = 0; id = null; lecteur?.release(); lecteur = null; son.abandonAudioFocusRequest(parole) }
}

/** Où en est la lecture, de 0 à 1, à chaque image tant qu'elle avance. À lire seulement au moment de dessiner. */
@Composable
fun avancee(l: Lecture, id: String): () -> Float {
    var t by remember { mutableIntStateOf(0) }
    val ici = l.id == id
    LaunchedEffect(l.saut) { if (ici) t = l.saut.ms }
    LaunchedEffect(ici, l.joue) { if (!ici) t = 0; while (ici && l.joue) { withFrameNanos { }; t = l.position } }
    return { if (l.id == id && l.duree > 0) (t.toFloat() / l.duree).coerceIn(0f, 1f) else 0f }
}

/** Un lecteur qui se tait quand on quitte la page ou l'appli. */
@Composable
fun rememberLecture(): Lecture {
    val a = LocalActivite.current
    val l = remember { Lecture(a) }
    DisposableEffect(l) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) l.pause() }
        a.lifecycle.addObserver(o)
        onDispose { a.lifecycle.removeObserver(o); l.arreter() }
    }
    return l
}

private fun minutes(ms: Int) = "${ms / 60_000}:" + "%02d".format(ms / 1000 % 60)

// Le triangle et les deux barres, coupés en deux morceaux chacun : l'un devient l'autre sans disparaître. Dans un carré de 24.
private val JOUER = arrayOf(floatArrayOf(7f, 4.6f, 13.2f, 8.3f, 13.2f, 15.7f, 7f, 19.4f), floatArrayOf(13.2f, 8.3f, 19.6f, 12f, 19.6f, 12f, 13.2f, 15.7f))
private val PAUSER = arrayOf(floatArrayOf(6.6f, 5.2f, 9.6f, 5.2f, 9.6f, 18.8f, 6.6f, 18.8f), floatArrayOf(14.4f, 5.2f, 17.4f, 5.2f, 17.4f, 18.8f, 14.4f, 18.8f))

/** Le triangle se plie en deux barres quand la lecture part. */
@Composable
fun SigneLecture(joue: Boolean, couleur: Color, taille: Dp, modifier: Modifier = Modifier) {
    val v = animateFloatAsState(if (joue) 1f else 0f, REBOND, label = "signe")
    val trace = remember { Path() }
    Canvas(modifier.size(taille).semantics { contentDescription = if (joue) "Pause" else "Lire" }) {
        val k = size.width / 24
        for (i in 0..1) {
            trace.rewind()
            for (p in 0..3) {
                val x = (JOUER[i][2 * p] + (PAUSER[i][2 * p] - JOUER[i][2 * p]) * v.value) * k
                val y = (JOUER[i][2 * p + 1] + (PAUSER[i][2 * p + 1] - JOUER[i][2 * p + 1]) * v.value) * k
                if (p == 0) trace.moveTo(x, y) else trace.lineTo(x, y)
            }
            trace.close()
            drawPath(trace, couleur)
            drawPath(trace, couleur, style = Stroke(2.2f * k, join = StrokeJoin.Round))
        }
    }
}

/**
 * Toucher une ligne de temps, ou y glisser le doigt : [aller] reçoit l'endroit, de 0 à 1.
 * [tenir] : seulement là où rien ne défile. Dans une conversation, un geste vers le haut ou le bas reste pour la liste.
 */
private fun Modifier.temps(cle: Any?, tenir: ((Boolean) -> Unit)? = null, aller: (Float) -> Unit) = pointerInput(cle) {
    awaitEachGesture {
        val d = awaitFirstDown()
        if (tenir != null) { d.consume(); tenir(true); aller(d.position.x / size.width) }
        else if (awaitHorizontalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() } == null) {
            if (currentEvent.changes.any { it.id == d.id && !it.pressed && !it.isConsumed }) aller(d.position.x / size.width)
            return@awaitEachGesture
        }
        while (true) {
            val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
            if (!c.pressed) break
            c.consume()
            aller(c.position.x / size.width)
        }
        tenir?.invoke(false)
    }
}

/** Un message vocal ou une musique, dans sa bulle. L'onde gonfle là où on en est, et on la touche pour avancer. */
@Composable
fun Son(p: Piece, moi: Boolean, f: Shape, l: Lecture, tenir: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val onde by produceState(Medias.ondeEnMemoire(p.id), p.id) { if (value == null) value = withContext(Dispatchers.IO) { Medias.onde(ctx, p.id) } }
    val pousse = remember { Animatable(if (onde == null) 0f else 1f) }
    LaunchedEffect(onde != null) { if (onde != null) pousse.animateTo(1f, REBOND) }
    val ici = l.id == p.id
    val joue = ici && l.joue
    val ou = avancee(l, p.id)
    val vague = animateFloatAsState(if (joue) 1f else 0f, REBOND, label = "vague")
    val fond = if (moi) couleurs.accent else couleurs.carte
    val encre = if (moi) Color.White else couleurs.texte
    Row(Modifier.width(270.dp).background(fond, f).pointerInput(p.id) { detectTapGestures(onLongPress = { tenir() }) }.padding(9.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
        Box(Modifier.touche(enfonce = .86f, tenir = tenir) { l.basculer(p.id) }.size(42.dp).background(if (moi) Color.White else couleurs.accent, CircleShape), Alignment.Center) {
            SigneLecture(joue, if (moi) couleurs.accent else Color.White, 21.dp)
        }
        Canvas(Modifier.weight(1f).height(36.dp).temps(p.id) { if (l.id == p.id) l.aller(it) }.semantics { contentDescription = p.nature }) {
            val h = onde?.hauteurs ?: return@Canvas
            val pas = size.width / h.size
            val large = pas * .56f
            val t = ou() * h.size
            for (i in h.indices) {
                val bosse = exp(-(i + .5f - t) * (i + .5f - t) / 5f) * vague.value
                val haut = (size.height * (.1f + .72f * h[i]) * pousse.value.coerceAtLeast(0f) * (1f + .55f * bosse)).coerceIn(large, size.height)
                drawRoundRect(encre.copy(alpha = if (i + .5f < t) 1f else .36f), Offset(i * pas + (pas - large) / 2, (size.height - haut) / 2), Size(large, haut), CornerRadius(large / 2))
            }
        }
        val reste by remember(p.id) { derivedStateOf { val d = onde?.duree?.takeIf { it > 0 } ?: l.duree; val k = ou(); if (k > 0f) (d * k).toInt() / 1000 * 1000 else d } }
        Texte(minutes(reste), Modifier.width(34.dp), Style.mini, encre.copy(alpha = .85f), 1)
    }
}

/** Une vidéo dans sa bulle : sa première image, et un bouton de verre qui la courbe. */
@Composable
fun Video(p: Piece, taille: Pair<Float, Float>, f: Shape, ouvrir: (Piece, Rect?) -> Unit) {
    val i = image(p.id, Medias.COTE)
    val d = rememberDecor()
    val ou = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(Modifier.touche(enfonce = .97f) { ouvrir(p, ou[0]?.takeIf { it.isAttached }?.boundsInRoot()) }.onGloballyPositioned { ou[0] = it }.size(taille.first.dp, taille.second.dp).clip(f), Alignment.Center) {
        Box(Modifier.fillMaxSize().decor(d).background(couleurs.carte)) { if (i != null) Image(i, "Vidéo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Theme(true) { Box(Modifier.size(58.dp).verre(d, flou = 1.dp, ombre = 6.dp).clearAndSetSemantics { }, Alignment.Center) { SigneLecture(false, Color.White, 26.dp) } }
    }
}

/** La barre de lecture d'une vidéo : le triangle, le temps, et une perle qu'on tire. */
@Composable
fun BarreLecture(d: Decor, l: Lecture, id: String, modifier: Modifier = Modifier) {
    val ou = avancee(l, id)
    var tenue by remember { mutableStateOf(false) }
    var doigt by remember { mutableStateOf(0f) }
    val perle = animateFloatAsState(if (tenue) 1f else 0f, VIF, label = "perle")
    var muet by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().height(58.dp).verre(d, teinte = couleurs.verreChamp, flou = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.touche(enfonce = .8f) { l.basculer(id) }.size(58.dp), Alignment.Center) { SigneLecture(l.joue, Color.White, 24.dp) }
        Canvas(Modifier.weight(1f).height(58.dp).temps(id, { tenue = it }) { doigt = it.coerceIn(0f, 1f); l.aller(it) }) {
            val t = (if (tenue) doigt else ou()) * size.width
            val e = 4.dp.toPx()
            drawRoundRect(Color.White.copy(alpha = .3f), Offset(0f, center.y - e / 2), Size(size.width, e), CornerRadius(e))
            drawRoundRect(Color.White, Offset(0f, center.y - e / 2), Size(t, e), CornerRadius(e))
            drawCircle(Color.White, (6.5f + 4f * perle.value).dp.toPx(), Offset(t, center.y))
        }
        val secondes by remember(id) { derivedStateOf { ((if (tenue) doigt else ou()) * l.duree).toInt() / 1000 } }
        Texte("${minutes(secondes * 1000)} / ${minutes(l.duree)}", Modifier.padding(start = 14.dp), Style.mini, Color.White, 1)
        Box(Modifier.touche { muet = !muet; l.volume(if (muet) 0f else 1f) }.size(50.dp, 58.dp), Alignment.Center) { Icone(if (muet) Icones.Muet else Icones.HautParleur, if (muet) "Remettre le son" else "Couper le son", couleur = Color.White, taille = 21.dp) }
    }
}

/** Un PDF ou un texte. Un PDF montre toutes ses pages ; en toucher une l'ouvre en grand, pour zoomer. */
@Composable
fun PageDocument(p: Piece) {
    val a = LocalActivite.current
    val portee = rememberCoroutineScope()
    val feuilles by produceState<List<Pair<Int, Int>>?>(null) { if (p.pdf) value = withContext(Dispatchers.IO) { runCatching { Medias.feuilles(a, p.id) }.getOrDefault(emptyList()) } }
    val texte by produceState<String?>(null) { if (!p.pdf) value = withContext(Dispatchers.IO) { runCatching { Medias.texte(a, p.id) }.getOrDefault("Ce fichier n'est plus lisible.") } }
    var ouverte by remember { mutableStateOf<Pair<Piece, Rect?>?>(null) }
    val vol = rememberVol { t -> Rect(0f, 0f, t.height, t.height) }
    fun agir(f: suspend () -> Unit) = portee.launch { runCatching { f() }.onFailure { a.dire(it.message ?: "Ce fichier n'est plus lisible.") } }
    Ecran({ d ->
        Voile(88.dp)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            BoutonVerre(d, Icones.Retour, "Retour") { a.pile.fermer() }
            Box(Modifier.weight(1f), Alignment.Center) {
                Row(vol.modifier().height(50.dp).verre(d, cadre = vol.cadre).padding(start = 15.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icone(if (p.pdf) Icones.Fichier else Icones.Texte, null, taille = 21.dp)
                    Texte(p.nom.ifEmpty { p.nature }, Modifier.padding(start = 9.dp), Style.nom, graisse = FontWeight.SemiBold, lignes = 1)
                }
            }
            BoutonVerre(d, Icones.Partager, "Partager") { agir { a.lancer(withContext(Dispatchers.IO) { Medias.partager(a, p) }) } }
        }
        Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(14.dp), Arrangement.spacedBy(12.dp)) {
            if (Build.VERSION.SDK_INT >= 29 && !p.id.startsWith("file:")) BoutonVerre(d, Icones.Enregistrer, "Enregistrer dans les téléchargements", taille = 54.dp) { agir { withContext(Dispatchers.IO) { Medias.enregistrer(a, p) }; a.dire("Enregistré dans les téléchargements") } }
            BoutonVerre(d, Icones.Ailleurs, "Ouvrir avec une autre appli", taille = 54.dp) { agir { a.lancer(withContext(Dispatchers.IO) { Medias.ouvrir(a, p) }, "Aucune appli n'ouvre ce type de fichier.") } }
        }
        ouverte?.let { (f, r) -> Visionneuse(f, r, outils = false) { ouverte = null } }
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = margesPage(96.dp, 84.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            feuilles?.let { l ->
                itemsIndexed(l) { i, (w, h) ->
                    val id = "${p.id}#$i"
                    val ou = remember { arrayOfNulls<LayoutCoordinates>(1) }
                    Box(Modifier.touche(enfonce = .985f) { ouverte = Piece(id, "image/png", "", w, h) to ou[0]?.takeIf { it.isAttached }?.boundsInRoot() }.padding(horizontal = 12.dp).onGloballyPositioned { ou[0] = it }.fillMaxWidth().aspectRatio(w.toFloat() / h).graphicsLayer { shadowElevation = 5.dp.toPx(); shape = RoundedCornerShape(10.dp); clip = true }.background(Color.White)) {
                        image(id, 1600)?.let { Image(it, "Page ${i + 1}", Modifier.fillMaxSize()) }
                    }
                }
                if (l.isEmpty()) item { Texte("Ce PDF ne s'ouvre pas ici. Il est peut-être protégé par un mot de passe.", Modifier.padding(28.dp), couleur = couleurs.doux) }
            }
            texte?.let { t -> item { SelectionContainer { Texte(t, Modifier.padding(horizontal = 20.dp)) } } }
        }
    }
}
