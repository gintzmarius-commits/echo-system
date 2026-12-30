package fr.echosystem

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Une page du web : un favori, une page déjà vue, ou un onglet ouvert. [icone] : une petite image en « data: ». */
data class PageWeb(val url: String, val titre: String = "", val icone: String = "", val date: Long = 0, val n: Int = 0, val ote: Boolean = false) {
    val hote get() = hoteDe(url)
    val nom get() = titre.ifBlank { hote }
    fun json(): JSONObject = JSONObject().put("url", url).put("titre", titre).put("icone", icone).put("date", date).put("n", n).put("ote", ote)

    companion object {
        fun lire(o: JSONObject) = o.run { PageWeb(getString("url"), optString("titre").take(200), optString("icone").takeIf { it.startsWith("data:image/") && it.length < 60_000 } ?: "", optLong("date"), optInt("n"), optBoolean("ote")) }
    }
}

fun hoteDe(url: String): String = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.") ?: url.substringAfter("://", "").substringBefore('/').substringBefore('?').removePrefix("www.")

/** Du web, et rien d'autre : ce qui vient de l'autre appareil ne doit pas pouvoir ouvrir un fichier ou lancer une appli. */
fun pageSure(url: String): Boolean = url.length < 8000 && (url.startsWith("https://") || url.startsWith("http://")) && hoteDe(url).isNotEmpty()

private val ADRESSE = Regex("[^\\s/?#@]+\\.[a-z\\u00a1-\\uffff]{2,}(:\\d+)?([/?#]\\S*)?", RegexOption.IGNORE_CASE)
private val LOCALE = Regex("(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?(/\\S*)?", RegexOption.IGNORE_CASE)
val MOTEURS = linkedMapOf("google" to ("Google" to "https://www.google.com/search?q="), "qwant" to ("Qwant" to "https://www.qwant.com/?q="), "duckduckgo" to ("DuckDuckGo" to "https://duckduckgo.com/?q="), "bing" to ("Bing" to "https://www.bing.com/search?q="))

/** Ce qu'on a tapé, s'il ressemble à une adresse. Mêmes règles que pc/ui/navigateur.js. */
fun versAdresse(s: String): String? = s.trim().let {
    when {
        Regex("https?://\\S+", RegexOption.IGNORE_CASE).matches(it) -> it
        LOCALE.matches(it) -> "http://$it"
        ADRESSE.matches(it) -> "https://$it"
        else -> null
    }
}

private val GOOGLE = Regex("https?://(www\\.)?google\\.[a-z]{2,3}(\\.[a-z]{2})?/search\\?(.*&)?q=([^&#]+).*", RegexOption.IGNORE_CASE)
/** Les mots cherchés, sur une page de résultats de Google : notre barre les montre, la page n'a pas besoin de la sienne. */
fun motsDe(url: String): String? = GOOGLE.matchEntire(url)?.let { runCatching { java.net.URLDecoder.decode(it.groupValues[4], "UTF-8") }.getOrNull() }?.trim()?.ifEmpty { null }

/**
 * Ce que Navigateur retient, dans ce [fichier]. Les favoris sont les mêmes sur le téléphone et sur le PC ; l'historique reste ici ;
 * et chacun montre à l'autre les onglets qu'il a ouverts. Le pendant de pc/navigation.go.
 */
class Carnet(private val fichier: File?, private val partager: () -> Unit = {}) {
    val favoris = MutableStateFlow(emptyList<PageWeb>()) // ceux qu'on a retirés compris
    /** Les onglets ouverts sur le PC. */
    val lointains = MutableStateFlow(emptyList<PageWeb>())
    @Volatile var onglets = emptyList<PageWeb>()
        private set
    @Volatile var moteur = "google"
        private set
    private val visites = ArrayList<PageWeb>()
    private val plumes = Executors.newSingleThreadScheduledExecutor()
    private var attend: ScheduledFuture<*>? = null

    init {
        runCatching {
            JSONObject(fichier!!.readText()).run {
                favoris.value = getJSONArray("favoris").objets().map(PageWeb::lire)
                visites += getJSONArray("visites").objets().map(PageWeb::lire)
                onglets = getJSONArray("onglets").objets().map(PageWeb::lire)
                moteur = optString("moteur", "google")
            }
        }
    }

    @Synchronized
    private fun sauver() {
        attend?.cancel(false)
        attend = plumes.schedule({ ecrire() }, 1500, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    fun ecrire() {
        val f = fichier ?: return
        val o = JSONObject().put("favoris", tableau(favoris.value)).put("visites", tableau(visites)).put("onglets", tableau(onglets)).put("moteur", moteur)
        runCatching { File(f.path + ".neuf").let { it.writeText(o.toString()); it.renameTo(f) } }
    }

    private fun tableau(l: List<PageWeb>) = JSONArray(l.map(PageWeb::json))

    /** Pour chaque adresse, le changement le plus récent l'emporte. */
    @Synchronized
    fun fusionner(l: List<PageWeb>): Boolean {
        val avant = favoris.value
        val r = LinkedHashMap<String, PageWeb>()
        avant.forEach { r[it.url] = it }
        for (f in l) if (pageSure(f.url) && f.date < System.currentTimeMillis() + 3_600_000) r[f.url].let { a -> if (a == null || f.date > a.date) r[f.url] = if (f.icone.isEmpty() && a != null) f.copy(icone = a.icone) else f }
        favoris.value = r.values.toList()
        return (favoris.value != avant).also { if (it) sauver() }
    }

    fun favori(url: String) = favoris.value.any { it.url == url && !it.ote }
    fun aimer(p: PageWeb, oui: Boolean) { if (pageSure(p.url) && fusionner(listOf(p.copy(date = System.currentTimeMillis(), ote = !oui)))) partager() }

    @Synchronized
    fun visiter(url: String, titre: String) {
        if (!pageSure(url)) return
        val n = visites.indexOfFirst { it.url == url }.let { if (it < 0) 1 else visites.removeAt(it).n + 1 }
        visites += PageWeb(url, titre.take(200), date = System.currentTimeMillis(), n = n)
        while (visites.size > 4000) visites.removeAt(0)
        sauver()
    }

    /** Les pages déjà vues qui ressemblent à ce qu'on tape, celles où on va souvent d'abord. Sans rien : les dernières. */
    @Synchronized
    fun proposer(q: String, n: Int): List<PageWeb> {
        val mots = sansAccent(q).lowercase().split(' ').filter { it.isNotEmpty() }
        return visites.mapIndexedNotNull { i, v ->
            var k = i.toFloat() / visites.size
            if (mots.isNotEmpty()) {
                val tout = sansAccent("${v.titre} ${v.url}").lowercase()
                if (mots.any { it !in tout }) return@mapIndexedNotNull null
                k += minOf(v.n, 20) / 5f + if (v.hote.startsWith(mots[0])) 4 else 0
                if (v.url.substringAfter("://").substringAfter('/', "").isEmpty()) k += 1
            }
            v to k
        }.sortedByDescending { it.second }.take(n).map { it.first }
    }

    @Synchronized
    fun oublier(url: String? = null) { if (url == null) visites.clear() else visites.removeAll { it.url == url }; sauver() }

    fun chercherAvec(m: String) { moteur = m; sauver() }

    /** L'adresse où aller pour ce qu'on a tapé. */
    fun aller(s: String): String = versAdresse(s) ?: ((MOTEURS[moteur] ?: MOTEURS.getValue("google")).second + java.net.URLEncoder.encode(s.trim(), "UTF-8"))

    fun ouverts(l: List<PageWeb>) {
        val sures = l.filter { pageSure(it.url) }
        val change = sures.map { it.url to it.titre } != onglets.map { it.url to it.titre }
        onglets = sures
        sauver()
        if (change) partager()
    }

    /** Ce que le PC doit savoir. Nos onglets partent sans leur image. */
    fun json(avecFavoris: Boolean = true): JSONObject = JSONObject().put("onglets", tableau(onglets.map { PageWeb(it.url, it.titre) })).apply { if (avecFavoris) put("favoris", tableau(favoris.value)) }

    /** Ce que dit le PC. Renvoie la page qu'il demande d'ouvrir, s'il y en a une. */
    fun recevoir(p: JSONObject): PageWeb? {
        p.optJSONArray("favoris")?.let { fusionner(it.objets().map(PageWeb::lire)) }
        p.optJSONArray("onglets")?.let { a -> lointains.value = a.objets().map(PageWeb::lire).filter { pageSure(it.url) }.take(200) }
        return p.optJSONObject("ouvrir")?.let(PageWeb::lire)?.takeIf { pageSure(it.url) }
    }

    companion object {
        fun ouvrir(c: Context, url: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(url), c, NavigateurActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
