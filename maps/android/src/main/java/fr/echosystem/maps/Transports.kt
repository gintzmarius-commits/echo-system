package fr.echosystem.maps

import fr.echosystem.objets
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.abs
import kotlin.math.pow
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

enum class Vehicule(val nom: String) { BUS("Bus"), TRAM("Tram"), METRO("Métro"), TRAIN("Train"), BATEAU("Bateau") }

/** Une ligne, telle que son réseau la nomme. [fond] et [encre] : ses couleurs, s'il en a. */
data class Ligne(val nom: String, val vehicule: Vehicule, val fond: Int?, val encre: Int)

/** Un départ depuis un arrêt. [prevu] : l'heure de la fiche horaire. [direct] : [heure] vient du véhicule lui-même. */
data class Passage(val ligne: Ligne, val vers: String, val heure: Long, val prevu: Long, val direct: Boolean, val supprime: Boolean, val quai: String)

/** Un morceau de voyage, à pied si [ligne] est vide. [prevu] : l'heure de départ de la fiche horaire. [arrets] : le nombre d'arrêts jusqu'à la descente. */
class Troncon(
    val ligne: Ligne?, val vers: String, val de: String, val a: String, val depart: Long, val arrivee: Long, val prevu: Long, val direct: Boolean, val supprime: Boolean, val quai: String,
    val m: Double, val arrets: Int, val trace: List<Point>,
)

class Voyage(val depart: Long, val arrivee: Long, val troncons: List<Troncon>)

/** [suite] : de quoi demander les départs d'après. */
class Voyages(val liste: List<Voyage>, val suite: String)

/**
 * Bus, trams et trains. Transitous réunit les fiches horaires et le temps réel que publient les réseaux.
 * Il n'est ouvert qu'aux applis libres, gratuites et sans publicité, qui montrent un lien vers [SOURCES] : Echo-maps doit le rester.
 */
object Transports {
    private const val HORAIRES = "https://api.transitous.org"
    const val SOURCES = "https://transitous.org/sources/"

    private fun demander(chemin: String, vararg q: Pair<String, String>, refus: String = "Pas d'horaires pour cet endroit.") =
        Plan.demander(Request.Builder().url("${Plan.adresse(HORAIRES)}/api/$chemin".toHttpUrl().newBuilder().apply { for ((k, v) in q) addQueryParameter(k, v) }.build()), refus)
    private fun ici(p: Point) = "${Plan.nombre(p.lat)},${Plan.nombre(p.lon)}"

    fun estArret(l: Lieu) = l.type == ARRET || l.cle == "public_transport" || "${l.cle}:${l.valeur}" in ARRETS
    private val ARRETS = setOf("highway:bus_stop", "railway:station", "railway:halt", "railway:tram_stop", "railway:subway_entrance", "amenity:bus_station", "amenity:ferry_terminal")

    /** Les arrêts autour de cet endroit de la carte, du plus proche au plus loin de nous. */
    fun autour(la: Point, nous: Point?): List<Lieu> =
        lireArrets(JSONArray(demander("v1/reverse-geocode", "place" to ici(la), "type" to "STOP", "numResults" to "40"))).map { it.copy(loin = (nous ?: la).loin(it.point)) }.sortedBy { it.loin }

    /** Les prochains départs de cet arrêt. Trouvé par la carte, il n'a pas d'identifiant : on prend alors ce qui passe juste autour. */
    fun passages(l: Lieu): List<Passage> =
        lirePassages(JSONObject(demander("v6/stoptimes", *(if (l.type == ARRET) arrayOf("stopId" to l.valeur) else emptyArray()), "center" to ici(l.point), "radius" to if (l.type == ARRET) "50" else "150", "n" to "30", "language" to "fr")))

    fun voyages(de: Point, vers: Point, suite: String = ""): Voyages {
        val q = arrayOf("fromPlace" to ici(de), "toPlace" to ici(vers), "numItineraries" to "5", "maxItineraries" to "8", "language" to "fr") + if (suite.isEmpty()) emptyArray() else arrayOf("pageCursor" to suite)
        val r = JSONObject(demander("v6/plan", *q, refus = "Aucun trajet en transports entre ces deux endroits."))
        val v = lireVoyages(r)
        check(v.liste.isNotEmpty()) { if (r.optJSONArray("direct")?.length() == 0) "Aucun trajet en transports entre ces deux endroits." else "Pas de transports utiles pour ce trajet : c'est plus court à pied." }
        return v
    }

    // ---- Lire ses réponses

    /** [Lieu.type] des arrêts qu'il nous donne : [Lieu.valeur] est alors leur identifiant. */
    const val ARRET = "arret"
    private val VEHICULES = mapOf("TRAM" to Vehicule.TRAM, "FUNICULAR" to Vehicule.TRAM, "CABLE_CAR" to Vehicule.TRAM, "SUBWAY" to Vehicule.METRO, "METRO" to Vehicule.METRO, "FERRY" to Vehicule.BATEAU) +
        listOf("RAIL", "HIGHSPEED_RAIL", "LONG_DISTANCE", "NIGHT_RAIL", "REGIONAL_FAST_RAIL", "REGIONAL_RAIL", "SUBURBAN").associateWith { Vehicule.TRAIN }

    private fun JSONObject.texte(k: String) = if (isNull(k)) "" else optString(k).trim() // « null » s'écrirait sinon en toutes lettres
    private fun heure(s: String) = if (s.isEmpty()) 0 else OffsetDateTime.parse(s).toInstant().toEpochMilli()

    internal fun lireArrets(l: JSONArray): List<Lieu> {
        val vus = ArrayList<Lieu>()
        for (o in l.objets()) {
            val v = o.optJSONArray("modes")?.let { m -> List(m.length()) { VEHICULES[m.getString(it)] ?: Vehicule.BUS } }.orEmpty()
            val vehicule = v.maxOrNull() ?: Vehicule.BUS // une gare où passent aussi des bus reste une gare
            val x = Lieu(o.getString("name"), Point(o.getDouble("lon"), o.getDouble("lat")), when (vehicule) { Vehicule.TRAIN -> "Gare"; Vehicule.BATEAU -> "Embarcadère"; else -> "Arrêt de ${vehicule.nom.lowercase()}" }, "", "arret:${vehicule.name}", o.getString("id"), ARRET)
            if (vus.none { it.nom == x.nom && it.point.loin(x.point) < 200 }) vus += x // un arrêt a souvent deux poteaux, un par trottoir
        }
        return vus
    }

    internal fun lireLigne(o: JSONObject): Ligne {
        val fond = o.texte("routeColor").toIntOrNull(16)
        fun clarte(c: Int) = (.299 * (c shr 16 and 255) + .587 * (c shr 8 and 255) + .114 * (c and 255)) / 255
        val encre = o.texte("routeTextColor").toIntOrNull(16)?.takeIf { fond != null && abs(clarte(it) - clarte(fond)) > .35 } ?: if (fond != null && clarte(fond) > .6) 0 else 0xFFFFFF
        return Ligne(o.texte("displayName").ifEmpty { o.texte("routeShortName") }.ifEmpty { o.texte("routeLongName") }.ifEmpty { o.texte("agencyName") }, VEHICULES[o.texte("mode")] ?: Vehicule.BUS, fond, encre)
    }

    /** La SNCF écrit le numéro du train à la place de sa destination. */
    private fun vers(o: JSONObject) = o.texte("headsign").takeIf { it.any(Char::isLetter) } ?: o.optJSONObject("tripTo")?.texte("name").orEmpty()

    internal fun lirePassages(r: JSONObject): List<Passage> = r.getJSONArray("stopTimes").objets().mapNotNull { o ->
        val p = o.getJSONObject("place")
        val heure = heure(p.texte("departure"))
        val supprime = o.optBoolean("cancelled") || o.optBoolean("tripCancelled")
        if (heure == 0L || !supprime && o.texte("pickupDropoffType") == "NOT_ALLOWED") null // un terminus, ou un arrêt où l'on ne fait que descendre
        else Passage(lireLigne(o), vers(o), heure, heure(p.texte("scheduledDeparture")), o.optBoolean("realTime"), supprime, p.texte("track"))
    }

    internal fun lireVoyages(r: JSONObject) = Voyages(r.getJSONArray("itineraries").objets().map { i ->
        val l = i.getJSONArray("legs").objets()
        Voyage(heure(i.getString("startTime")), heure(i.getString("endTime")), l.map { o ->
            val (de, a) = o.getJSONObject("from") to o.getJSONObject("to")
            val g = o.getJSONObject("legGeometry")
            Troncon(
                if (o.texte("mode") == "WALK") null else lireLigne(o), vers(o), de.texte("name"), a.texte("name"), heure(o.getString("startTime")), heure(o.getString("endTime")), heure(o.getString("scheduledStartTime")),
                o.optBoolean("realTime"), o.optBoolean("cancelled"), de.texte("track"), o.optDouble("distance", 0.0), (o.optJSONArray("intermediateStops")?.length() ?: 0) + 1, Plan.derouler(g.getString("points"), 10.0.pow(g.getInt("precision"))),
            )
        })
    }.filter { v -> v.troncons.any { it.ligne != null } }, r.texte("nextPageCursor"))

    // ---- Les dire

    /** « 4 min » quand c'est bientôt, sinon null : l'heure suffit. */
    fun bientot(heure: Long, maintenant: Long = Instant.now().toEpochMilli()) = ((heure - maintenant) / 60_000).let { if (it < 1) "Maintenant" else if (it < 60) "$it min" else null }

    /** À l'heure, en retard, en avance. Vide quand on n'en sait pas plus que la fiche horaire. */
    fun ponctualite(heure: Long, prevu: Long, direct: Boolean, supprime: Boolean): String {
        val m = (heure - prevu) / 60_000
        return if (supprime) "Supprimé" else if (!direct) "" else if (m >= 1) "$m min de retard" else if (m <= -1) "${-m} min d'avance" else "À l'heure"
    }
}
