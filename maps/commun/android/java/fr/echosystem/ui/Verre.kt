package fr.echosystem.ui

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/*
 * Le verre liquide. La page est enregistrée dans un calque ; chaque pièce de verre redessine ce calque à sa place et le
 * courbe comme une goutte d'eau : adouci au milieu pour que le texte se lise, net et un peu irisé près des bords.
 * Tout se passe sur la carte graphique : quand la liste défile, le verre suit sans que l'appli recalcule quoi que ce soit.
 * Méthode de départ : Backdrop, de Kyant (Apache 2.0). Une pièce de verre ne doit jamais être à l'intérieur du calque qu'elle montre.
 */

internal val FLOU = Build.VERSION.SDK_INT >= 31
internal val LENTILLE = Build.VERSION.SDK_INT >= 33

/** Ce qu'une pièce de verre voit derrière elle. [sous] : ce qu'il y a encore derrière. */
@Stable
class Decor(internal val calque: GraphicsLayer, internal val sous: Decor?, internal val entree: Entree<*>? = null) {
    internal var place: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
}

/** Le fond de l'appli, derrière toutes les pages : c'est lui que montrent les cartes de verre posées dans une page. */
val LocalFond = compositionLocalOf<Decor?> { null }

@Composable
fun rememberDecor(sous: Decor? = null, entree: Entree<*>? = null): Decor {
    val calque = rememberGraphicsLayer()
    return remember(calque, sous) { Decor(calque, sous, entree) }
}

/** À poser sur ce que le verre doit laisser voir. */
fun Modifier.decor(d: Decor): Modifier = if (!FLOU) this else onGloballyPositioned { d.place = it }.drawWithContent {
    d.calque.record { this@drawWithContent.drawContent() }
    drawLayer(d.calque)
}

/** Dessine tout ce qui se trouve derrière la pièce [a]. */
internal fun DrawScope.montrer(d: Decor, a: LayoutCoordinates) {
    d.sous?.let { montrer(it, a) }
    val p = d.place ?: return
    if (!p.isAttached) return
    val milieu = Offset(size.width / 2, size.height / 2) // par le milieu : une pièce qui gonfle grossit ce qu'elle montre sans le décaler
    val o = p.localPositionOf(a, milieu) - milieu
    translate(-o.x, -o.y) {
        // pendant qu'une page glisse, celle d'à côté passe aussi sous le verre
        if (d.entree != null && d.entree.place != 0f) d.entree.sous?.decor?.let { translate(-p.size.width.toFloat()) { drawLayer(it.calque) } }
        drawLayer(d.calque)
    }
}

/** L'optique commune à toutes les pièces : c = le point, d = sa distance au bord, n = la direction du bord, petit = la demi-épaisseur. */
internal const val OPTIQUE = """
uniform shader content;
uniform float dp;
uniform float flou;
uniform float4 teinte;
uniform float nuit;
uniform float3 doigt;
uniform float courbe;
uniform float3 fond;

// Android ne dessine pas ce qui dépasse de l'écran : une pièce à cheval sur le bord y trouverait du noir. On y met la couleur du fond.
float3 voir(float2 u) {
    half4 v = content.eval(u);
    return float3(v.rgb) + fond * (1.0 - float(v.a));
}

float3 verre(float2 c, float d, float2 n, float petit, float2 p) {
    float t = clamp(1.0 - max(d, 0.0) / min(25.0 * dp, petit), 0.0, 1.0);
    float k = (0.55 * t * t + 0.45 * (1.0 - sqrt(max(1.0 - t * t, 0.0)))) * min(30.0 * dp, 1.24 * petit) * courbe;
    float2 u = c - p * 0.03 * courbe - n * k;
    float3 v = float3(0.0);
    if (t < 0.7) {
        float r = flou * (1.0 - smoothstep(0.0, 0.7, t));
        if (r > 0.5) {
            float2 w = float2(1.0, 0.0);
            float poids = 0.0;
            for (int i = 0; i < TOURS; i++) {
                float e = (float(i) + 0.5) / float(TOURS);
                float f = 1.0 - 0.8 * e;
                v += voir(u + w * sqrt(e) * r) * f;
                poids += f;
                w = float2(-0.737369 * w.x - 0.675490 * w.y, 0.675490 * w.x - 0.737369 * w.y);
            }
            v = v / poids;
        } else {
            v = voir(u);
        }
    }
    if (t > 0.5) {
        float2 e = n * k * 0.03 * smoothstep(0.45, 1.0, t);
        float3 net = float3(voir(u + e).r, voir(u).g, voir(u - e).b);
        v = mix(v, net, smoothstep(0.5, 0.7, t));
    }
    float gris = dot(v, float3(0.299, 0.587, 0.114));
    v = clamp(float3(gris) + (v - float3(gris)) * 1.35, 0.0, 1.0);
    v = mix(v, teinte.rgb, teinte.a);
    float x = d / dp;
    float s = dot(n, float2(-0.45, -0.89));
    float face = max(s, 0.0);
    float dos = max(-s, 0.0);
    float lum = 0.0;
    // Un verre coloré se détache tout seul : son bord n'a qu'une arête, sans rien qui fonce ni qui pâlisse à l'intérieur.
    float clair = 1.0 - smoothstep(0.1, 0.3, (max(max(teinte.r, teinte.g), teinte.b) - min(min(teinte.r, teinte.g), teinte.b)) * teinte.a);
    if (nuit < 0.5) {
        float a = (x - 0.5) / 0.7;
        v = mix(v, float3(0.17, 0.26, 0.38), exp(-a * a) * 0.09 * clair);
        float b = (x - 5.5) / 4.0;
        float h = (x - 5.0) / 3.5;
        lum = clamp(1.6 - x, 0.0, 1.0) * (0.55 + 0.45 * max(face, dos * dos)) * 0.5 + (exp(-b * b) * dos * sqrt(dos) * 0.35 + exp(-h * h) * face * face * 0.25) * clair;
    } else {
        float b = (x - 2.0) / 4.0;
        lum = clamp(1.3 - x, 0.0, 1.0) * (0.13 + 0.55 * face * sqrt(face) + 0.34 * dos * dos) + exp(-b * b) * (face * face * 0.1 + dos * dos * 0.06) * clair;
    }
    float2 m = (c - doigt.xy) / (34.0 * dp);
    lum += exp(-dot(m, m)) * doigt.z;
    return mix(v, float3(1.0), clamp(lum, 0.0, 1.0));
}
"""

private const val CADRE = OPTIQUE + """
uniform float4 cadre;
uniform float rayon;

half4 main(float2 c) {
    float2 demi = (cadre.zw - cadre.xy) * 0.5;
    float2 p = c - cadre.xy - demi;
    float petit = min(demi.x, demi.y);
    float2 q = abs(p) - demi + rayon;
    float d = rayon - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0);
    float2 g = abs(p) - demi + min(rayon * 1.5, petit);
    float2 n = (g.x >= 0.0 || g.y >= 0.0) ? normalize(max(g, 0.001)) : (g.x > g.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    return half4(half3(verre(c, d, n * sign(p), petit, p)), 1.0);
}
"""

private data class Reglage(val cadre: RoundRect, val teinte: Color, val flou: Float, val fond: Color, val nuit: Boolean, val doigt: Offset, val lueur: Float, val courbe: Float)

/**
 * L'optique au [niveau] que tient ce téléphone (Fluidite.kt). La courbure est toujours là ; c'est l'adoucissement du milieu,
 * le plus cher, qui s'allège. Au niveau 0 il disparaît : la teinte, un peu plus forte, garde le texte lisible.
 */
@RequiresApi(33)
internal fun lentille(code: String, niveau: Int) = RuntimeShader(code.replace("TOURS", if (niveau == 2) "16" else "9"))
internal fun Color.auNiveau(niveau: Int, flou: Float) = if (niveau > 0 || flou == 0f) this else copy(alpha = minOf(.92f, alpha + .24f))

/** Refait l'effet seulement quand la pièce change de forme ou de lumière. */
private class Optique {
    private var reglage: Reglage? = null
    private var niveau = -1
    private var effet: androidx.compose.ui.graphics.RenderEffect? = null
    private var shader: Any? = null

    @RequiresApi(31)
    fun effet(r: Reglage, dp: Float): androidx.compose.ui.graphics.RenderEffect {
        val n = Fluidite.niveau
        effet?.let { if (r == reglage && n == niveau) return it }
        if (n != niveau) shader = null
        reglage = r
        niveau = n
        return (if (LENTILLE) courber(r, dp) else flouter(r.flou, VIF)).asComposeRenderEffect().also { effet = it }
    }

    @RequiresApi(33)
    private fun courber(r: Reglage, dp: Float): RenderEffect {
        val s = (shader as? RuntimeShader) ?: lentille(CADRE, niveau).also { shader = it }
        val c = r.cadre
        s.setFloatUniform("cadre", c.left, c.top, c.right, c.bottom)
        s.setFloatUniform("rayon", minOf(c.topLeftCornerRadius.x, c.width / 2, c.height / 2))
        s.eclairer(r.teinte.auNiveau(niveau, r.flou), if (niveau == 0) 0f else r.flou, r.fond, r.nuit, r.doigt, r.lueur, dp, r.courbe)
        // Le milieu s'adoucit dans le shader et les bords restent nets. Les grands panneaux partent d'une image déjà floue :
        // deux passes de plus pour la carte graphique, qu'on épargne aux petites pièces.
        val e = RenderEffect.createRuntimeShaderEffect(s, "content")
        return if (r.flou > 6 * dp && niveau > 0) RenderEffect.createChainEffect(e, flouter(r.flou * .4f)) else e
    }

    private companion object {
        @get:RequiresApi(31) val VIF: RenderEffect by lazy { RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.4f) })) }
    }
}

@RequiresApi(33)
internal fun RuntimeShader.eclairer(teinte: Color, flou: Float, fond: Color, nuit: Boolean, doigt: Offset, lueur: Float, dp: Float, courbe: Float = 1f) {
    setFloatUniform("dp", dp)
    setFloatUniform("courbe", courbe)
    setFloatUniform("flou", flou)
    setFloatUniform("teinte", teinte.red, teinte.green, teinte.blue, teinte.alpha)
    setFloatUniform("fond", fond.red, fond.green, fond.blue)
    setFloatUniform("nuit", if (nuit) 1f else 0f)
    setFloatUniform("doigt", doigt.x, doigt.y, lueur)
}

/** Une pilule de verre en image, pour ce qu'Android ne laisse pas dessiner en direct : un widget. [derriere] : ce qu'elle a derrière elle. */
@RequiresApi(33)
internal fun verreEnImage(l: Int, h: Int, dp: Float, c: Couleurs, derriere: (android.graphics.Canvas) -> Unit): Bitmap {
    val s = lentille(CADRE, 2)
    s.setFloatUniform("cadre", 0f, 0f, l.toFloat(), h.toFloat())
    s.setFloatUniform("rayon", h / 2f)
    s.eclairer(c.verreChamp, 9 * dp, c.fond, c.nuit, Offset.Zero, 0f, dp)
    val verre = RenderNode("verre").apply {
        setPosition(0, 0, l, h)
        setRenderEffect(RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(s, "content"), flouter(9 * dp * .4f)))
        setOutline(android.graphics.Outline().apply { setRoundRect(0, 0, l, h, h / 2f) })
        clipToOutline = true
        derriere(beginRecording())
        endRecording()
    }
    val racine = RenderNode("racine").apply { setPosition(0, 0, l, h); beginRecording().drawRenderNode(verre); endRecording() }
    val rendu = HardwareRenderer().apply { isOpaque = false; setContentRoot(racine) }
    return ImageReader.newInstance(l, h, PixelFormat.RGBA_8888, 1, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT).use { e ->
        rendu.setSurface(e.surface)
        rendu.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        e.acquireNextImage().use { i -> i.hardwareBuffer!!.use { b -> Bitmap.wrapHardwareBuffer(b, null)!!.copy(Bitmap.Config.ARGB_8888, false) } }.also { rendu.destroy() }
    }
}

/** Un flou d'écart-type [e], en pixels. */
@RequiresApi(31)
internal fun flouter(e: Float, avant: RenderEffect? = null): RenderEffect {
    val r = maxOf(.1f, (e - .5f) / .57735f)
    return if (avant == null) RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP) else RenderEffect.createBlurEffect(r, r, avant, Shader.TileMode.CLAMP)
}

/** Une découpe qui change pendant que la pièce s'ouvre ou se referme. */
internal data class Decoupe(val r: RoundRect) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(r)
}

/**
 * Une pièce de verre posée sur [d]. [teinte] : sa couleur, translucide. [flou] : combien le milieu s'adoucit, 0 pour une carte posée sur le fond.
 * [goutte] : ce qui la déforme sous le doigt. [cadre] : sa forme du moment, si elle est en train de s'ouvrir. [courbe] : 1 pour une lentille, 0 pour du verre plat.
 * Avant Android 12, le verre devient presque plein pour que le texte reste lisible.
 */
@Composable
fun Modifier.verre(
    d: Decor?, forme: Shape = CircleShape, teinte: Color = couleurs.verre, flou: Dp = 3.2.dp, ombre: Dp = 8.dp,
    goutte: Goutte? = null, cadre: (Density.(Size) -> RoundRect)? = null, courbe: () -> Float = { 1f },
): Modifier {
    val c = couleurs
    val calque = rememberGraphicsLayer()
    val optique = remember { Optique() }
    var ici: LayoutCoordinates? by remember { mutableStateOf(null, neverEqualPolicy()) }
    return this
        .graphicsLayer {
            shape = if (cadre == null) forme else Decoupe(cadre(this, size))
            clip = true
            shadowElevation = ombre.toPx()
            ambientShadowColor = c.ombre.copy(alpha = .5f)
            spotShadowColor = c.ombre.copy(alpha = .55f)
        }
        .onGloballyPositioned { ici = it }
        .drawWithContent {
            val a = ici
            val r = if (cadre != null) cadre(this, size) else (forme.createOutline(size, layoutDirection, this) as? Outline.Rounded)?.roundRect ?: RoundRect(0f, 0f, size.width, size.height, CornerRadius.Zero)
            if (FLOU && d != null && a != null && a.isAttached) {
                calque.record {
                    drawRect(c.fond)
                    montrer(d, a)
                }
                calque.renderEffect = optique.effet(Reglage(r, teinte, flou.toPx(), c.fond, c.nuit, goutte?.doigt ?: Offset.Zero, if (goutte == null) 0f else goutte.presse.value.coerceIn(0f, 1f) * if (c.nuit) .2f else .5f, courbe()), density)
                drawLayer(calque)
                if (!LENTILLE) drawRect(teinte)
            } else {
                drawRect(c.fond)
                drawRect(teinte.copy(alpha = minOf(1f, teinte.alpha + .45f)))
            }
            if (!LENTILLE) arete(r, c)
            drawContent()
        }
}

/** Le volume et la lumière du verre, quand la carte graphique ne sait pas les calculer. Sert aussi au gel. */
private fun DrawScope.arete(r: RoundRect, c: Couleurs, force: Float = 1f) {
    drawRect(Brush.verticalGradient(listOf(c.reflet.copy(alpha = c.reflet.alpha * .26f * force), Color.Transparent), 0f, size.height * .6f))
    val l = 1.2.dp.toPx()
    val milieu = if (c.nuit) c.reflet.copy(alpha = c.reflet.alpha * .12f) else c.ombre.copy(alpha = .05f)
    val o = r.topLeftCornerRadius.x
    drawRoundRect(
        Brush.linearGradient(listOf(c.reflet, milieu, milieu, c.reflet.copy(alpha = c.reflet.alpha * .7f))),
        Offset(r.left + l / 2, r.top + l / 2), Size(r.width - l, r.height - l), CornerRadius(maxOf(0f, o - l / 2)), style = Stroke(l),
    )
}

/** Un bouton coloré posé sur du verre : une goutte de couleur, avec le même volume. */
@Composable
fun Modifier.gel(couleur: Color, forme: Shape = CircleShape): Modifier {
    val c = couleurs
    return graphicsLayer { shape = forme; clip = true }.drawWithContent {
        drawRect(couleur)
        (forme.createOutline(size, layoutDirection, this) as? Outline.Rounded)?.let {
            drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .3f), Color.Transparent), 0f, size.height * .55f))
            val l = 1.1.dp.toPx()
            drawRoundRect(
                Brush.linearGradient(listOf(Color.White.copy(alpha = .75f), Color.White.copy(alpha = .08f), Color.White.copy(alpha = .4f))),
                Offset(l / 2, l / 2), Size(size.width - l, size.height - l), CornerRadius(maxOf(0f, it.roundRect.topLeftCornerRadius.x - l / 2)), style = Stroke(l),
            )
        }
        drawContent()
    }
}
