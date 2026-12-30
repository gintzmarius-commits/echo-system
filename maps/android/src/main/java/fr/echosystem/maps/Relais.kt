package fr.echosystem.maps

import fr.echosystem.objets
import fr.echosystem.sansAccent
import java.util.concurrent.CompletableFuture
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

/**
 * Où déposer ou retirer un colis. Trois sources, demandées ensemble : la liste officielle de La Poste, celle de Mondial Relay,
 * et OpenStreetMap pour tous les autres réseaux (Amazon, Vinted Go, Pickup, Relais Colis…), qui ne publient pas la leur.
 */
object Relais {
    private const val POSTE = "https://data.laposte.fr"
    private const val MONDIAL = "https://api-global-points.easypack24.net" // InPost, la maison mère
    private const val RAYON = 15_000

    fun autour(la: Point, nous: Point?): List<Lieu> {
        val r = listOf(::poste, ::mondial, ::autres).map { f -> CompletableFuture.supplyAsync { runCatching { f(la) } } }.map { it.get() }
        if (r.all { it.isFailure }) r[0].getOrThrow()
        return reunir(r[0].getOrDefault(emptyList()), r[1].getOrDefault(emptyList()), r[2].getOrDefault(emptyList())).map { it.copy(loin = (nous ?: la).loin(it.point)) }.sortedBy { it.loin }.take(100)
    }

    /** Les listes officielles d'abord. Un point d'OpenStreetMap ne s'y ajoute que s'il n'y est pas déjà. */
    internal fun reunir(poste: List<Lieu>, mondial: List<Lieu>, autres: List<Lieu>): List<Lieu> {
        val l = ArrayList(poste + mondial)
        for (x in autres) {
            val r = x.genre.substringBefore(',')
            if (r == "Mondial Relay" && mondial.isNotEmpty() || r == "La Poste" && poste.isNotEmpty()) continue
            if (l.none { it.genre.substringBefore(',') == r && it.point.loin(x.point) < 40 }) l += x
        }
        return l
    }

    private fun url(service: String, chemin: String, q: HttpUrl.Builder.() -> Unit) = Request.Builder().url("${Plan.adresse(service)}/$chemin".toHttpUrl().newBuilder().apply(q).build())

    private fun poste(la: Point) = lirePoste(JSONObject(Plan.demander(url(POSTE, "data-fair/api/v1/datasets/laposte-poincont2/lines") {
        addQueryParameter("size", "60")
        addQueryParameter("geo_distance", "${Plan.nombre(la.lon)},${Plan.nombre(la.lat)},${RAYON}m") // déjà rangés du plus proche au plus loin
    })))

    private fun mondial(la: Point): List<Lieu> {
        val (ville, code, pays) = Plan.commune(la)
        // Ce service laisse passer sans rien dire un filtre qu'il ne connaît pas : on ne le croit que si ses points sont vraiment près d'ici.
        val filtres = listOf(
            mapOf("relative_point" to "${Plan.nombre(la.lat)},${Plan.nombre(la.lon)}", "max_distance" to "$RAYON"),
            mapOf("relative_post_code" to code, "max_distance" to "$RAYON"),
            mapOf("city" to sansAccent(ville).uppercase()),
        )
        for (f in filtres) {
            if (f.values.any { it.isEmpty() }) continue
            val l = runCatching { lireMondial(JSONObject(Plan.demander(url(MONDIAL, "v1/points") {
                addQueryParameter("country", pays.ifEmpty { "FR" })
                for ((k, v) in f) addQueryParameter(k, v)
                addQueryParameter("status", "Operating")
                addQueryParameter("per_page", "100")
                addQueryParameter("fields", "name,type,location,location_description_1,location_247,opening_hours,operating_hours_extended,address,address_details")
            }))) }.getOrDefault(emptyList()).filter { it.point.loin(la) < RAYON }
            if (l.isNotEmpty()) return l
        }
        return emptyList()
    }

    private fun autres(la: Point): List<Lieu> {
        val ici = "(around:8000,${Plan.nombre(la.lat)},${Plan.nombre(la.lon)})"
        return lireAutres(Plan.overpass("[out:json][timeout:15];(nwr$ici[amenity=parcel_locker];nwr$ici[post_office=post_partner];nwr$ici[\"post_office:parcel_pickup\"];nwr$ici[parcel_pickup][parcel_pickup!=no];);out center tags 600;"))
    }

    // ---- Lire leurs réponses

    private fun JSONObject.texte(k: String) = if (isNull(k)) "" else optString(k).trim()
    private val PETITS = setOf("de", "du", "des", "la", "le", "les", "et", "à", "a", "au", "aux", "en", "sur", "sous", "d", "l")

    /** « TABAC DU PORT » devient « Tabac du Port ». Ce qui est déjà écrit normalement ne change pas. */
    internal fun propre(s: String) = if (s.any(Char::isLowerCase)) s else Regex("\\p{L}+").replace(s.lowercase()) { m -> if (m.range.first > 0 && m.value in PETITS) m.value else m.value.replaceFirstChar(Char::uppercase) }

    internal fun lirePoste(r: JSONObject) = r.getJSONArray("results").objets().mapNotNull { o ->
        val p = Point(o.optDouble("longitude"), o.optDouble("latitude"))
        if (p.lon.isNaN() || p.lat.isNaN()) return@mapNotNull null
        val sorte = o.texte("caracteristique_du_site").lowercase()
        val genre = when { "bureau" in sorte -> "La Poste, bureau"; sorte == "agence postale ou relais poste" || "relais" in sorte || "partenaire" in sorte -> "La Poste, relais"; "agence" in sorte -> "La Poste, agence"; else -> "La Poste" }
        Lieu(propre(o.texte("libelle_du_site")).ifEmpty { "La Poste" }, p, genre, listOf(propre(o.texte("adresse")), "${o.texte("code_postal")} ${propre(o.texte("localite"))}".trim()).filter { it.isNotEmpty() }.joinToString(", "), "colis")
    }

    internal fun lireMondial(r: JSONObject) = r.getJSONArray("items").objets().mapNotNull { o ->
        val p = o.optJSONObject("location")?.let { Point(it.optDouble("longitude"), it.optDouble("latitude")) }
        if (p == null || p.lon.isNaN() || p.lat.isNaN()) return@mapNotNull null
        val casier = o.optJSONArray("type")?.toString().orEmpty().contains("locker")
        val a = o.optJSONObject("address_details") ?: JSONObject()
        val rue = o.optJSONObject("address")?.texte("line1").orEmpty()
        val h = o.optJSONObject("operating_hours_extended")?.optJSONObject("customer")
        Lieu(
            propre(o.texte("location_description_1")).ifEmpty { if (casier) "Casier ${o.texte("name")}" else propre(rue) }, p, "Mondial Relay, ${if (casier) "casier" else "commerce"}",
            listOf(propre(rue), "${a.texte("post_code")} ${propre(a.texte("city"))}".trim()).filter { it.isNotEmpty() }.joinToString(", "), "colis",
            horaires = if (o.optBoolean("location_247") || o.texte("opening_hours") == "24/7" && h == null) "Ouvert jour et nuit" else h?.let(::semaine).orEmpty(),
        )
    }

    internal fun lireAutres(r: JSONObject) = r.getJSONArray("elements").objets().mapNotNull { o ->
        val t = o.optJSONObject("tags") ?: return@mapNotNull null
        val c = o.optJSONObject("center") ?: o
        val casier = t.texte("amenity") == "parcel_locker"
        val marque = listOf(if (casier) "brand" else "post_office:brand", "post_office:brand", "network", "operator").firstNotNullOfOrNull { k -> t.texte(k).substringBefore(';').takeIf { it.isNotEmpty() } }.orEmpty()
        val reseau = when { Regex("mondial|inpost", RegexOption.IGNORE_CASE).containsMatchIn(marque) -> "Mondial Relay"; else -> marque }
        val sorte = if (casier) "Casier à colis" else "Point relais"
        val rue = "${t.texte("addr:housenumber")} ${t.texte("addr:street")}".trim()
        val ville = "${t.texte("addr:postcode")} ${t.texte("addr:city")}".trim()
        Lieu(
            t.texte("name").ifEmpty { reseau.ifEmpty { sorte } }, Point(c.getDouble("lon"), c.getDouble("lat")), if (reseau.isEmpty()) sorte else "$reseau, ${sorte.replaceFirstChar(Char::lowercase)}", listOf(rue, ville).filter { it.isNotEmpty() }.joinToString(", "),
            "colis", "", o.texte("type").take(1).uppercase(), o.optLong("id"),
        )
    }

    private val JOURS = listOf("monday" to "lun.", "tuesday" to "mar.", "wednesday" to "mer.", "thursday" to "jeu.", "friday" to "ven.", "saturday" to "sam.", "sunday" to "dim.")

    /** Les jours qui se suivent avec les mêmes heures sont réunis : « lun. à ven. 08:00 à 19:00 ». */
    internal fun semaine(o: JSONObject): String {
        fun h(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        val l = JOURS.map { (cle, nom) -> nom to o.optJSONArray(cle)?.objets().orEmpty().joinToString(", ") { "${h(it.getInt("start"))} à ${h(it.getInt("end"))}" }.ifEmpty { "fermé" } }
        if (l.all { it.second == "fermé" }) return ""
        val suites = ArrayList<Triple<String, String, String>>() // premier jour, dernier jour, heures
        for ((jour, heures) in l) if (suites.lastOrNull()?.third == heures) suites[suites.lastIndex] = suites.last().copy(second = jour) else suites += Triple(jour, jour, heures)
        return suites.joinToString("\n") { (a, b, heures) -> (if (a == b) a else "$a à $b") + " $heures" }
    }
}
