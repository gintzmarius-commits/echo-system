package fr.echosystem.ui

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.echosystem.Arrivages
import fr.echosystem.EchoService
import fr.echosystem.Element
import fr.echosystem.Fichiers
import fr.echosystem.FichiersActivity
import fr.echosystem.GalerieActivity
import fr.echosystem.Lieu
import fr.echosystem.Medias
import fr.echosystem.Piece
import fr.echosystem.Racines
import fr.echosystem.SurPC
import fr.echosystem.Tenus
import fr.echosystem.Transfert
import fr.echosystem.objets
import fr.echosystem.sansAccent
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 1,2 Mo */
fun poids(o: Long): String {
    if (o < 1000) return "$o o"
    var v = o / 1000.0
    var i = 0
    while (v >= 999.5 && i < 3) { v /= 1000; i++ }
    return (if (v < 10 && i > 0) String.format(Locale.FRENCH, "%.1f", v) else "%.0f".format(v)) + " " + listOf("Ko", "Mo", "Go", "To")[i]
}

/** Un geste sur l'un des deux appareils : [ou] vaut « tel » ou « pc ». */
suspend fun geste(ctx: Context, ou: String, m: String, p: JSONObject = JSONObject()): Any = withContext(Dispatchers.IO) { if (ou == "pc") SurPC.demander(ctx, m, p) else Fichiers.faire(ctx, m, p) }
suspend fun elements(ctx: Context, ou: String, m: String, p: JSONObject): List<Element> = (geste(ctx, ou, m, p) as JSONArray).objets().map(Element::lire)

fun Element.piece(ou: String) = Piece(if (ou == "pc") SurPC.id(chemin) else Uri.fromFile(File(chemin)).toString(), type, nom)

/** Fait [f] et dit ce qui n'a pas marché. */
internal fun CoroutineScope.tenter(ctx: Context, f: suspend () -> Unit) = launch { runCatching { f() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; ctx.dire(it.message ?: "Ça n'a pas marché.") } }

// ---- L'eau d'une réserve

/** Une surface d'eau qui reste à l'horizontale quand on penche le téléphone, et qui clapote quand il bouge. */
private class Eau {
    var vise = 0f
    var angle by mutableFloatStateOf(0f)
    var temps by mutableFloatStateOf(0f)
    private var elan = 0f
    var remous by mutableFloatStateOf(1f)

    fun avancer(s: Float) {
        elan += (-(angle - vise) * 46f - elan * 3.4f) * s
        angle += elan * s
        remous = (remous + (minOf(1f, abs(elan) / 60f) - remous) * minOf(1f, s * if (abs(elan) / 60f > remous) 9f else .9f))
        temps += s
        calme = if (abs(angle - vise) < 1.2f && abs(elan) < 2) calme + s else 0f
    }
    var calme = 0f
        private set
}

@Composable
private fun rememberEau(): Eau {
    val ctx = LocalContext.current
    val eau = remember { Eau() }
    DisposableEffect(Unit) {
        val m = ctx.getSystemService(SensorManager::class.java)
        val c = m.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val l = object : SensorEventListener {
            // posé à plat, le téléphone n'a plus de haut ni de bas : l'eau revient droite
            override fun onSensorChanged(e: SensorEvent) { val (x, y) = e.values[0] to e.values[1]; if (hypot(x, y) > 2.5f && y > -2f) eau.vise = (atan2(x, y) * 180 / PI).toFloat().coerceIn(-70f, 70f) else eau.vise = 0f }
            override fun onAccuracyChanged(s: Sensor, n: Int) = Unit
        }
        if (c != null) m.registerListener(l, c, SensorManager.SENSOR_DELAY_GAME)
        onDispose { m.unregisterListener(l) }
    }
    LaunchedEffect(Unit) {
        var avant = withFrameNanos { it }
        while (true) {
            withFrameNanos { eau.avancer(((it - avant) / 1e9f).coerceAtMost(.04f)); avant = it }
            // rien ne bouge depuis un moment : l'eau s'endort jusqu'à ce qu'on penche le téléphone, pour épargner la batterie
            if (eau.calme > 8) { while (abs(eau.angle - eau.vise) < 2) delay(120); avant = withFrameNanos { it } }
        }
    }
    return eau
}

/** La place prise sur un appareil : de l'eau dans une bulle de verre. */
@Composable
private fun Reserve(eau: Eau, icone: ImageVector, nom: String, detail: String, part: Float, depuis: Dp, modifier: Modifier = Modifier, clic: () -> Unit) {
    val c = couleurs
    val fond = rememberDecor(LocalFond.current)
    val g = rememberGoutte()
    val plein = remember { Animatable(0f) }
    LaunchedEffect(part) { plein.animateTo(part, spring(.5f, 26f, .001f)) }
    val trace = remember { Path() }
    val rond = remember { Path() }
    Box(modifier.arrivee(x = depuis).fluide(g, clic = clic).size(RESERVE), Alignment.Center) {
        Canvas(Modifier.fillMaxSize().decor(fond).padding(3.dp)) {
            val r = size.minDimension / 2
            rond.rewind(); rond.addOval(Rect(center, r))
            clipPath(rond) {
                rotate(eau.angle) {
                    val y = center.y + r - 2 * r * plein.value.coerceIn(0f, 1f)
                    if (plein.value > .005f) for (couche in 0..1) {
                        trace.rewind()
                        val creux = (2.2f + 7f * eau.remous).dp.toPx() * if (couche == 0) 1f else .8f
                        val de = -r * .6f
                        var x = de
                        trace.moveTo(x, y)
                        while (x <= size.width + r * .6f) {
                            trace.lineTo(x, y + creux * sin(x / r * 2.4f + eau.temps * (if (couche == 0) 1.5f else -1.15f) + couche * 2f) + if (couche == 0) -2.dp.toPx() else 1.dp.toPx())
                            x += 6f
                        }
                        trace.lineTo(x, center.y + 2 * r); trace.lineTo(de, center.y + 2 * r); trace.close()
                        val teintes = if (couche == 0) listOf(Color(0xFFECB4FF), Color(0xFFA566FF)) else listOf(Color(0xFFB678FF), Color(0xFF7438F6))
                        drawPath(trace, Brush.verticalGradient(teintes, y - 10, center.y + r), if (couche == 0) .55f else if (c.nuit) .72f else .62f)
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().then(if (FLOU) Modifier.verre(fond, teinte = Color.Transparent, flou = 0.dp, ombre = 6.dp, goutte = g) else Modifier.border(1.5.dp, c.trait, CircleShape)))
        Column(Modifier.padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icone(icone, null, taille = 27.dp)
            Texte(nom, Modifier.padding(top = 6.dp), Style.petit, graisse = FontWeight.SemiBold, lignes = 1, align = TextAlign.Center)
            Texte(detail, Modifier.padding(top = 1.dp), Style.mini, c.texte.copy(alpha = .78f), 2, TextAlign.Center)
        }
    }
}
private val RESERVE = 152.dp

// ---- L'accueil

private val GENRES = mapOf("images" to Icones.Image, "videos" to Icones.Film, "musique" to Icones.Musique, "documents" to Icones.Texte, "telechargements" to Icones.Enregistrer, "bureau" to Icones.Ordinateur, "carte" to Icones.Disque, "telephone" to Icones.Telephone, "disque" to Icones.Disque)
private fun iconeDe(e: Element): ImageVector = when {
    e.dossier -> Icones.Dossier
    e.type.startsWith("image/") -> Icones.Image
    e.type.startsWith("video/") -> Icones.Film
    e.type.startsWith("audio/") -> Icones.Musique
    e.type == "application/pdf" || e.type.startsWith("text/") || "document" in e.type || "word" in e.type -> Icones.Texte
    "zip" in e.type || "compressed" in e.type || "tar" in e.type || "rar" in e.type -> Icones.Archive
    else -> Icones.Fichier
}

@Composable
fun AccueilFichiers() {
    val a = LocalActivite.current as FichiersActivity
    val permis = remember(a.autorisations) { Fichiers.permis(a) }
    var tel by remember { mutableStateOf<Racines?>(null) }
    var pc by remember { mutableStateOf<Racines?>(null) }
    var refus by remember { mutableStateOf("") }
    var recents by remember { mutableStateOf<List<Element>?>(null) }
    var q by remember { mutableStateOf("") }
    var trouves by remember { mutableStateOf<List<Pair<String, Element>>?>(null) }
    val etat = rememberListe()
    val eau = rememberEau()
    val voir = rememberVoir()
    LaunchedEffect(permis, a.autorisations, a.version) {
        if (permis) { tel = withContext(Dispatchers.IO) { runCatching { Fichiers.racines(a) }.getOrNull() }; recents = withContext(Dispatchers.IO) { runCatching { Fichiers.recents(a, 20) }.getOrDefault(emptyList()) } }
        runCatching { Racines.lire(geste(a, "pc", "racines") as JSONObject) }.onSuccess { pc = it }.onFailure { pc = null; refus = it.message ?: "" }
    }
    LaunchedEffect(q) {
        if (q.isBlank()) { trouves = null; return@LaunchedEffect }
        delay(180)
        fun p(l: Lieu) = JSONObject().put("q", q).put("chemin", l.chemin)
        val ici = tel?.lieux?.filter { it.genre in setOf("telephone", "carte") }?.flatMap { runCatching { elements(a, "tel", "chercher", p(it)) }.getOrDefault(emptyList()) } ?: emptyList()
        trouves = ici.map { "tel" to it }
        val la = pc?.lieux?.flatMap { runCatching { elements(a, "pc", "chercher", p(it)) }.getOrDefault(emptyList()) } ?: return@LaunchedEffect
        trouves = trouves.orEmpty() + la.distinct().map { "pc" to it }
    }
    Retour(q.isNotEmpty()) { q = "" }
    fun ouvrir(ou: String, e: Element, l: List<Element>, r: Rect?) = if (e.dossier) a.pile.ouvrir(Route.Dossier(ou, e.chemin, e.nom)) else voir.ouvrir(ou, e, l, r)

    Ecran({ d ->
        Voile()
        if (permis) BarreRecherche(d, q, { q = it }, if (pc == null) "Chercher un fichier" else "Chercher ici et sur ton PC", null, "") {}
        Regarder(d, voir)
    }, if (permis) couleurs.accent else null) {
        if (!permis) Invitation(Icones.Dossier, "Tes fichiers, ici et sur ton PC", "Autorise l'accès à tous les fichiers : Android te montre un interrupteur à activer, puis reviens ici.", "Autoriser") { a.autoriser() }
        else LazyColumn(Modifier.fillMaxSize(), etat, margesPage(92.dp)) {
            item { Texte("Fichiers", Modifier.padding(start = 24.dp, top = 22.dp, bottom = 10.dp), Style.titre) }
            val t = trouves
            if (t != null) {
                items(t, { "${it.first}${it.second.chemin}" }) { (ou, e) -> LigneFichier(e, ou, ailleurs = ou == "pc", clic = { r -> ouvrir(ou, e, t.filter { it.first == ou }.map { it.second }, r) }) }
                if (t.isEmpty()) item { Texte("Rien trouvé à ce nom.", Modifier.padding(24.dp), couleur = couleurs.doux) }
                return@LazyColumn
            }
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally)) {
                    val r = tel
                    Reserve(eau, Icones.Telephone, "Ce téléphone", if (r == null) "" else "${poids(r.libre)} libres", if (r == null || r.total == 0L) 0f else 1f - r.libre.toFloat() / r.total, (-220).dp) { r?.lieux?.firstOrNull()?.let { a.pile.ouvrir(Route.Dossier("tel", it.chemin, "Ce téléphone")) } }
                    val o = pc
                    Reserve(eau, Icones.Ordinateur, o?.nom ?: "Ton PC", if (o != null) "${poids(o.libre)} libres" else if (EchoService.connecte) "Fermé pour l'instant" else "Pas relié", if (o == null || o.total == 0L) 0f else 1f - o.libre.toFloat() / o.total, 220.dp) {
                        if (o != null) a.pile.ouvrir(Route.Dossier("pc", "", o.nom)) else a.dire(refus)
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).carte(34.dp).padding(6.dp)) {
                    val l = (tel?.lieux ?: emptyList()).filter { it.genre !in setOf("telephone") }
                    val cases: List<Triple<ImageVector, String, () -> Unit>> = l.map { Triple(GENRES[it.genre] ?: Icones.Dossier, it.nom) { a.pile.ouvrir(Route.Dossier("tel", it.chemin, it.nom)) } } + Triple(Icones.Poubelle, "Corbeille") { a.pile.ouvrir(Route.Corbeille) }
                    cases.chunked(4).forEach { rang ->
                        Row(Modifier.fillMaxWidth()) {
                            for ((i, nom, f) in rang) Column(Modifier.weight(1f).touche(clic = f).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(50.dp).background(couleurs.lien.copy(alpha = .13f), RoundedCornerShape(17.dp)), Alignment.Center) { Icone(i, null, couleur = couleurs.lien, taille = 23.dp) }
                                Texte(nom, Modifier.padding(top = 7.dp), Style.mini, lignes = 1, taille = 11.5.sp)
                            }
                            repeat(4 - rang.size) { Box(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            val l = recents ?: return@LazyColumn
            if (l.isNotEmpty()) item { Texte("Récents", Modifier.padding(start = 24.dp, top = 16.dp, bottom = 6.dp), Style.petit, couleurs.doux, graisse = FontWeight.SemiBold) }
            items(l, { it.chemin }) { e -> LigneFichier(e, "tel", clic = { r -> ouvrir("tel", e, l, r) }) }
        }
    }
}

// ---- Une ligne

@Composable
internal fun Apercu(e: Element, ou: String, taille: Dp, modifier: Modifier = Modifier, rayon: Dp = 13.dp) {
    val visible = !e.dossier && (e.type.startsWith("image/") || e.type.startsWith("video/") || e.type == "application/pdf" && ou == "tel")
    val i = if (visible) image(e.piece(ou).id, Medias.VIGNETTE / 2) else null
    Box(modifier.size(taille).clip(RoundedCornerShape(rayon)).background(if (e.dossier) couleurs.lien.copy(alpha = .13f) else couleurs.carte), Alignment.Center) {
        if (i != null) Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icone(iconeDe(e), null, couleur = if (e.dossier) couleurs.lien else couleurs.doux, taille = taille * .48f)
    }
}

@Composable
private fun LigneFichier(e: Element, ou: String, choisi: Boolean = false, choix: Boolean = false, ailleurs: Boolean = false, tenir: (() -> Unit)? = null, clic: (Rect?) -> Unit) {
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val k = animateFloatAsState(if (choisi) 1f else 0f, REBOND, label = "choisi")
    Rangee({ clic(place[0]?.takeIf { it.isAttached }?.boundsInRoot()) }, Modifier.padding(horizontal = 8.dp).semantics { if (choix) selected = choisi }, fond = if (choisi) couleurs.lien.copy(alpha = .1f) else Color.Transparent, tenir = tenir) {
        Apercu(e, ou, 48.dp, Modifier.padding(start = 10.dp, top = 7.dp, bottom = 7.dp).onGloballyPositioned { place[0] = it })
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Texte(e.nom, style = Style.nom, lignes = 1)
            Texte(listOfNotNull(if (e.dossier) null else poids(e.taille), if (e.date > 0) quand(e.date) else null).joinToString("   "), Modifier.padding(top = 1.dp), Style.petit, couleurs.doux, 1)
        }
        if (ailleurs) Icone(Icones.Ordinateur, "Sur ton PC", Modifier.padding(end = 14.dp), couleurs.doux, 18.dp)
        if (choix) Canvas(Modifier.padding(end = 14.dp).size(24.dp)) { drawCircle(COCHE.copy(alpha = .28f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()), radius = size.minDimension / 2 - 1.dp.toPx()); drawCircle(COCHE, size.minDimension / 2 * k.value.coerceAtLeast(0f)) }
    }
}
private val COCHE = Color(0xFF7438F6)

// ---- Regarder un fichier

/** Le fichier qu'on regarde en grand. [suite] : les photos et les vidéos du même endroit, pour passer de l'une à l'autre. */
class Voir(private val a: Activite, private val portee: CoroutineScope) {
    var suite by mutableStateOf<List<Element>>(emptyList())
    var ici by mutableStateOf(-1)
    var ou by mutableStateOf("tel")
    var depart by mutableStateOf<Rect?>(null)
    var son by mutableStateOf<Piece?>(null)

    fun ouvrir(ou: String, e: Element, l: List<Element>, r: Rect?) {
        val p = e.piece(ou)
        when {
            p.image || p.video -> { suite = l.filter { !it.dossier && (it.type.startsWith("image/") || it.type.startsWith("video/")) }; this.ou = ou; depart = r; ici = suite.indexOf(e) }
            p.son -> son = p
            p.pdf || p.texte -> a.pile.ouvrir(Route.Document(p))
            else -> ailleurs(ou, e)
        }
    }

    fun ailleurs(ou: String, e: Element) = portee.tenter(a) { a.lancer(withContext(Dispatchers.IO) { Medias.ouvrir(a, e.piece(ou)) }, "Aucune appli n'ouvre ce type de fichier.") }
}

@Composable
private fun rememberVoir(): Voir {
    val a = LocalActivite.current
    val portee = rememberCoroutineScope()
    return remember { Voir(a, portee) }
}

@Composable
private fun BoxScope.Regarder(d: Decor, v: Voir) {
    val lecture = rememberLecture()
    var garde by remember { mutableStateOf<Piece?>(null) }
    v.son?.let { garde = it }
    LaunchedEffect(v.son) { v.son.let { if (it != null) lecture.charger(it.id) else lecture.arreter() } }
    Feuille(d, v.son != null, { v.son = null }) {
        garde?.let { p ->
            Texte(p.nom, Modifier.padding(12.dp), Style.page, lignes = 2)
            Son(p, true, RoundedCornerShape(28.dp), lecture) {}
        }
    }
    val e = v.suite.getOrNull(v.ici) ?: return
    val a = LocalActivite.current
    val portee = rememberCoroutineScope()
    Visionneuse(e.piece(v.ou), v.depart, gestes = { g ->
        if (EchoService.connecte) BoutonVerre(g, if (v.ou == "tel") Icones.Ordinateur else Icones.Telephone, if (v.ou == "tel") "Envoyer sur le PC" else "Enregistrer sur ce téléphone", taille = 54.dp) { portee.tenter(a) { withContext(Dispatchers.IO) { SurPC.transferer(a, v.ou, listOf(e.chemin)) } } }
        BoutonVerre(g, Icones.Partager, "Partager", taille = 54.dp) { portee.tenter(a) { a.lancer(withContext(Dispatchers.IO) { Medias.partager(a, e.piece(v.ou)) }) } }
    }, avant = v.suite.getOrNull(v.ici - 1)?.piece(v.ou), apres = v.suite.getOrNull(v.ici + 1)?.piece(v.ou), changer = { v.ici += it; v.depart = null }) { v.ici = -1 }
}

// ---- Un dossier

private enum class Tri(val nom: String) { NOM("Nom"), DATE("Date"), TAILLE("Taille") }
private fun trier(l: List<Element>, t: Tri): List<Element> = l.sortedWith(compareByDescending<Element> { it.dossier }.then(when (t) { Tri.NOM -> compareBy { sansAccent(it.nom).lowercase() }; Tri.DATE -> compareByDescending { it.date }; Tri.TAILLE -> compareByDescending { it.taille } }))

@Composable
fun PageDossier(ou: String, chemin: String, nom: String) {
    val a = LocalActivite.current as FichiersActivity
    val portee = rememberCoroutineScope()
    val racinePC = ou == "pc" && chemin.isEmpty() // les dossiers que le PC a ouverts au téléphone
    var tous by remember { mutableStateOf<List<Element>?>(null) }
    var lieux by remember { mutableStateOf<List<Lieu>>(emptyList()) }
    var erreur by remember { mutableStateOf("") }
    var q by remember { mutableStateOf("") }
    var trouves by remember { mutableStateOf<List<Element>?>(null) }
    var tri by remember { mutableStateOf(Tri.entries.getOrElse(a.reglages.getInt("tri", -1)) { if (chemin.endsWith("Download") || chemin.endsWith("Downloads")) Tri.DATE else Tri.NOM }) }
    var choisis by remember { mutableStateOf(emptySet<Element>()) }
    var feuille by remember { mutableStateOf("") } // « tri », « neuf », « renommer », « jeter », « plus »
    val voir = rememberVoir()
    val etat = rememberListe()
    LaunchedEffect(a.version, a.autorisations) {
        runCatching { if (racinePC) lieux = Racines.lire(geste(a, ou, "racines") as JSONObject).lieux else tous = elements(a, ou, "lister", JSONObject().put("chemin", chemin)) }
            .onSuccess { erreur = "" }.onFailure { erreur = it.message ?: "Ce dossier ne s'ouvre pas." }
        choisis = choisis.filter { it in tous.orEmpty() }.toSet()
    }
    LaunchedEffect(q, a.version) {
        if (q.isBlank()) { trouves = null; return@LaunchedEffect }
        delay(180)
        trouves = runCatching { elements(a, ou, "chercher", JSONObject().put("chemin", chemin).put("q", q)) }.getOrDefault(emptyList())
    }
    Retour(choisis.isNotEmpty() || q.isNotEmpty()) { if (choisis.isNotEmpty()) choisis = emptySet() else q = "" }
    val l = remember(tous, tri, trouves) { trouves ?: tous?.let { trier(it, tri) } }
    fun agir(m: String, p: JSONObject) = portee.tenter(a) { geste(a, ou, m, p); choisis = emptySet(); a.version++ }
    fun chemins() = JSONArray(choisis.map { it.chemin })
    fun prendre(garder: Boolean) { a.tenus = Tenus(ou, choisis.map { it.chemin }, garder); choisis = emptySet(); feuille = "" }

    Ecran({ d ->
        Voile(74.dp)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            BoutonVerre(d, Icones.Retour, "Retour") { a.pile.fermer() }
            Box(Modifier.weight(1f), Alignment.Center) {
                Row(Modifier.height(50.dp).verre(d).padding(start = 15.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icone(if (ou == "pc") Icones.Ordinateur else Icones.Dossier, null, taille = 20.dp)
                    Texte(if (choisis.isEmpty()) nom else "${choisis.size} choisi${if (choisis.size > 1) "s" else ""}", Modifier.padding(start = 9.dp), Style.nom, graisse = FontWeight.SemiBold, lignes = 1)
                }
            }
            if (racinePC) Box(Modifier.size(50.dp))
            else if (choisis.isEmpty()) BoutonVerre(d, Icones.Permuter, "Trier") { feuille = "tri" }
            else BoutonVerre(d, Icones.Choisi, "Tout choisir") { choisis = if (choisis.size == l.orEmpty().size) emptySet() else l.orEmpty().toSet() }
        }
        val tenus = a.tenus
        if (choisis.isNotEmpty()) BarreGestes(d) {
            if (EchoService.connecte) Geste(if (ou == "tel") Icones.Ordinateur else Icones.Telephone, if (ou == "tel") "Vers le PC" else "Vers ici") {
                val c = choisis.map { it.chemin }
                choisis = emptySet()
                portee.tenter(a) { withContext(Dispatchers.IO) { SurPC.transferer(a, ou, c) }; a.version++; if (ou == "tel") a.dire("Arrivé dans les téléchargements de ton PC") }
            }
            if (choisis.none { it.dossier }) Geste(Icones.Partager, "Partager") { val c = choisis.map { it.piece(ou) }; portee.tenter(a) { a.lancer(withContext(Dispatchers.IO) { Medias.partager(a, c) }) } }
            Geste(Icones.Ranger, "Déplacer") { prendre(false) }
            Geste(Icones.Poubelle, "Supprimer", couleurs.rouge) { feuille = "jeter" }
            Geste(Icones.Plus, "Plus") { feuille = "plus" }
        } else {
            if (tenus != null && !racinePC) Row(Modifier.align(Alignment.BottomCenter).arrivee(y = 160.dp).navigationBarsPadding().padding(bottom = 78.dp).height(54.dp).verre(d, teinte = couleurs.accent.copy(alpha = .82f), flou = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.touche {
                    a.tenus = null
                    portee.tenter(a) {
                        if (tenus.ou == ou) geste(a, ou, "deplacer", JSONObject().put("chemins", JSONArray(tenus.chemins)).put("dossier", chemin).put("garder", tenus.garder))
                        else {
                            withContext(Dispatchers.IO) { SurPC.transferer(a, tenus.ou, tenus.chemins, chemin) }
                            if (!tenus.garder) geste(a, tenus.ou, "supprimer", JSONObject().put("chemins", JSONArray(tenus.chemins)))
                        }
                        a.version++
                    }
                }.padding(start = 20.dp, end = 8.dp).height(54.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icone(Icones.Ranger, null, couleur = Color.White, taille = 21.dp)
                    Texte("Poser ici ${if (tenus.chemins.size > 1) "les ${tenus.chemins.size} éléments" else "« ${tenus.chemins[0].substringAfterLast('/').substringAfterLast('\\').take(18)} »"}", Modifier.padding(start = 10.dp), Style.nom, Color.White, 1)
                }
                Icone(Icones.Croix, "Annuler", Modifier.touche { a.tenus = null }.padding(15.dp), Color.White, 20.dp)
            }
            if (!racinePC) BarreRecherche(d, q, { q = it }, "Chercher dans ce dossier", Icones.NouveauDossier, "Nouveau dossier") { feuille = "neuf" }
        }
        Feuille(d, feuille == "tri", { feuille = "" }) {
            Texte("Trier par", Modifier.padding(12.dp), Style.page)
            for (t in Tri.entries) Choix(if (t == tri) Icones.Valider else Icones.Lignes, t.nom, couleur = if (t == tri) couleurs.lien else couleurs.texte) { tri = t; a.reglages.edit().putInt("tri", t.ordinal).apply(); feuille = "" }
        }
        Feuille(d, feuille == "plus", { feuille = "" }) {
            val seul = choisis.singleOrNull()
            if (seul != null) {
                Texte(seul.nom, Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp), Style.page, lignes = 2)
                Texte(listOfNotNull(if (seul.dossier) "Dossier" else poids(seul.taille), if (seul.date > 0) moment(seul.date) else null).joinToString(", "), Modifier.padding(start = 12.dp, top = 2.dp, end = 12.dp, bottom = 6.dp), couleur = couleurs.doux)
                Choix(Icones.Crayon, "Renommer") { feuille = "renommer" }
            }
            Choix(Icones.Copier, "Copier") { prendre(true) }
            if (seul != null && !seul.dossier) Choix(Icones.Ailleurs, "Ouvrir avec une autre appli") { feuille = ""; voir.ailleurs(ou, seul); choisis = emptySet() }
        }
        Nommer(d, feuille == "neuf", "Nouveau dossier", "", "Créer", { feuille = "" }) { agir("creer", JSONObject().put("dossier", chemin).put("nom", it)) }
        val seul = choisis.singleOrNull()
        Nommer(d, feuille == "renommer" && seul != null, "Renommer", seul?.nom ?: "", "Renommer", { feuille = "" }) { n -> if (seul != null) agir("renommer", JSONObject().put("chemin", seul.chemin).put("nom", n)) }
        Feuille(d, feuille == "jeter", { feuille = "" }) {
            Question(if (choisis.size > 1) "Supprimer ces ${choisis.size} éléments ?" else "Supprimer « ${choisis.firstOrNull()?.nom ?: ""} » ?", (choisis.size > 1).let { n -> if (ou == "tel") "${if (n) "Ils restent" else "Il reste"} trente jours dans la corbeille de Fichiers." else "Tu ${if (n) "les" else "le"} retrouveras dans la corbeille de ton PC." }, "Supprimer", { feuille = "" }, true) { agir("supprimer", JSONObject().put("chemins", chemins())) }
        }
        Regarder(d, voir)
    }) {
        if (racinePC) LazyColumn(Modifier.fillMaxSize(), contentPadding = margesPage(20.dp, 84.dp)) {
            items(lieux, { it.chemin }) { x -> Rangee({ a.pile.ouvrir(Route.Dossier("pc", x.chemin, x.nom)) }, Modifier.padding(horizontal = 8.dp)) {
                Box(Modifier.padding(start = 10.dp, top = 7.dp, bottom = 7.dp).size(48.dp).background(couleurs.lien.copy(alpha = .13f), RoundedCornerShape(13.dp)), Alignment.Center) { Icone(GENRES[x.genre] ?: Icones.Dossier, null, couleur = couleurs.lien, taille = 23.dp) }
                Texte(x.nom, Modifier.weight(1f).padding(horizontal = 14.dp), Style.nom)
                Icone(Icones.Suivant, null, Modifier.padding(end = 12.dp), couleurs.doux, 20.dp)
            } }
        } else if (l != null) LazyColumn(Modifier.fillMaxSize(), etat, margesPage(if (a.tenus == null) 92.dp else 152.dp, 84.dp)) {
            items(l, { it.chemin }) { e ->
                LigneFichier(e, ou, e in choisis, choisis.isNotEmpty(), tenir = { choisis = choisis + e }) { r ->
                    if (choisis.isNotEmpty()) choisis = if (e in choisis) choisis - e else choisis + e
                    else if (e.dossier) a.pile.ouvrir(Route.Dossier(ou, e.chemin, e.nom))
                    else voir.ouvrir(ou, e, l, r)
                }
            }
        }
        if (erreur.isNotEmpty()) Invitation(Icones.Bouclier, "Ce dossier ne s'ouvre pas", erreur)
        else if (l != null && l.isEmpty()) Invitation(if (q.isEmpty()) Icones.Ouvert else Icones.Chercher, if (q.isEmpty()) "Ce dossier est vide" else "Rien trouvé à ce nom", if (q.isEmpty()) "Pose-y des fichiers : choisis-les ailleurs, touche « Déplacer », puis reviens ici." else "Vérifie l'orthographe, ou cherche depuis l'accueil.")
    }
}

/** Les gestes sur ce qu'on a choisi, en verre, à la place de la recherche. */
@Composable
internal fun BoxScope.BarreGestes(d: Decor, contenu: @Composable RowScope.() -> Unit) =
    Row(Modifier.align(Alignment.BottomCenter).arrivee(y = 110.dp).navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp).fillMaxWidth().verre(d, RoundedCornerShape(32.dp), couleurs.verreChamp, 5.dp).padding(5.dp), content = contenu)

@Composable
internal fun RowScope.Geste(icone: ImageVector, nom: String, couleur: Color = couleurs.texte, clic: () -> Unit) =
    Column(Modifier.weight(1f).touche(clic = clic).padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icone(icone, null, couleur = couleur, taille = 22.dp)
        Texte(nom, Modifier.padding(top = 4.dp), Style.mini, couleur, 1)
    }

@Composable
private fun BoxScope.Nommer(d: Decor, ouverte: Boolean, titre: String, avant: String, oui: String, fermer: () -> Unit, fait: (String) -> Unit) = Feuille(d, ouverte, fermer) {
    var nom by remember(avant) { mutableStateOf(avant) }
    fun valider() { if (nom.isNotBlank()) { fait(nom.trim()); nom = ""; fermer() } }
    Texte(titre, Modifier.padding(12.dp), Style.page)
    Box(Modifier.padding(horizontal = 6.dp).fillMaxWidth().background(couleurs.appui.copy(alpha = .6f), RoundedCornerShape(22.dp)).padding(horizontal = 18.dp, vertical = 15.dp)) {
        Champ(nom, { nom = it }, "Son nom", Modifier.fillMaxWidth(), options = KeyboardOptions(imeAction = ImeAction.Done), actions = KeyboardActions { valider() })
    }
    Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
        BoutonPlein("Annuler", Modifier.weight(1f), couleurs.verreCarte, couleurs.texte, clic = fermer)
        BoutonPlein(oui, Modifier.weight(1f), actif = nom.isNotBlank()) { valider() }
    }
}

// ---- La corbeille

@Composable
fun PageCorbeille() {
    val a = LocalActivite.current as FichiersActivity
    val portee = rememberCoroutineScope()
    var l by remember { mutableStateOf<List<Element>?>(null) }
    var choisis by remember { mutableStateOf(emptySet<Element>()) }
    var vider by remember { mutableStateOf(false) }
    LaunchedEffect(a.version) { l = withContext(Dispatchers.IO) { runCatching { Fichiers.rangement(a).jetes() }.getOrDefault(emptyList()) }; choisis = emptySet() }
    Retour(choisis.isNotEmpty()) { choisis = emptySet() }
    Ecran({ d ->
        Voile(74.dp)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            BoutonVerre(d, Icones.Retour, "Retour") { a.pile.fermer() }
            Box(Modifier.weight(1f), Alignment.Center) { Box(Modifier.height(50.dp).verre(d).padding(horizontal = 20.dp), Alignment.Center) { Texte("Corbeille", style = Style.nom, graisse = FontWeight.SemiBold) } }
            if (l.isNullOrEmpty()) Box(Modifier.size(50.dp)) else BoutonVerre(d, Icones.Poubelle, "Vider la corbeille", couleur = couleurs.rouge) { vider = true }
        }
        if (choisis.isNotEmpty()) BarreGestes(d) {
            Geste(Icones.Remettre, "Remettre à sa place", couleurs.lien) { val c = choisis.map { it.chemin }; portee.tenter(a) { withContext(Dispatchers.IO) { Fichiers.rangement(a).remettre(c) }; a.version++ } }
        }
        Feuille(d, vider, { vider = false }) { Question("Vider la corbeille ?", "Ce qu'elle contient sera supprimé pour de bon.", "Vider", { vider = false }, true) { portee.tenter(a) { withContext(Dispatchers.IO) { Fichiers.rangement(a).vider(true) }; a.version++ } } }
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = margesPage(92.dp, 84.dp)) {
            items(l.orEmpty(), { it.chemin }) { e -> LigneFichier(e, "tel", e in choisis, true) { choisis = if (e in choisis) choisis - e else choisis + e } }
        }
        if (l?.isEmpty() == true) Invitation(Icones.Poubelle, "La corbeille est vide", "Ce que tu supprimes dans Fichiers y reste trente jours.")
    }
}

// ---- Ce qui est en route vers l'autre appareil

/** Une goutte de verre qui se remplit à mesure que les fichiers arrivent. */
@Composable
fun BoxScope.BarreTransferts(d: Decor, l: List<Transfert>) {
    val t = l.firstOrNull() ?: return
    val a = LocalActivite.current
    val portee = rememberCoroutineScope()
    val part = animateFloatAsState(t.part, spring(1f, 60f), label = "part")
    Row(Modifier.align(Alignment.BottomCenter).arrivee(y = 200.dp).imePadding().navigationBarsPadding().padding(bottom = 80.dp, start = 20.dp, end = 20.dp).height(56.dp).verre(d, teinte = couleurs.fond.copy(alpha = .62f), flou = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        val lien = couleurs.lien
        val doux = couleurs.appui
        Canvas(Modifier.padding(start = 9.dp).size(38.dp).semantics { contentDescription = "${(t.part * 100).toInt()} %" }) {
            drawCircle(doux)
            val rond = Path().apply { addOval(Rect(center, size.minDimension / 2)) }
            clipPath(rond) { drawRect(lien, androidx.compose.ui.geometry.Offset(0f, size.height * (1 - part.value))) }
        }
        Column(Modifier.weight(1f, false).padding(horizontal = 12.dp)) {
            Texte(t.nom, style = Style.petit, graisse = FontWeight.SemiBold, lignes = 1)
            Texte("${if (t.vers == "pc") "Vers ton PC" else if (t.de == "pc") "Depuis ton PC" else t.vers}, ${poids(t.fait)}${if (t.total > 0) " sur ${poids(t.total)}" else ""}${if (l.size > 1) ", ${l.size - 1} après" else ""}", style = Style.mini, couleur = couleurs.doux, lignes = 1)
        }
        Icone(Icones.Croix, "Annuler", Modifier.touche { if (t.de == "web") Arrivages.annuler(a, t) else portee.tenter(a) { geste(a, "pc", "annuler", JSONObject().put("id", t.id)) } }.padding(16.dp), couleurs.doux, 20.dp)
    }
}
