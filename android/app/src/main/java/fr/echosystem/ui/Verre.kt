package fr.echosystem.ui

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Le verre. La page est enregistrée dans un calque ; chaque pièce de verre redessine ce calque à sa place,
 * flouté, plus vif, et courbé sur les bords comme par une lentille. Tout se passe sur la carte graphique :
 * quand la liste défile, le verre suit sans que l'appli recalcule quoi que ce soit.
 * Méthode : Backdrop, de Kyant (Apache 2.0). Une pièce de verre ne doit jamais être à l'intérieur de la page qu'elle montre.
 */

private val FLOU = Build.VERSION.SDK_INT >= 31
private val LENTILLE = Build.VERSION.SDK_INT >= 33

/** Ce que le verre voit derrière lui. */
@Stable
class Decor(internal val calque: GraphicsLayer) {
    internal var place: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
}

@Composable
fun rememberDecor(): Decor {
    val calque = rememberGraphicsLayer()
    return remember(calque) { Decor(calque) }
}

/** À poser sur la page que le verre doit laisser voir. */
fun Modifier.decor(d: Decor): Modifier = if (!FLOU) this else onGloballyPositioned { d.place = it }.drawWithContent {
    d.calque.record { this@drawWithContent.drawContent() }
    drawLayer(d.calque)
}

private const val COURBURE = """
uniform shader content;
uniform float2 taille;
uniform float rayon;
uniform float bord;
uniform float force;

half4 main(float2 c) {
    float2 m = taille * 0.5;
    float2 p = c - m;
    float2 q = abs(p) - m + rayon;
    float dedans = rayon - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0);
    if (dedans >= bord) return content.eval(c);
    float x = 1.0 - max(dedans, 0.0) / bord;
    float k = (1.0 - sqrt(1.0 - x * x)) * force;
    float2 q2 = abs(p) - m + min(rayon * 1.5, min(m.x, m.y));
    float2 g = (q2.x >= 0.0 || q2.y >= 0.0) ? normalize(max(q2, 0.001)) : (q2.x > q2.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    return content.eval(c - k * g * sign(p));
}
"""

/** Garde l'effet tant que la pièce ne change pas de taille. */
private class Optique {
    private var taille = Size.Unspecified
    private var rayon = -1f
    private var effet: androidx.compose.ui.graphics.RenderEffect? = null
    private var shader: Any? = null

    @RequiresApi(31)
    fun effet(t: Size, r: Float, flou: Float, densite: Float): androidx.compose.ui.graphics.RenderEffect {
        effet?.let { if (t == taille && r == rayon) return it }
        taille = t
        rayon = r
        var e = RenderEffect.createBlurEffect(flou, flou, VIF, Shader.TileMode.CLAMP)
        if (LENTILLE) e = courber(e, t, r, densite)
        return e.asComposeRenderEffect().also { effet = it }
    }

    @RequiresApi(33)
    private fun courber(e: RenderEffect, t: Size, r: Float, densite: Float): RenderEffect {
        val s = (shader as? RuntimeShader) ?: RuntimeShader(COURBURE).also { shader = it }
        val bord = minOf(14 * densite, t.minDimension * .34f)
        s.setFloatUniform("taille", t.width, t.height)
        s.setFloatUniform("rayon", r)
        s.setFloatUniform("bord", bord)
        s.setFloatUniform("force", minOf(24 * densite, t.minDimension * .5f))
        return RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(s, "content"), e)
    }

    private companion object {
        @get:RequiresApi(31) val VIF: RenderEffect by lazy { RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.6f) })) }
    }
}

/**
 * Une pièce de verre posée sur la page. [teinte] : couleur du verre, translucide.
 * Sans flou possible (avant Android 12), le verre devient presque plein pour que le texte reste lisible.
 */
@Composable
fun Modifier.verre(d: Decor, forme: Shape = CircleShape, teinte: Color = couleurs.verre, flou: Dp = 7.dp, ombre: Dp = 10.dp): Modifier {
    val c = couleurs
    val calque = rememberGraphicsLayer()
    val optique = remember { Optique() }
    var ici: LayoutCoordinates? by remember { mutableStateOf(null, neverEqualPolicy()) }
    return this
        .graphicsLayer {
            shape = forme
            clip = true
            shadowElevation = ombre.toPx()
            ambientShadowColor = c.ombre.copy(alpha = .5f)
            spotShadowColor = c.ombre.copy(alpha = .55f)
        }
        .onGloballyPositioned { ici = it }
        .drawWithContent {
            val a = ici
            val p = d.place
            val contour = forme.createOutline(size, layoutDirection, this)
            if (FLOU && a != null && p != null && a.isAttached && p.isAttached) {
                val o = p.localPositionOf(a, Offset.Zero)
                val r = (contour as? Outline.Rounded)?.roundRect?.topLeftCornerRadius ?: CornerRadius.Zero
                calque.record { translate(-o.x, -o.y) { drawLayer(d.calque) } }
                calque.renderEffect = optique.effet(size, r.x, flou.toPx(), density)
                drawLayer(calque)
                drawRect(teinte)
            } else {
                drawRect(c.fond)
                drawRect(teinte.copy(alpha = minOf(1f, teinte.alpha + .3f)))
            }
            (contour as? Outline.Rounded)?.let {
                // le volume : plus clair en haut, à peine creusé en bas
                drawRect(Brush.verticalGradient(0f to c.reflet.copy(alpha = c.reflet.alpha * .26f), .5f to Color.Transparent, 1f to c.ombre.copy(alpha = .045f)))
                // l'arête : la lumière vient d'en haut à gauche et ressort en bas à droite
                val l = 1.2.dp.toPx()
                val milieu = if (c.nuit) c.reflet.copy(alpha = c.reflet.alpha * .12f) else c.ombre.copy(alpha = .1f)
                drawRoundRect(
                    Brush.linearGradient(0f to c.reflet, .36f to milieu, .66f to milieu, 1f to c.reflet.copy(alpha = c.reflet.alpha * .7f)),
                    Offset(l / 2, l / 2), Size(size.width - l, size.height - l), CornerRadius(maxOf(0f, it.roundRect.topLeftCornerRadius.x - l / 2)), style = Stroke(l),
                )
            }
            drawContent()
        }
}
