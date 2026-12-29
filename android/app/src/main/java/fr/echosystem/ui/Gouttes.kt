package fr.echosystem.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.echosystem.Casque
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.tanh
import kotlinx.coroutines.launch

/** Des gouttes d'eau : leurs contours se rejoignent quand elles s'approchent, et le verre épouse la forme qu'elles prennent. */
private const val FUSION = OPTIQUE + """
uniform float3 gauche;
uniform float3 droite;
uniform float3 message;
uniform float3 casque;
uniform float lien;

float fondre(float x, float y, float k) {
    float h = max(k - abs(x - y), 0.0) / k;
    return min(x, y) - h * h * k * 0.25;
}
float dehors(float2 c) {
    float d = fondre(length(c - gauche.xy) - gauche.z, length(c - droite.xy) - droite.z, lien);
    if (casque.z > 0.5) d = fondre(d, length(c - casque.xy) - casque.z, lien * 0.5);
    return message.z > 0.5 ? fondre(d, length(c - message.xy) - message.z, lien * 0.45) : d;
}
half4 main(float2 c) {
    float e = dehors(c);
    float plein = clamp(0.5 - e, 0.0, 1.0);
    float o = max(dehors(c - float2(0.0, 7.0 * dp)), 0.0) / dp;
    float ombre = exp(-o / 9.0) * (nuit < 0.5 ? 0.15 : 0.45) + exp(-o / 2.2) * 0.04;
    float3 v = float3(0.0);
    if (plein > 0.0) {
        float2 g = float2(dehors(c + float2(1.0, 0.0)) - dehors(c - float2(1.0, 0.0)), dehors(c + float2(0.0, 1.0)) - dehors(c - float2(0.0, 1.0)));
        v = verre(c, max(-e, 0.0), g / max(length(g), 0.0001), 60.0 * dp, float2(0.0));
    }
    float3 sombre = nuit < 0.5 ? float3(0.106, 0.165, 0.267) : float3(0.0);
    float s = ombre * (1.0 - plein);
    return half4(half3(v * plein + sombre * s), half(plein + s));
}
"""

private val EAU = spring<Float>(.46f, 120f, .001f)
private val EAU_2D = spring(.4f, 190f, Offset(.4f, .4f))

/**
 * La scène d'Echo-system : ce téléphone à gauche, le PC à droite. Reliés, ils se rejoignent en une seule goutte ; sinon ils s'écartent.
 * Une troisième, plus petite, se colle à celui qui a les écouteurs ; la toucher, ou la tirer vers l'autre, les fait passer.
 * On peut les tirer du doigt. [messages] : à chaque changement, une petite goutte passe du téléphone au PC.
 */
@Composable
fun Gouttes(connu: Boolean, relie: Boolean, messages: Int, casque: Casque.Vue?, modifier: Modifier = Modifier) {
    val portee = rememberCoroutineScope()
    val fond = LocalFond.current
    val c = couleurs
    val ecart = remember { Animatable(if (relie) 0f else 1f) }
    val vient = remember { Animatable(1f) } // elles entrent par les deux bords de l'écran
    val passe = remember { Animatable(1f) }
    val tire = remember { Array(3) { Animatable(Offset.Zero, Offset.VectorConverter) } }
    LaunchedEffect(Unit) { vient.animateTo(0f, spring(.72f, 90f, .001f)) }
    LaunchedEffect(relie) { ecart.animateTo(if (relie) 0f else 1f, EAU) }
    val la = remember { Animatable(0f) } // les écouteurs sortent de leur appareil, et y rentrent quand on les range
    val cote = remember { Animatable(0f) } // 0 : sur ce téléphone, 1 : sur le PC
    val haut = remember { Animatable(1f) } // 0 : posés entre les deux, connectés aux deux
    LaunchedEffect(casque?.ou == "deux") { haut.animateTo(if (casque?.ou == "deux") 0f else 1f, spring(.6f, 90f, .001f)) }
    LaunchedEffect(casque?.ou) {
        val but = when (casque?.ou) { "tel" -> 0f; "pc" -> 1f; else -> .5f }
        if (casque != null) { if (la.value == 0f) cote.snapTo(but) else launch { cote.animateTo(but, spring(.6f, 55f, .001f)) } }
        la.animateTo(if (casque != null) 1f else 0f, spring(.52f, 200f, .001f))
    }
    LaunchedEffect(messages) { if (messages > 0 && relie) { passe.snapTo(0f); passe.animateTo(1f, spring(1f, 60f, .002f)) } }

    /** Le centre et le rayon de chaque goutte, en pixels. */
    fun goutte(i: Int, t: Size, dp: Float): Triple<Float, Float, Float> {
        val d = tire[i].value
        // reliées, tirer l'une entraîne un peu l'autre
        val suit = if (relie) tire[1 - i].value * .3f else Offset.Zero
        val loin = (72 + 32 * ecart.value) * dp + vient.value * t.width * .6f
        val r = if (i == 1 && connu) 70f else 58f
        return Triple(t.width / 2 - 4 * dp + (if (i == 0) -loin else loin) + d.x + suit.x, t.height - 104 * dp + d.y + suit.y, r * dp)
    }
    /** Celle des écouteurs, posée sur l'épaule de son appareil. Elle saute par-dessus pour rejoindre l'autre. */
    fun ecouteurs(t: Size, dp: Float): Triple<Float, Float, Float> {
        val (a, b) = goutte(0, t, dp) to goutte(1, t, dp)
        val v = cote.value
        val (de, vers) = 60 * dp * la.value to (if (connu) 69 else 60) * dp * la.value
        return Triple((a.first - de) * (1 - v) + (b.first + vers) * v + tire[2].value.x, (a.second - de) * (1 - v) + (b.second - vers) * v - sin(v.coerceIn(0f, 1f) * PI.toFloat()) * 50 * dp * haut.value + tire[2].value.y, 36 * dp * la.value.coerceAtLeast(0f))
    }

    val ou by rememberUpdatedState(casque?.ou)
    fun passer(): Boolean { when (ou) { "tel" -> Casque.ici?.demander("pc"); "pc", "loin" -> Casque.ici?.demander("tel") }; return true }

    val calque = rememberGraphicsLayer()
    val shader = remember<Any?> { if (LENTILLE) lentille(FUSION, 2) else null } // sans type : avant Android 13, le nommer ici ferait planter
    var ici: LayoutCoordinates? by remember { mutableStateOf(null, neverEqualPolicy()) }
    Box(
        modifier.fillMaxWidth().height(256.dp).onGloballyPositioned { ici = it }
            .drawBehind {
                val p = ici
                val (a, b) = goutte(0, size, density) to goutte(1, size, density)
                val v = passe.value
                val m = Triple(a.first + (b.first - a.first) * v, a.second + (b.second - a.second) * v - sin(v * PI.toFloat()) * 74 * density, if (v < 1f) sin(v * PI.toFloat()) * 17 * density else 0f)
                if (shader != null && LENTILLE && p != null && p.isAttached && fond != null) {
                    calque.record { drawRect(c.fond); montrer(fond, p) }
                    calque.renderEffect = fusion(shader, a, b, m, ecouteurs(size, density), (40 + 52 * (1f - ecart.value.coerceIn(0f, 1f))) * density, if (relie) c.lien.copy(alpha = if (c.nuit) .22f else .12f) else c.verre, c, density)
                    drawLayer(calque)
                }
            }
            .pointerInput(Unit) {
                val dp = density
                awaitEachGesture {
                    val d = awaitFirstDown(false)
                    val (x, y, r) = ecouteurs(Size(size.width.toFloat(), size.height.toFloat()), dp)
                    val i = if (r > 0f && (d.position - Offset(x, y)).getDistance() < r + 6 * dp) 2 else if (d.position.x < size.width / 2) 0 else 1
                    var somme = Offset.Zero
                    var pris = false
                    var leve = false
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        if (!e.pressed) { leve = !e.isConsumed; break }
                        somme = e.position - d.position
                        if (!pris && somme.getDistance() > viewConfiguration.touchSlop && abs(somme.x) > abs(somme.y) * .7f) pris = true
                        if (pris) {
                            e.consume()
                            val n = somme.getDistance()
                            val k = 78.dp.toPx() * tanh(n / 130.dp.toPx()) / n
                            val o = somme * k
                            portee.launch { tire[i].snapTo(o) }
                        }
                    }
                    portee.launch { tire[i].animateTo(Offset.Zero, EAU_2D) }
                    if (i == 2 && leve && if (pris) somme.x * (.5f - cote.targetValue) > 0f else somme.getDistance() < viewConfiguration.touchSlop) passer()
                }
            },
    ) {
        Dedans(Icones.Telephone, 40.dp, if (relie) c.lien else c.texte, 56.dp) { goutte(0, it, density) }
        Dedans(Icones.Ordinateur, if (connu) 50.dp else 40.dp, if (relie) c.lien else c.doux, if (connu) 66.dp else 56.dp) { goutte(1, it, density) }
        Dedans(Icones.Ecouteurs, 27.dp, if (casque?.ou == "loin") c.doux else c.lien, 36.dp, Modifier.semantics { contentDescription = casque?.nom ?: "Écouteurs"; role = Role.Button; onClick("Changer d'appareil", ::passer) }.takeIf { casque != null } ?: Modifier) { ecouteurs(it, density) }
    }
}

/** L'icône au centre d'une goutte, qui la suit. Avant Android 13, un rond de verre ordinaire de [rayon] remplace la goutte. */
@Composable
private fun Dedans(icone: ImageVector, taille: Dp, couleur: Color, rayon: Dp, modifier: Modifier = Modifier, ou: Density.(Size) -> Triple<Float, Float, Float>) = Box(Modifier.fillMaxSize().graphicsLayer {
    val (x, y, r) = ou(this, size)
    translationX = x - size.width / 2
    translationY = y - size.height / 2
    (r / (if (rayon < 40.dp) rayon.toPx() else 58 * density)).coerceIn(0f, 1.05f).let { scaleX = it; scaleY = it }
}, Alignment.Center) {
    if (!LENTILLE) Box(Modifier.size(rayon * 2).verre(LocalFond.current, flou = 0.dp))
    Icone(icone, null, modifier, couleur, taille)
}

@RequiresApi(33)
private fun fusion(shader: Any, a: Triple<Float, Float, Float>, b: Triple<Float, Float, Float>, m: Triple<Float, Float, Float>, e: Triple<Float, Float, Float>, lien: Float, teinte: Color, c: Couleurs, dp: Float): androidx.compose.ui.graphics.RenderEffect {
    val s = shader as RuntimeShader
    s.setFloatUniform("gauche", a.first, a.second, a.third)
    s.setFloatUniform("droite", b.first, b.second, b.third)
    s.setFloatUniform("message", m.first, m.second, m.third)
    s.setFloatUniform("casque", e.first, e.second, e.third)
    s.setFloatUniform("lien", lien)
    s.eclairer(teinte, 0f, c.fond, c.nuit, Offset.Zero, 0f, dp)
    return RenderEffect.createRuntimeShaderEffect(s, "content").asComposeRenderEffect()
}
