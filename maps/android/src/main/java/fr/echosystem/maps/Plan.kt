package fr.echosystem.maps

import android.content.Context
import fr.echosystem.objets
import java.io.IOException
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Un endroit sur la Terre. */
data class Point(val lon: Double, val lat: Double) {
    /** En mètres, à plat : juste assez pour des distances de quelques kilomètres. */
    fun loin(p: Point) = hypot((lon - p.lon) * cos(Math.toRadians(lat)), lat - p.lat) * 111_195
}

/** Ce qu'on trouve sur la carte. [horaires] : ceux que sa source donne déjà, prêts à lire. [cle] et [valeur] : son genre dans OpenStreetMap. [type] et [id] : de quoi demander sa fiche. [cadre] : ouest, sud, est, nord d'une ville ou d'une rue. */
data class Lieu(val nom: String, val point: Point, val genre: String, val adresse: String = "", val cle: String = "", val valeur: String = "", val type: String = "", val id: Long = 0, val cadre: List<Double>? = null, val loin: Double? = null, val horaires: String = "")

/** Une manœuvre. [rang] : son point sur le tracé. [m] et [s] : la distance et la durée jusqu'à la suivante. */
data class Etape(val type: Int, val dit: String, val rang: Int, val m: Double, val s: Double)

class Trajet(val ligne: List<Point>, val etapes: List<Etape>) {
    val s = etapes.sumOf { it.s }
    /** À combien de mètres du départ est chaque point du tracé. */
    internal val cumul = DoubleArray(ligne.size).also { for (i in 1 until ligne.size) it[i] = it[i - 1] + ligne[i - 1].loin(ligne[i]) }
    val m get() = cumul.last()
}

enum class Mode(val cout: String, val nom: String) { VOITURE("auto", "En voiture"), TRANSPORTS("", "En transports"), VELO("bicycle", "À vélo"), PIED("pedestrian", "À pied") }

/**
 * La recherche, les itinéraires et les fiches des lieux d'Echo-maps. Tout vient de services libres, sans compte ni clé, comme sur le PC (maps/pc/carte.go).
 * Seuls le texte cherché et les deux bouts d'un trajet leur sont envoyés.
 */
object Plan {
    private const val LIEUX = "https://geocode.versatiles.org" // Photon. Au plus 5 demandes par seconde
    private const val TRAJETS = "https://valhalla1.openstreetmap.de" // Valhalla, tenu par FOSSGIS. Au plus une par seconde
    private const val FICHES = "https://overpass-api.de"
    const val CARREAUX = "https://tiles.versatiles.org"

    /** Les essais automatiques remplacent tous ces services par scripts/faux_carte.py. */
    @Volatile var simule: String? = null
    fun adresse(service: String) = simule?.takeIf { BuildConfig.ESSAI } ?: service

    private val client by lazy { OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build() }
    private lateinit var genres: JSONObject
    private var dernier = 0L

    /** [refus] : ce que veut dire « demande incorrecte » pour ce service. */
    internal fun demander(r: Request.Builder, refus: String = "Ce service de carte n'a pas compris la demande."): String = try {
        client.newCall(r.header("User-Agent", "Echo-maps/${BuildConfig.VERSION_NAME} (+https://github.com/gintzmarius-commits/echo-system)").build()).execute().use {
            when (it.code) {
                200 -> it.body!!.string()
                429 -> error("Trop de demandes d'affilée. Attends quelques secondes, puis réessaie.")
                400, 422 -> error(refus)
                else -> error("Ce service de carte est en panne pour l'instant. Réessaie plus tard.")
            }
        }
    } catch (e: IOException) {
        error("Pas de réponse. Vérifie ta connexion à Internet.")
    }

    private fun lieux(ctx: Context, chemin: String, autour: Point, plus: HttpUrl.Builder.() -> Unit): List<Lieu> {
        if (!::genres.isInitialized) genres = JSONObject(ctx.assets.open("carte/types.json").use { it.readBytes().decodeToString() })
        val u = "${adresse(LIEUX)}/$chemin".toHttpUrl().newBuilder().addQueryParameter("lang", "fr").addQueryParameter("lat", nombre(autour.lat)).addQueryParameter("lon", nombre(autour.lon)).apply(plus).build()
        return JSONObject(demander(Request.Builder().url(u))).getJSONArray("features").objets().map { lire(it) { c, v -> genres.optString("$c:$v").ifEmpty { genres.optString(c, "Lieu") } } }
    }

    fun chercher(ctx: Context, texte: String, autour: Point, zoom: Double) =
        lieux(ctx, "api", autour) { addQueryParameter("q", texte); addQueryParameter("limit", "8"); addQueryParameter("zoom", "${zoom.toInt().coerceIn(5, 17)}") }

    /** Les lieux de ce genre à moins de 15 km de cet endroit de la carte, du plus proche au plus loin de nous. */
    fun autour(ctx: Context, tag: String, la: Point, nous: Point?) =
        lieux(ctx, "reverse", la) { addQueryParameter("osm_tag", tag); addQueryParameter("limit", "20"); addQueryParameter("radius", "15") }.map { it.copy(loin = (nous ?: la).loin(it.point)) }.sortedBy { it.loin }

    /** Ce qu'il y a à cet endroit précis. */
    fun ici(ctx: Context, p: Point): Lieu {
        val l = lieux(ctx, "reverse", p) { addQueryParameter("limit", "1") }.firstOrNull()
        return if (l != null && l.point.loin(p) < 60) l.copy(point = p, cadre = null) else Lieu("Point sur la carte", p, "%.5f, %.5f".format(Locale.US, p.lat, p.lon), if (l == null) "" else "Près de ${l.nom}")
    }

    @Synchronized fun trajet(de: Point, vers: Point, mode: Mode): Trajet {
        Thread.sleep((dernier + 1000 - System.currentTimeMillis()).coerceIn(0, 1000))
        val bout = { p: Point -> JSONObject().put("lat", p.lat).put("lon", p.lon) }
        val q = JSONObject().put("locations", JSONArray().put(bout(de)).put(bout(vers))).put("costing", mode.cout).put("language", "fr-FR").put("units", "kilometers")
        try {
            return lireTrajet(JSONObject(demander(Request.Builder().url("${adresse(TRAJETS)}/route").post("$q".toRequestBody("application/json".toMediaType())), "Aucun chemin trouvé entre ces deux endroits.")))
        } finally { dernier = System.currentTimeMillis() }
    }

    /** Ses horaires, son numéro et son site, si quelqu'un les a notés dans OpenStreetMap. */
    fun fiche(l: Lieu): Map<String, String> {
        val type = mapOf("N" to "node", "W" to "way", "R" to "relation")[l.type] ?: return emptyMap()
        val t = overpass("[out:json][timeout:15];$type(${l.id});out tags;").optJSONArray("elements")?.optJSONObject(0)?.optJSONObject("tags") ?: return emptyMap()
        return t.keys().asSequence().associateWith { t.getString(it) }
    }

    internal fun overpass(q: String) = JSONObject(demander(Request.Builder().url("${adresse(FICHES)}/api/interpreter").post(FormBody.Builder().add("data", q).build())))

    /** La ville et le code postal de cet endroit, et son pays. */
    internal fun commune(p: Point): Triple<String, String, String> {
        val u = "${adresse(LIEUX)}/reverse".toHttpUrl().newBuilder().addQueryParameter("lat", nombre(p.lat)).addQueryParameter("lon", nombre(p.lon)).addQueryParameter("limit", "1").build()
        val o = JSONObject(demander(Request.Builder().url(u))).getJSONArray("features").optJSONObject(0)?.getJSONObject("properties") ?: JSONObject()
        return Triple(o.optString("city"), o.optString("postcode"), o.optString("countrycode"))
    }

    internal fun nombre(d: Double) = "%.6f".format(Locale.US, d)

    // ---- Lire leurs réponses

    internal fun lire(f: JSONObject, genre: (String, String) -> String): Lieu {
        val p = f.getJSONObject("properties")
        val c = f.getJSONObject("geometry").getJSONArray("coordinates")
        val cle = p.optString("osm_key")
        val rue = listOf(p.optString("housenumber"), p.optString("street")).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { if (cle == "highway") "" else p.optString("locality") }
        val ville = listOf(p.optString("postcode"), p.optString("city")).filter { it.isNotEmpty() }.joinToString(" ")
        val nom = p.optString("name").ifEmpty { rue.ifEmpty { ville.ifEmpty { "Lieu sans nom" } } }
        val pays = if (p.optString("countrycode") == "FR") "" else p.optString("country")
        return Lieu(
            nom, Point(c.getDouble(0), c.getDouble(1)), if (p.optString("name").isEmpty()) "Adresse" else genre(cle, p.optString("osm_value")),
            listOf(rue, ville, pays).filter { it.isNotEmpty() && it != nom }.joinToString(", "), cle, p.optString("osm_value"), p.optString("osm_type"), p.optLong("osm_id"),
            p.optJSONArray("extent")?.let { e -> listOf(e.getDouble(0), e.getDouble(3), e.getDouble(2), e.getDouble(1)) },
        )
    }

    internal fun lireTrajet(r: JSONObject): Trajet {
        val l = r.getJSONObject("trip").getJSONArray("legs").getJSONObject(0)
        return Trajet(derouler(l.getString("shape")).also { check(it.size > 1) { "Tu y es déjà." } }, l.getJSONArray("maneuvers").objets().map { Etape(it.getInt("type"), it.getString("instruction"), it.getInt("begin_shape_index"), it.getDouble("length") * 1000, it.getDouble("time")) })
    }

    /** Un tracé de Valhalla ou de Transitous : des différences, à six décimales. */
    internal fun derouler(s: String, precision: Double = 1e6): List<Point> = buildList {
        val yx = intArrayOf(0, 0)
        var i = 0
        var k = 0
        while (i < s.length) {
            var v = 0
            var pas = 0
            do { val c = s[i++].code - 63; v = v or ((c and 31) shl pas); pas += 5 } while (c >= 32)
            yx[k] += if (v and 1 != 0) (v shr 1).inv() else v shr 1
            if (k == 1) add(Point(yx[1] / precision, yx[0] / precision))
            k = 1 - k
        }
    }

    /** Ce qu'une autre appli demande de montrer : un point avec ou sans nom, sinon un texte à chercher, près de ce point s'il y en a un. */
    data class Demande(val point: Point?, val nom: String, val cherche: String = "")

    /** « geo:43.4,3.7?q=… » */
    fun geo(u: String): Demande {
        val corps = u.substringAfter(':')
        fun point(s: String) = Regex("^\\s*(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)").find(s)?.let { Point(it.groupValues[2].toDouble(), it.groupValues[1].toDouble()) }?.takeIf { abs(it.lat) < 86 && abs(it.lon) <= 180 && (it.lat != 0.0 || it.lon != 0.0) }
        val q = runCatching { URLDecoder.decode(corps.substringAfter("q=", "").substringBefore('&'), "UTF-8") }.getOrDefault("").trim()
        val p = point(q) ?: return Demande(point(corps), "", q)
        return Demande(p, q.substringAfter('(', "").substringBeforeLast(')').trim())
    }

    // ---- Les dire

    fun distance(m: Double) = if (m < 950) "${maxOf(10, (m / 10).roundToInt() * 10)} m" else if (m < 9950) "%.1f km".format(Locale.FRANCE, m / 1000) else "${(m / 1000).roundToInt()} km"
    fun duree(s: Double) = maxOf(1, (s / 60).roundToInt()).let { if (it < 60) "$it min" else "${it / 60} h ${"%02d".format(it % 60)}" }

    private val JOURS = mapOf("Mo" to "lun.", "Tu" to "mar.", "We" to "mer.", "Th" to "jeu.", "Fr" to "ven.", "Sa" to "sam.", "Su" to "dim.", "PH" to "jours fériés", "SH" to "vacances scolaires")

    /** « Mo-Fr 08:00-19:00; Su off » devient « lun. à ven. 08:00 à 19:00 », puis « dim. fermé ». */
    fun horaires(h: String) = if (h == "24/7") "Ouvert jour et nuit" else h.replace(Regex("\\b(Mo|Tu|We|Th|Fr|Sa|Su|PH|SH)\\b")) { JOURS.getValue(it.value) }
        .replace(Regex("\\b(off|closed)\\b"), "fermé").replace(Regex("([.\\d])\\s*-\\s*(?=[a-z\\d])"), "$1 à ").replace(Regex("\\s*;\\s*"), "\n").replace(Regex(",(?=\\S)"), ", ")
}

/**
 * Où on en est d'un trajet, position après position : la prochaine manœuvre, ce qu'il reste, et ce qu'il faut dire à voix haute.
 */
class Suivi(val trajet: Trajet, private val mode: Mode) {
    /** [ici] : la position ramenée sur le tracé. [cap] : la direction de la route à cet endroit, en degrés. [etape] : la prochaine manœuvre, à [dans] mètres. */
    class Etat(val ici: Point, val cap: Double, val etape: Etape, val dans: Double, val reste: Double, val duree: Double, val ecart: Double, val arrive: Boolean, val dire: String?)

    private var rang = 0 // le morceau du tracé où l'on est
    private var ecarts = 0
    private val dits = HashSet<Pair<Int, Boolean>>()
    /** On a quitté le chemin : il faut en demander un autre. */
    val perdu get() = ecarts >= 3

    // d'abord une annonce de loin, puis l'ordre lui-même
    private val loin = when (mode) { Mode.VOITURE -> 400.0; Mode.VELO -> 150.0; else -> 60.0 }
    private val pres = when (mode) { Mode.VOITURE -> 70.0; Mode.VELO -> 35.0; else -> 18.0 }

    /** [vitesse] : en mètres par seconde. Sur une autoroute, il faut prévenir de plus loin. */
    fun avancer(p: Point, precision: Double, vitesse: Double = 0.0): Etat {
        val loin = maxOf(loin, vitesse * 30)
        val pres = maxOf(pres, vitesse * 6)
        val l = trajet.ligne
        var mieux = Double.MAX_VALUE
        var ici = l[0]
        var r = 0
        var t = 0.0
        // On regarde devant soi ; plus loin seulement si on n'est plus sur le chemin.
        fun chercher(de: Int, a: Int) {
            for (i in de until minOf(a, l.size - 1)) {
                val k = cos(Math.toRadians(p.lat))
                val (ax, ay) = l[i].lon * k to l[i].lat
                val (dx, dy) = l[i + 1].lon * k - ax to l[i + 1].lat - ay
                val n = dx * dx + dy * dy
                val u = if (n == 0.0) 0.0 else (((p.lon * k - ax) * dx + (p.lat - ay) * dy) / n).coerceIn(0.0, 1.0)
                val q = Point((ax + u * dx) / k, ay + u * dy)
                val d = q.loin(p)
                if (d < mieux - .5) { mieux = d; ici = q; r = i; t = u }
            }
        }
        chercher(maxOf(0, rang - 3), rang + 60)
        if (mieux > 60) chercher(0, l.size)
        rang = r
        val fait = trajet.cumul[r] + t * (trajet.cumul[r + 1] - trajet.cumul[r])
        val reste = trajet.m - fait
        val i = trajet.etapes.indexOfFirst { trajet.cumul[it.rang] > fait + 1 }.let { if (it < 0) trajet.etapes.lastIndex else it }
        val e = trajet.etapes[i]
        val dans = trajet.cumul[e.rang] - fait
        val avant = trajet.etapes.getOrNull(i - 1)
        val duree = trajet.etapes.drop(i).sumOf { it.s } + if (avant == null || avant.m <= 0) 0.0 else avant.s * (dans / avant.m).coerceIn(0.0, 1.0)
        ecarts = if (mieux > maxOf(35.0, precision * 1.5)) ecarts + 1 else 0
        val arrive = reste < 25 && mieux < 60
        val dire = when {
            arrive -> e.dit.takeIf { dits.add(trajet.etapes.lastIndex to true) }
            i == trajet.etapes.lastIndex -> "Dans ${dit(dans)}, tu seras arrivé.".takeIf { dans <= loin && dans > pres && dits.add(i to false) }
            dans <= pres -> e.dit.takeIf { dits.add(i to true) }
            dans <= loin && dans > pres * 2 && i to true !in dits -> "Dans ${dit(dans)}, ${e.dit.replaceFirstChar(Char::lowercase)}".takeIf { dits.add(i to false) }
            else -> null
        }
        val (a, b) = l[r] to l[r + 1]
        return Etat(ici, Math.toDegrees(kotlin.math.atan2((b.lon - a.lon) * cos(Math.toRadians(a.lat)), b.lat - a.lat)).let { (it + 360) % 360 }, e, dans, reste, duree, mieux, arrive, dire)
    }

    private fun dit(m: Double) = if (m >= 975) "%.1f".format(Locale.FRANCE, m / 1000).removeSuffix(",0") + " kilomètre" else (if (m < 100) (m / 10).roundToInt() * 10 else (m / 50).roundToInt() * 50).let { "$it mètres" }
}
