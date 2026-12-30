package fr.echosystem.ui

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import fr.echosystem.Annonce
import kotlin.math.abs
import kotlin.math.tanh
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Les messages à annoncer, un à la fois : le suivant attend que la goutte du premier soit remontée. */
@Stable
class Annonces {
    var ici: Annonce? by mutableStateOf(null)
        private set
    internal var suivante: Annonce? by mutableStateOf(null)

    fun montrer(a: Annonce) { if (ici == null) ici = a else suivante = a }
    internal fun suite() { ici = suivante; suivante = null }
}

/** Une goutte et le bord de l'écran d'où elle tombe : ils se tiennent tant qu'ils sont proches. corps : 1 pour du verre qui montre la page, moins quand il ne peut rien montrer. */
private const val CHUTE = OPTIQUE + """
uniform float4 cadre;
uniform float rayon;
uniform float lien;
uniform float corps;

float pilule(float2 c) {
    float2 demi = (cadre.zw - cadre.xy) * 0.5;
    float2 q = abs(c - cadre.xy - demi) - demi + rayon;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rayon;
}
float dehors(float2 c) {
    float d = pilule(c);
    float h = max(lien - abs(d - c.y), 0.0) / lien;
    return min(d, c.y) - h * h * lien * 0.25;
}
half4 main(float2 c) {
    float e = dehors(c);
    float plein = clamp(0.5 - e, 0.0, 1.0);
    float o = max(pilule(c - float2(0.0, 8.0 * dp)), 0.0) / dp;
    float ombre = exp(-o / 9.0) * (nuit < 0.5 ? 0.2 : 0.5) + exp(-o / 2.2) * 0.05;
    float3 v = float3(0.0);
    if (plein > 0.0) {
        float2 g = float2(dehors(c + float2(1.0, 0.0)) - dehors(c - float2(1.0, 0.0)), dehors(c + float2(0.0, 1.0)) - dehors(c - float2(0.0, 1.0)));
        float2 demi = (cadre.zw - cadre.xy) * 0.5;
        v = verre(c, max(-e, 0.0), g / max(length(g), 0.0001), min(demi.x, demi.y), c - cadre.xy - demi);
    }
    float3 sombre = nuit < 0.5 ? float3(0.106, 0.165, 0.267) : float3(0.0);
    float s = ombre * (1.0 - plein);
    return half4(half3(v * plein * corps + sombre * s), half(plein * corps + s));
}
"""

@RequiresApi(33)
private fun chute(shader: Any, r: Rect, rayon: Float, lien: Float, montre: Boolean, c: Couleurs, dp: Float): androidx.compose.ui.graphics.RenderEffect {
    val s = shader as RuntimeShader
    s.setFloatUniform("cadre", r.left, r.top, r.right, r.bottom)
    s.setFloatUniform("rayon", rayon)
    s.setFloatUniform("lien", lien)
    s.setFloatUniform("corps", if (montre) 1f else if (c.nuit) .9f else .86f)
    val flou = if (Fluidite.niveau == 0) 0f else 9 * dp
    s.eclairer(c.fond.copy(alpha = .62f).auNiveau(Fluidite.niveau, 9 * dp), flou, c.fond, c.nuit, Offset.Zero, 0f, dp) // assez de teinte pour lire deux lignes sur n'importe quoi
    val e = RenderEffect.createRuntimeShaderEffect(s, "content")
    return (if (flou > 0f) RenderEffect.createChainEffect(e, flouter(flou * .4f)) else e).asComposeRenderEffect()
}

private val TOMBE = spring<Float>(.62f, 210f, .001f)
private val OUVRE = spring<Float>(.6f, 300f, .001f)

/**
 * Le message qui arrive : une goutte tombe du haut de l'écran, s'en détache puis s'ouvre. Elle remonte toute seule, ou d'un geste.
 * [fond] : ce qu'elle laisse voir. Null par-dessus les autres applis, qu'Android ne laisse pas regarder. [heure] : la hauteur de la barre d'état.
 */
@Composable
fun BoxScope.GoutteAnnonce(etat: Annonces, fond: Decor?, heure: Dp, vol: Any? = null, ouvrir: (Annonce) -> Unit) {
    val a = etat.ici ?: return
    key(a) { Chute(a, etat, fond, heure, vol, ouvrir) }
}

@Composable
private fun BoxScope.Chute(a: Annonce, etat: Annonces, fond: Decor?, heure: Dp, vol: Any?, ouvrir: (Annonce) -> Unit) {
    val c = couleurs
    val portee = rememberCoroutineScope()
    val tombe = remember { Animatable(0f) }
    val ouvre = remember { Animatable(0f) }
    val glisse = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var tenue by remember { mutableStateOf(false) }
    var part by remember { mutableStateOf(false) }
    var vole by remember { mutableStateOf(false) }
    // La place du texte une fois la goutte ouverte : c'est elle qui donne sa taille au verre.
    var boite: LayoutCoordinates? by remember { mutableStateOf(null, neverEqualPolicy()) }
    var texte: LayoutCoordinates? by remember { mutableStateOf(null, neverEqualPolicy()) }
    fun pose(): Rect? = boite?.takeIf { it.isAttached }?.let { b -> texte?.takeIf { it.isAttached }?.let { b.localBoundingBoxOf(it, false) } }

    /** La goutte en ce moment. */
    fun Density.cadre(p: Rect): Rect {
        val rond = 58.dp.toPx()
        val o = ouvre.value
        val elan = (abs(tombe.velocity) * .03f).coerceAtMost(.24f) * (1f - o.coerceIn(0f, 1f)) // elle s'allonge en tombant
        val l = (rond + (p.width - rond) * o) * (1f - elan * .5f)
        val h = (rond + (p.height - rond) * o) * (1f + elan)
        val g = glisse.value
        val haut = -rond / 2 - 10.dp.toPx()
        val y = haut + (p.center.y - haut) * tombe.value + if (g.y > 0f) 18.dp.toPx() * tanh(g.y / 90.dp.toPx()) else g.y
        return Rect(p.center.x + g.x - l / 2, y - h / 2, p.center.x + g.x + l / 2, y + h / 2)
    }
    fun Density.rayon(r: Rect) = minOf(r.height / 2, r.width / 2, 34.dp.toPx())

    suspend fun remonter() {
        if (part) return
        part = true
        portee.launch { glisse.animateTo(Offset.Zero, spring(1f, 500f, Offset(1f, 1f))) }
        portee.launch { ouvre.animateTo(0f, spring(.85f, 620f, .002f)) }
        attendre(130)
        tombe.animateTo(0f, spring(1f, 260f, .003f))
        etat.suite()
    }
    LaunchedEffect(Unit) {
        portee.launch { tombe.animateTo(1f, TOMBE) }
        attendre(230)
        portee.launch { ouvre.animateTo(1f, OUVRE) }
        withTimeoutOrNull(5600) { snapshotFlow { etat.suivante }.first { it != null } }
        snapshotFlow { tenue }.first { !it }
        remonter()
    }

    val calque = rememberGraphicsLayer()
    val shader = remember<Any?> { if (LENTILLE) lentille(CHUTE, Fluidite.niveau) else null } // sans type : avant Android 13, le nommer ici ferait planter
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(heure + 178.dp).onGloballyPositioned { boite = it }.drawBehind {
            val ici = boite
            val p = pose() ?: return@drawBehind
            if (shader == null || !LENTILLE || ici == null) return@drawBehind
            val r = cadre(p)
            calque.record { drawRect(c.fond); if (fond != null) montrer(fond, ici) }
            calque.renderEffect = chute(shader, r, rayon(r), maxOf(1f, 104.dp.toPx() * (1f - tombe.value)), fond != null, c, density)
            drawLayer(calque)
        },
    ) {
        if (!LENTILLE) Box(Modifier.matchParentSize().verre(fond, teinte = c.fond.copy(alpha = .62f), flou = 9.dp, cadre = {
            val r = pose()?.let { cadre(it) } ?: Rect.Zero
            RoundRect(r, CornerRadius(rayon(r)))
        }))
        Row(
            Modifier.align(Alignment.TopCenter).padding(top = heure + 8.dp, start = 12.dp, end = 12.dp).widthIn(max = 460.dp).fillMaxWidth().onGloballyPositioned { texte = it }
                .graphicsLayer {
                    val p = pose() ?: return@graphicsLayer
                    val r = cadre(p)
                    translationX = r.left - p.left
                    translationY = r.center.y - p.center.y
                    // ce qui dépasse de la goutte reste dehors
                    shape = Decoupe(RoundRect(Rect(Offset(0f, (size.height - r.height) / 2), Size(r.width, r.height)), CornerRadius(rayon(r))))
                    clip = true
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(false, PointerEventPass.Initial)
                        tenue = true
                        while (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) Unit
                        tenue = false
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures(onDragEnd = {
                        val g = glisse.value
                        if (g.y < -20.dp.toPx()) portee.launch { remonter() }
                        else if (abs(g.x) > 72.dp.toPx()) portee.launch { part = true; glisse.animateTo(Offset(if (g.x > 0) size.width * 1.2f else -size.width * 1.2f, g.y), spring(1f, 300f, Offset(4f, 4f))); etat.suite() }
                        else portee.launch { glisse.animateTo(Offset.Zero, GELEE_2D) }
                    }, onDragCancel = { portee.launch { glisse.animateTo(Offset.Zero, GELEE_2D) } }) { e, d -> e.consume(); if (!part) portee.launch { glisse.snapTo(glisse.value + d) } }
                }
                .clickable(null, null, !part, if (a.fil == 0L) "Ouvrir" else "Ouvrir la conversation", Role.Button) {
                    ouvrir(a)
                    if (vol == null) portee.launch { remonter() }
                    else if (!part) {
                        // sa photo s'envole de là où elle est vers la page ; le reste sort par le haut, d'un seul mouvement
                        part = true
                        vole = true
                        portee.launch { glisse.animateTo(Offset(glisse.value.x, -(boite?.size?.height ?: 0).toFloat()), spring(1f, 300f, Offset(4f, 4f))); etat.suite() }
                    }
                }
                .semantics { liveRegion = LiveRegionMode.Polite }
                .heightIn(min = 72.dp).padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (a.image != null) Image(remember(a) { a.image.asImageBitmap() }, null, Modifier.graphicsLayer { translationX = -7.dp.toPx() * (1f - ouvre.value) }.size(46.dp))
            else if (a.fil == 0L) Box(Modifier.graphicsLayer { translationX = -7.dp.toPx() * (1f - ouvre.value) }.size(46.dp).background(couleurs.lien.copy(alpha = .16f), CircleShape), Alignment.Center) { Icone(Icones.Ecouteurs, null, couleur = couleurs.lien, taille = 24.dp) }
            else Avatar(a.nom, a.photo, 46.dp, Modifier.graphicsLayer { translationX = -7.dp.toPx() * (1f - ouvre.value); if (vole) translationY = -glisse.value.y }, a.groupe, vol)
            Column(Modifier.padding(start = 13.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Texte(a.nom, Modifier.weight(1f), Style.nom, graisse = FontWeight.SemiBold, lignes = 1)
                    Texte(a.app.ifEmpty { "maintenant" }, Modifier.padding(start = 10.dp, end = 4.dp), Style.mini, couleurs.doux, 1)
                }
                Texte(a.texte, Modifier.padding(top = 1.dp, end = 4.dp), Style.petit, lignes = 2)
            }
        }
    }
}

/** La même goutte par-dessus les autres applis, dans une petite fenêtre en haut de l'écran. */
object Survol {
    private val etat = Annonces()
    private var vue: ComposeView? = null

    fun montrer(ctx: Context, a: Annonce, ouvrir: (Annonce) -> Unit) {
        etat.montrer(a)
        if (vue != null) return
        val ecran = ctx.getSystemService(WindowManager::class.java)
        val r = ctx.resources
        val heure = r.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) r.getDimensionPixelSize(it) else 0 } / r.displayMetrics.density
        val vie = Vie()
        val v = ComposeView(ctx)
        v.setViewTreeLifecycleOwner(vie)
        v.setViewTreeSavedStateRegistryOwner(vie)
        v.setContent {
            Theme {
                Box(Modifier.fillMaxWidth()) { GoutteAnnonce(etat, null, heure.dp, ouvrir = ouvrir) }
                if (etat.ici == null) LaunchedEffect(Unit) { vue = null; vie.fin(); ecran.removeView(v) }
            }
        }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT,
        )
        p.gravity = Gravity.TOP
        if (Build.VERSION.SDK_INT >= 30) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else if (Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        vue = v
        runCatching { ecran.addView(v, p) }.onFailure { vue = null; vie.fin(); etat.suite() }
    }

    /** Compose a besoin de savoir que cette fenêtre, sans activité, est vivante. */
    private class Vie : SavedStateRegistryOwner {
        private val registre = LifecycleRegistry(this)
        private val memoire = SavedStateRegistryController.create(this).apply { performRestore(Bundle()) }
        override val lifecycle: Lifecycle get() = registre
        override val savedStateRegistry get() = memoire.savedStateRegistry
        init { registre.currentState = Lifecycle.State.RESUMED }
        fun fin() { registre.currentState = Lifecycle.State.DESTROYED }
    }
}
