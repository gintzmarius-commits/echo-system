package fr.echosystem

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.net.Uri
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/** Des fichiers en route d'un appareil à l'autre. C'est le PC qui les porte et qui dit où il en est. */
data class Transfert(val id: String, val de: String, val vers: String, val nom: String, val n: Int, val fait: Long, val total: Long, val fini: Boolean, val erreur: String, val chemin: String) {
    val part get() = if (total > 0) (fait.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** Ce que ce téléphone demande au PC : ses fichiers et ses photos, quand on l'a permis là-bas. */
object SurPC {
    private val numero = AtomicLong(System.currentTimeMillis())
    private val attentes = ConcurrentHashMap<Long, CompletableFuture<Any>>()
    val transferts = MutableStateFlow(emptyMap<String, Transfert>())

    /** Attend la réponse : à appeler hors de l'écran. */
    fun demander(ctx: Context, m: String, p: JSONObject = JSONObject(), secondes: Long = 40): Any {
        if (!EchoService.connecte) error("Ton PC n'est pas relié pour l'instant.")
        val n = numero.incrementAndGet()
        val f = CompletableFuture<Any>()
        attentes[n] = f
        try {
            (ctx.applicationContext as Echo).boite.annoncer("demande", JSONObject().put("n", n).put("m", m).put("p", p))
            return f.get(secondes, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            error("Ton PC n'a pas répondu à temps.")
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        } finally {
            attentes.remove(n)
        }
    }

    fun recevoir(p: JSONObject) {
        val f = attentes[p.getLong("n")] ?: return
        if (p.has("e")) f.completeExceptionally(IllegalStateException(p.getString("e"))) else f.complete(p.opt("r") ?: true)
    }

    /** La liaison vient de se couper : plus rien ne répondra. */
    fun couper() {
        attentes.values.forEach { it.completeExceptionally(IllegalStateException("La liaison avec ton PC s'est coupée.")) }
        transferts.update { l -> l.filterValues { it.de != "pc" && it.vers != "pc" } }
    }

    /** Copie d'un appareil à l'autre. Se termine quand tout est arrivé. */
    fun transferer(ctx: Context, de: String, chemins: List<String>, dossier: String = "") {
        demander(ctx, "transferer", JSONObject().put("de", de).put("vers", if (de == "pc") "tel" else "pc").put("chemins", JSONArray(chemins)).put("dossier", dossier), 6 * 3600)
    }

    fun avancer(ctx: Context, p: JSONObject) {
        val t = p.run { Transfert(getString("id"), getString("de"), getString("vers"), getString("nom"), getInt("n"), getLong("fait"), getLong("total"), getBoolean("fini"), optString("erreur"), optString("chemin")) }
        transferts.update { if (t.fini) it - t.id else it + (t.id to t) }
        if (!t.fini || t.vers != "tel" || t.erreur.isNotEmpty() || t.chemin.isEmpty()) return
        val f = File(t.chemin)
        if (f.exists()) arrive(ctx, f, if (t.n > 1) "${t.n} fichiers reçus" else f.name, "Arrivé de ton PC", t.n == 1 && !f.isDirectory)
    }

    /** Une goutte de verre annonce un fichier ; la toucher le montre dans Fichiers. */
    fun arrive(ctx: Context, f: File, nom: String, texte: String, seul: Boolean = true) {
        val image = (if (seul) runCatching { Fichiers.vignette(ctx, f, 256) }.getOrNull() else null) ?: ctx.packageManager.getActivityIcon(ComponentName(ctx, FichiersActivity::class.java)).toBitmap(144, 144)
        val ouvrir = Intent(ctx, FichiersActivity::class.java).setAction(FichiersActivity.MONTRER).putExtra("chemin", f.path).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        (ctx.applicationContext as Echo).boite.montrer(Annonce(0, nom, texte, null, image = image) { ctx.startActivity(ouvrir) })
    }

    /** Un fichier du PC, vu par Medias. */
    fun id(chemin: String) = Medias.PC + Uri.encode(chemin)
    fun chemin(id: String): String = Uri.decode(id.substring(Medias.PC.length))

    /** Un fichier du PC, apporté ici le temps de le regarder. */
    fun copie(ctx: Context, chemin: String): File {
        val d = File(ctx.cacheDir, "pc").apply { mkdirs() }
        d.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000) it.delete() }
        val e = Element.lire(demander(ctx, "infos", JSONObject().put("chemin", chemin)) as JSONObject)
        val f = File(d, Integer.toHexString(e.hashCode()) + "." + chemin.substringAfterLast('.', "bin").filter(Char::isLetterOrDigit).take(8))
        if (f.exists()) return f
        val neuf = File(f.path + "." + System.nanoTime())
        try {
            neuf.outputStream().use { o ->
                var de = 0L
                do {
                    val (b, taille) = morceau(ctx, chemin, de)
                    if (b.isEmpty() && de < taille) error("Ce fichier a changé pendant la lecture. Recommence.")
                    o.write(b)
                    de += b.size
                } while (de < taille)
            }
            if (!neuf.renameTo(f)) error("Il n'y a plus de place.")
        } finally { neuf.delete() }
        return f
    }

    fun morceau(ctx: Context, chemin: String, de: Long): Pair<ByteArray, Long> =
        (demander(ctx, "lire", JSONObject().put("chemin", chemin).put("de", de).put("n", if (EchoService.parBluetooth) 96 shl 10 else 512 shl 10)) as JSONObject).let { Base64.getDecoder().decode(it.optString("b")) to it.getLong("taille") }

    /** Une vidéo ou une musique du PC, lue au fur et à mesure. */
    class Flux(private val ctx: Context, private val chemin: String) : MediaDataSource() {
        private var debut = 0L
        private var ici = ByteArray(0)
        private var taille = -1L

        @Synchronized
        private fun charger(de: Long) { morceau(ctx, chemin, de).let { (b, t) -> ici = b; debut = de; taille = t } }

        @Synchronized
        override fun getSize(): Long { if (taille < 0) runCatching { charger(0) }.onFailure { throw IOException(it) }; return taille }

        @Synchronized
        override fun readAt(position: Long, b: ByteArray, o: Int, n: Int): Int {
            if (n == 0) return 0
            if (position >= getSize()) return -1
            if (position < debut || position >= debut + ici.size) runCatching { charger(position) }.onFailure { throw IOException(it) }
            val k = minOf(n.toLong(), debut + ici.size - position).toInt()
            if (k <= 0) return -1
            ici.copyInto(b, o, (position - debut).toInt(), (position - debut).toInt() + k)
            return k
        }

        override fun close() = Unit
    }

    fun vignette(ctx: Context, chemin: String, cote: Int): Bitmap {
        val b = Base64.getDecoder().decode((demander(ctx, "vignette", JSONObject().put("chemin", chemin).put("cote", cote)) as JSONObject).getString("b"))
        return android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size) ?: error("Pas de vignette.")
    }
}
