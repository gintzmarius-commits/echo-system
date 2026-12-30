package fr.echosystem.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import fr.echosystem.Casque
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh
import kotlinx.coroutines.launch

/** Des gouttes d'eau : leurs contours se rejoignent quand elles s'approchent, et le verre épouse la forme qu'elles prennent. */
private const val FUSION = OPTIQUE + """
uniform float3 gauche;
uniform float3 droite;
uniform float3 message;
uniform float3 casques[6];
uniform float lien;

float fondre(float x, float y, float k) {
    float h = max(k - abs(x - y), 0.0) / k;
    return min(x, y) - h * h * k * 0.25;
}
float dehors(float2 c) {
    float d = fondre(length(c - gauche.xy) - gauche.z, length(c - droite.xy) - droite.z, lien);
    for (int i = 0; i < 6; i++) {
        if (casques[i].z > 0.5) d = fondre(d, length(c - casques[i].xy) - casques[i].z, min(lien * 0.5, casques[i].z * 1.25));
    }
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

/** Où se pose un casque : autour d'un appareil (« tel », « pc »), dans sa bulle (« dans-tel »), en y rentrant (« sort-tel »), ou au milieu (« deux »). */
private data class Place(val ou: String, val rang: Int = 0, val nombre: Int = 1) {
    val dedans get() = ou.startsWith("dans-")
    val appareil get() = ou.substringAfter('-')
}

/** La goutte d'un casque. Sa place suit les deux appareils, qui bougent aussi : [ecart] n'est que ce qui l'en sépare encore. */
private class Casquette(vue: Casque.Vue, place: Place) {
    var vue by mutableStateOf(vue)
    var place by mutableStateOf(place)
    var tenue by mutableStateOf(false)
    val ecart = Animatable(Offset.Zero, Offset.VectorConverter)
    val rayon = Animatable(20f)
    val la = Animatable(0f)
}

/**
 * La scène d'Echo-system : ce téléphone à gauche, le PC à droite. Reliés, ils se rejoignent en une seule goutte ; sinon ils s'écartent.
 * Chaque casque est une goutte plus petite. Hors des bulles, il suit le son ; glissé dans la bulle d'un appareil, il y reste.
 * [demander] : ce que l'utilisateur a fait d'un casque, voir demanderCasque dans pc/casque.go. [choisir] : il veut son menu.
 * [messages] : à chaque changement, une petite goutte passe du téléphone au PC.
 */
@Composable
fun Gouttes(connu: Boolean, relie: Boolean, messages: Int, casques: Casque.Vus, demander: (Casque.Vue, String) -> Unit, choisir: (Casque.Vue) -> Unit, modifier: Modifier = Modifier) {
    val portee = rememberCoroutineScope()
    val fond = LocalFond.current
    val c = couleurs
    val ecart = remember { Animatable(if (relie) 0f else 1f) }
    val vient = remember { Animatable(1f) } // elles entrent par les deux bords de l'écran
    val passe = remember { Animatable(1f) }
    val tire = remember { Array(2) { Animatable(Offset.Zero, Offset.VectorConverter) } }
    LaunchedEffect(Unit) { vient.animateTo(0f, spring(.72f, 90f, .001f)) }
    LaunchedEffect(relie) { ecart.animateTo(if (relie) 0f else 1f, EAU) }
    LaunchedEffect(messages) { if (messages > 0 && relie) { passe.snapTo(0f); passe.animateTo(1f, spring(1f, 60f, .002f)) } }

    val petites = remember { mutableStateListOf<Casquette>() }
    var visee by remember { mutableStateOf("") } // l'appareil au-dessus duquel on tient un casque : sa bulle s'ouvre
    val gonfle = listOf("tel", "pc").map { animateFloatAsState(if (visee == it) 1.09f else 1f, EAU, label = "gonfle") }
    val monte = listOf("tel", "pc").map { q -> animateFloatAsState(if (visee == q || petites.any { it.place.ou == "dans-$q" }) 1f else 0f, EAU, label = "monte") } // son icône fait de la place
    var taille by remember { mutableStateOf(Size.Zero) }
    val dp = LocalDensity.current.density

    /** Le centre et le rayon de la goutte d'un appareil, en pixels. */
    fun goutte(i: Int, t: Size = taille): Triple<Float, Float, Float> {
        val d = tire[i].value
        // reliées, tirer l'une entraîne un peu l'autre
        val suit = if (relie) tire[1 - i].value * .3f else Offset.Zero
        val loin = (72 + 32 * ecart.value) * dp + vient.value * t.width * .6f
        val r = (if (i == 1 && connu) 70f else 58f) * gonfle[i].value
        return Triple(t.width / 2 - 4 * dp + (if (i == 0) -loin else loin) + d.x + suit.x, t.height - 104 * dp + d.y + suit.y, r * dp)
    }
    /** Le centre d'une place, là où en sont les deux appareils à cet instant. */
    fun centre(p: Place): Offset {
        val milieu = p.rang - (p.nombre - 1) / 2f
        if (p.ou == "deux") {
            val (a, b) = goutte(0) to goutte(1)
            return Offset((a.first + b.first) / 2 + milieu * 78 * dp, (a.second + b.second) / 2 - 64 * dp)
        }
        val i = if (p.appareil == "tel") 0 else 1
        val (x, y, r) = goutte(i)
        if (p.ou.startsWith("sort-")) return Offset(x, y)
        if (p.dedans) return Offset(x + milieu * minOf(30f, 52f / maxOf(1, p.nombre - 1)) * dp, y + (if (i == 0) 31 else 38) * dp)
        // autour, à partir de l'épaule. Quand il y en a beaucoup, ils se serrent
        val angle = PI.toFloat() / 4 + p.rang * minOf(.89f, 2.67f / maxOf(1, p.nombre - 1))
        val loin = r + (if (p.nombre == 1) 27 else 24) * dp
        val bord = 34 * dp
        return Offset((x + (if (i == 0) -1 else 1) * sin(angle) * loin).let { if (taille.width > 2 * bord) it.coerceIn(bord, taille.width - bord) else it }, y - cos(angle) * loin)
    }
    /** Le rayon d'un casque à cette place, en points. */
    fun rayon(p: Place) = when {
        p.dedans -> 13f
        p.ou.startsWith("sort-") -> 20f
        p.nombre == 1 || p.ou == "deux" -> 36f
        else -> minOf(33f, 88 * sin(minOf(.89f, 2.67f / (p.nombre - 1)) / 2) * .96f)
    }
    fun absolu(g: Casquette) = centre(g.place) + g.ecart.value

    /** [lache] : du bout du doigt, il n'a pas à sauter. */
    fun bouger(g: Casquette, p: Place, lache: Boolean = false) = portee.launch {
        if (g.tenue || g.place == p) return@launch
        val avant = absolu(g)
        val saut = if (!lache && setOf(g.place.ou, p.ou) == setOf("tel", "pc")) Offset(0f, -900 * dp) else Offset.Zero // il saute par-dessus
        g.place = p
        launch { g.rayon.animateTo(rayon(p), spring(.6f, 200f, .05f)) }
        g.ecart.snapTo(avant - centre(p))
        g.ecart.animateTo(Offset.Zero, spring(.62f, 90f, Offset(.4f, .4f)), saut)
    }
    /** Donne sa place à chaque casque connecté. Un nouveau sort de l'appareil où il est, un casque éteint y rentre. */
    fun ranger(l: List<Casque.Vue>, lache: Boolean = false) {
        val presents = l.filter { it.ajoute && it.ou.isNotEmpty() }
        for ((ou, siens) in presents.groupBy { if (it.fixe.isNotEmpty() && it.ou in listOf(it.fixe, "deux")) "dans-${it.fixe}" else it.ou }) siens.forEachIndexed { rang, v ->
            val g = petites.firstOrNull { it.vue.adresse == v.adresse } ?: Casquette(v, if (ou == "deux") Place(ou) else Place("sort-" + ou.substringAfter('-'))).also(petites::add)
            g.vue = v
            bouger(g, Place(ou, rang, siens.size), lache)
            portee.launch { g.la.animateTo(1f, spring(.52f, 200f, .001f)) }
        }
        for (g in petites.filter { g -> presents.none { it.adresse == g.vue.adresse } }) {
            g.tenue = false
            bouger(g, Place(if (g.place.appareil == "tel") "sort-tel" else "sort-pc"))
            portee.launch { g.la.animateTo(0f, spring(1f, 300f, .01f)); petites.remove(g) }
        }
    }
    LaunchedEffect(casques) { ranger(casques.liste) }

    val etat by rememberUpdatedState(casques)
    val demande by rememberUpdatedState(demander)
    val menu by rememberUpdatedState(choisir)
    /** L'utilisateur l'a décidé : le casque y va sans attendre la réponse du PC. S'il refuse, elle le remet à sa place. */
    fun faire(v: Casque.Vue, quoi: String, lache: Boolean = false) {
        val vers = quoi.removePrefix("fixer-")
        ranger(etat.liste.map { if (it.adresse != v.adresse) it else if (quoi == "liberer") it.copy(fixe = "") else it.copy(fixe = if (vers == quoi) it.fixe else vers, ou = vers, passe = it.ou != vers) }, lache)
        demande(v, quoi)
    }
    fun toucher(g: Casquette): Boolean {
        when { g.vue.fixe.isNotEmpty() -> menu(g.vue); g.vue.ou == "tel" -> faire(g.vue, "pc"); g.vue.ou == "pc" -> faire(g.vue, "tel") }
        return true
    }
    /** Le doigt est sur un casque : il le suit partout. Lâché dans une bulle, il y reste ; lâché dehors, il suit de nouveau le son. */
    suspend fun AwaitPointerEventScope.tenir(g: Casquette, d: PointerInputChange) {
        val prise = absolu(g) - d.position
        val limite = d.uptimeMillis + viewConfiguration.longPressTimeoutMillis
        var vise: String? = null
        fun distance(i: Int, o: Offset) = goutte(i).let { (x, y) -> (o - Offset(x, y)).getDistance() }
        fun sous(o: Offset) = if (distance(0, o) < goutte(0).third + 6 * dp) "tel" else if (distance(1, o) < goutte(1).third + 6 * dp) "pc" else ""
        while (true) {
            val ev = if (g.tenue) awaitPointerEvent() else withTimeoutOrNull(maxOf(1, limite - SystemClock.uptimeMillis())) { awaitPointerEvent() }
            if (ev == null) return menu(g.vue) // appui long
            val e = ev.changes.firstOrNull { it.id == d.id }
            if (e == null || !g.tenue && e.isConsumed) break
            if (!e.pressed) {
                if (!g.tenue) { toucher(g); return }
                val o = e.position + prise // d'un geste vif, le dernier mouvement est loin de là où on lâche
                val (v, q) = g.vue to sous(o)
                val proche = if (distance(0, o) < distance(1, o)) "tel" else "pc"
                val quoi = when {
                    q.isNotEmpty() -> if (v.fixe == q && v.ou == q) "" else "fixer-$q"
                    v.fixe.isNotEmpty() -> "liberer"
                    v.ou != proche -> proche
                    else -> ""
                }
                g.tenue = false
                visee = ""
                portee.launch { g.rayon.animateTo(rayon(g.place), spring(.6f, 200f, .05f)) }
                portee.launch { g.ecart.animateTo(Offset.Zero, spring(.62f, 90f, Offset(.4f, .4f))) }
                if (quoi.isEmpty()) ranger(etat.liste) else faire(v, quoi, true)
                return
            }
            if (!g.tenue && (e.position - d.position).getDistance() > viewConfiguration.touchSlop * .7f) g.tenue = true
            if (g.tenue) {
                e.consume()
                val voulu = e.position + prise
                portee.launch { g.ecart.snapTo(voulu - centre(g.place)) }
                visee = sous(voulu)
                if (visee != vise) { vise = visee; portee.launch { g.rayon.animateTo(if (vise.isNullOrEmpty()) 36f else 13f, spring(.6f, 200f, .05f)) } }
            }
        }
        if (g.tenue) { g.tenue = false; visee = ""; portee.launch { g.ecart.animateTo(Offset.Zero, EAU_2D) } }
    }

    val calque = rememberGraphicsLayer()
    val shader = remember<Any?> { if (LENTILLE) lentille(FUSION, 2) else null } // sans type : avant Android 13, le nommer ici ferait planter
    var ici: LayoutCoordinates? by remember { mutableStateOf(null, neverEqualPolicy()) }
    Box(
        modifier.fillMaxWidth().height(266.dp).onGloballyPositioned { ici = it; taille = it.size.toSize() }
            .drawBehind {
                val p = ici
                val (a, b) = goutte(0, size) to goutte(1, size)
                val v = passe.value
                val m = Triple(a.first + (b.first - a.first) * v, a.second + (b.second - a.second) * v - sin(v * PI.toFloat()) * 74 * density, if (v < 1f) sin(v * PI.toFloat()) * 17 * density else 0f)
                if (shader != null && LENTILLE && p != null && p.isAttached && fond != null) {
                    val eau = FloatArray(18) // shortcut: six casques à la fois, agrandir le tableau de FUSION si quelqu'un en connecte plus
                    petites.take(6).forEachIndexed { i, g -> val o = absolu(g); eau[3 * i] = o.x; eau[3 * i + 1] = o.y; eau[3 * i + 2] = (g.rayon.value * g.la.value).coerceAtLeast(0f) * density }
                    calque.record { drawRect(c.fond); montrer(fond, p) }
                    calque.renderEffect = fusion(shader, a, b, m, eau, (40 + 52 * (1f - ecart.value.coerceIn(0f, 1f))) * density, if (relie) c.lien.copy(alpha = if (c.nuit) .22f else .12f) else c.verre, c, density)
                    drawLayer(calque)
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown(false)
                    petites.lastOrNull { !it.place.ou.startsWith("sort-") && (d.position - absolu(it)).getDistance() < maxOf(it.rayon.value + 6, 22f) * dp }?.let { return@awaitEachGesture tenir(it, d) }
                    val i = if (d.position.x < size.width / 2) 0 else 1
                    var pris = false
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        if (!e.pressed) break
                        val somme = e.position - d.position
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
                }
            },
    ) {
        Dedans(Icones.Telephone, 40.dp, if (relie) c.lien else c.texte, 56.dp) { t -> goutte(0, t).let { it.copy(second = it.second - 11 * density * monte[0].value) } }
        Dedans(Icones.Ordinateur, if (connu) 50.dp else 40.dp, if (relie) c.lien else c.doux, if (connu) 66.dp else 56.dp) { t -> goutte(1, t).let { it.copy(second = it.second - 11 * density * monte[1].value) } }
        for (g in petites) key(g) { DansCasque(g, if (g.tenue) visee.isNotEmpty() else g.place.dedans, ::absolu, ::toucher) { v, quoi -> faire(v, quoi) } }
    }
}

/** Ce qu'on voit dans la goutte d'un casque : son nom, ou juste une pastille quand il est dans la bulle d'un appareil. */
@Composable
private fun DansCasque(g: Casquette, dedans: Boolean, absolu: (Casquette) -> Offset, toucher: (Casquette) -> Boolean, demander: (Casque.Vue, String) -> Unit) = Box(Modifier.fillMaxSize().graphicsLayer {
    val o = absolu(g)
    translationX = o.x - size.width / 2
    translationY = o.y - size.height / 2
    (g.la.value * if (dedans) 1f else g.rayon.value / 36f).coerceIn(0f, 1.1f).let { scaleX = it; scaleY = it }
}, Alignment.Center) {
    val v = g.vue
    // il arrive : son icône bat le temps de la connexion
    val bat = if (v.passe) rememberInfiniteTransition(label = "passe").animateFloat(.76f, 1.14f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "passe") else null
    val battre = Modifier.graphicsLayer { bat?.value?.let { scaleX = it; scaleY = it } }
    val dire = Modifier.clearAndSetSemantics {
        contentDescription = v.nom + when (v.fixe) { "tel" -> ", gardé sur ce téléphone"; "pc" -> ", gardé sur le PC"; else -> "" }
        role = Role.Button
        onClick(if (v.fixe.isEmpty()) "Changer d'appareil" else "Choisir") { toucher(g) }
        customActions = listOf("fixer-tel" to "Garder sur ce téléphone", "fixer-pc" to "Garder sur le PC", "liberer" to "Suivre le son").filter { (f, _) -> f != "fixer-${v.fixe}" && (f != "liberer" || v.fixe.isNotEmpty()) }
            .map { (f, nom) -> CustomAccessibilityAction(nom) { demander(v, f); true } }
    }
    if (dedans) Box(dire.size(27.dp).background(couleurs.lien.copy(alpha = .17f), CircleShape), Alignment.Center) { Icone(Icones.Ecouteurs, null, battre, couleurs.lien, 16.dp) }
    else {
        if (!LENTILLE) Box(Modifier.size(72.dp).verre(LocalFond.current, flou = 0.dp))
        Column(dire.size(72.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Icone(Icones.Ecouteurs, null, battre, couleurs.lien, 23.dp)
            // en points : le nom doit tenir dans la goutte, même avec une grande police
            Texte(v.nom, Modifier.padding(top = 1.dp).widthIn(max = 60.dp), Style.mini.copy(lineHeight = with(LocalDensity.current) { 11.dp.toSp() }), lignes = 2, align = TextAlign.Center, graisse = FontWeight.SemiBold, taille = with(LocalDensity.current) { 10.dp.toSp() })
        }
    }
}

/** L'icône au centre d'une goutte, qui la suit. Avant Android 13, un rond de verre ordinaire de [rayon] remplace la goutte. */
@Composable
private fun Dedans(icone: ImageVector, taille: Dp, couleur: Color, rayon: Dp, ou: Density.(Size) -> Triple<Float, Float, Float>) = Box(Modifier.fillMaxSize().graphicsLayer {
    val (x, y, r) = ou(this, size)
    translationX = x - size.width / 2
    translationY = y - size.height / 2
    (r / (58 * density)).coerceIn(0f, 1.05f).let { scaleX = it; scaleY = it }
}, Alignment.Center) {
    if (!LENTILLE) Box(Modifier.size(rayon * 2).verre(LocalFond.current, flou = 0.dp))
    Icone(icone, null, couleur = couleur, taille = taille)
}

@RequiresApi(33)
private fun fusion(shader: Any, a: Triple<Float, Float, Float>, b: Triple<Float, Float, Float>, m: Triple<Float, Float, Float>, casques: FloatArray, lien: Float, teinte: Color, c: Couleurs, dp: Float): androidx.compose.ui.graphics.RenderEffect {
    val s = shader as RuntimeShader
    s.setFloatUniform("gauche", a.first, a.second, a.third)
    s.setFloatUniform("droite", b.first, b.second, b.third)
    s.setFloatUniform("message", m.first, m.second, m.third)
    s.setFloatUniform("casques", casques)
    s.setFloatUniform("lien", lien)
    s.eclairer(teinte, 0f, c.fond, c.nuit, Offset.Zero, 0f, dp)
    return RenderEffect.createRuntimeShaderEffect(s, "content").asComposeRenderEffect()
}
