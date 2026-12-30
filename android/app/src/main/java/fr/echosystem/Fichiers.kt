package fr.echosystem

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.database.Cursor
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import android.webkit.MimeTypeMap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** Un fichier ou un dossier de ce téléphone, ou du PC. Mêmes champs que dans pc/fichiers.go. */
data class Element(
    val chemin: String, val nom: String, val dossier: Boolean = false, val taille: Long = 0, val date: Long = 0,
    val type: String = "", val album: String = "", val duree: Long = 0,
) {
    fun json(): JSONObject = JSONObject().put("chemin", chemin).put("nom", nom).put("dossier", dossier).put("taille", taille).put("date", date).put("type", type).put("album", album).put("duree", duree)

    companion object {
        fun lire(o: JSONObject) = o.run { Element(getString("chemin"), getString("nom"), optBoolean("dossier"), optLong("taille"), optLong("date"), optString("type"), optString("album"), optLong("duree")) }
    }
}

data class Lieu(val nom: String, val chemin: String, val genre: String) {
    fun json(): JSONObject = JSONObject().put("nom", nom).put("chemin", chemin).put("genre", genre)
}

/** Ce qu'il y a sur un appareil : ses dossiers importants et la place qui reste. */
class Racines(val nom: String, val lieux: List<Lieu>, val libre: Long, val total: Long) {
    fun json(): JSONObject = JSONObject().put("nom", nom).put("lieux", JSONArray(lieux.map(Lieu::json))).put("libre", libre).put("total", total)

    companion object {
        fun lire(o: JSONObject) = Racines(o.getString("nom"), o.getJSONArray("lieux").objets().map { Lieu(it.getString("nom"), it.getString("chemin"), it.getString("genre")) }, o.getLong("libre"), o.getLong("total"))
    }
}

private val INTERDITS = Regex("[<>:\"/\\\\|?*\\p{Cntrl}]")
private val ARRIVEE = Regex("[0-9a-f]{8,32}")

/** Android ne reconnaît pas tout, et rien pendant les essais sans téléphone. */
private val TYPES = mapOf(
    "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp", "heic" to "image/heic", "heif" to "image/heif", "avif" to "image/avif", "bmp" to "image/bmp",
    "mp4" to "video/mp4", "mkv" to "video/x-matroska", "webm" to "video/webm", "mov" to "video/quicktime", "3gp" to "video/3gpp", "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "opus" to "audio/ogg", "ogg" to "audio/ogg", "flac" to "audio/flac", "wav" to "audio/wav",
    "pdf" to "application/pdf", "txt" to "text/plain", "md" to "text/plain", "json" to "application/json", "apk" to "application/vnd.android.package-archive", "zip" to "application/zip",
)

fun typeDe(nom: String): String = nom.substringAfterLast('.', "").lowercase().let { TYPES[it] ?: runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }.getOrNull() } ?: "application/octet-stream"

fun decrire(f: File): Element = f.isDirectory.let { d -> Element(f.path, f.name, d, if (d) 0 else f.length(), f.lastModified(), if (d) "" else typeDe(f.name)) }

/**
 * Les gestes sur des fichiers, dans ces [racines] et nulle part ailleurs : le PC peut les demander aussi.
 * Ce qu'on supprime va trente jours dans une corbeille, à la racine : « .echo-corbeille/1767100000000.2/DCIM/Camera/photo.jpg » était dans un dossier de profondeur 2.
 * [change] : les fichiers qui viennent de bouger, pour que la galerie d'Android les suive.
 */
class Rangement(racines: List<File>, private val change: (List<File>) -> Unit = {}) {
    val racines = racines.map { it.canonicalFile }

    fun racineDe(f: File): File = racines.firstOrNull { f.path == it.path || f.path.startsWith(it.path + "/") } ?: error("Ce dossier n'est pas accessible.")

    /** Le vrai fichier derrière ce chemin, une fois les « .. » et les liens suivis. */
    fun fichier(chemin: String): File = File(chemin).canonicalFile.also { racineDe(it) }

    private fun mobile(chemin: String): File = fichier(chemin).also { f ->
        if (!f.exists()) error("Il n'existe plus à cet endroit.")
        if (f in racines || f.parentFile in racines && f.name in SYSTEME) error("Ce dossier fait partie d'Android : il doit rester à sa place.")
    }

    fun nomSur(nom: String): String = nom.trim().replace(INTERDITS, "_").trimEnd('.', ' ').also { if (it.isEmpty() || it.toByteArray().size > 240) error("Ce nom n'est pas possible. Choisis-en un autre.") }

    /** « photo (2).jpg » si « photo.jpg » est déjà pris. */
    fun libre(dossier: File, nom: String): File {
        val f = File(dossier, nom)
        val ext = nom.substringAfterLast('.', "").let { if (it.isEmpty() || it.length + 1 == nom.length) "" else ".$it" }
        return if (!f.exists()) f else generateSequence(2) { it + 1 }.map { File(dossier, "${nom.removeSuffix(ext)} ($it)$ext") }.first { !it.exists() }
    }

    fun lister(chemin: String): List<Element> = (fichier(chemin).listFiles() ?: error("Android garde ce dossier pour lui.")).filterNot { it.name.startsWith(".") }.map(::decrire)

    fun creer(dossier: String, nom: String): Element = libre(fichier(dossier), nomSur(nom)).let { if (!it.mkdir()) error("Android n'a pas voulu créer ce dossier ici."); decrire(it) }

    fun renommer(chemin: String, nom: String): String {
        val f = mobile(chemin)
        val vers = File(f.parentFile, nomSur(nom))
        if (vers.exists() && !vers.name.equals(f.name, true)) error("Ce nom est déjà pris dans ce dossier.")
        bouger(f, vers)
        return vers.path
    }

    private fun contenu(f: File) = f.walk().take(3000).filter { it.isFile }.toList()

    private fun bouger(f: File, vers: File) {
        val avant = contenu(f)
        if (!f.renameTo(vers)) { // vers la carte mémoire, déplacer c'est copier puis supprimer
            copier(f, vers)
            if (!f.deleteRecursively()) error("Copié, mais Android n'a pas voulu supprimer l'original.")
        }
        change(avant + contenu(vers))
    }

    private fun copier(f: File, vers: File) {
        val complet = f.copyRecursively(vers) { _, e -> vers.deleteRecursively(); throw e }
        if (!complet) error("La copie n'est pas allée au bout.")
        f.walk().filter { it.isFile }.forEach { File(vers, it.relativeTo(f).path.ifEmpty { "." }).canonicalFile.setLastModified(it.lastModified()) }
    }

    fun deplacer(chemins: List<String>, dossier: String, garder: Boolean) {
        val d = fichier(dossier)
        for (c in chemins) {
            val f = if (garder) fichier(c) else mobile(c)
            if (d == f || d.path.startsWith(f.path + "/")) error("Un dossier ne peut pas aller dans lui-même.")
            if (!garder && f.parentFile == d) continue
            val vers = libre(d, f.name)
            if (garder) { copier(f, vers); change(contenu(vers)) } else bouger(f, vers)
        }
    }

    // ---- La corbeille

    fun jeter(chemins: List<String>, maintenant: Long = System.currentTimeMillis()) {
        var t = maintenant
        for ((parent, l) in chemins.map(::mobile).groupBy { it.parentFile!! }) {
            val racine = racineDe(parent)
            val rel = parent.relativeTo(racine).path
            val corbeille = File(racine, CORBEILLE)
            while (corbeille.list()?.any { it.startsWith("$t.") } == true) t++
            val d = File(corbeille, "$t.${if (rel.isEmpty()) 0 else rel.count { it == '/' } + 1}").let { if (rel.isEmpty()) it else File(it, rel) }
            if (!d.mkdirs()) error("Android n'a pas voulu préparer la corbeille.")
            File(corbeille, ".nomedia").createNewFile()
            for (f in l) bouger(f, File(d, f.name))
            t++
        }
    }

    /** Ce qu'il y a dans la corbeille, du plus récent au plus ancien. La date est celle de la suppression. */
    fun jetes(): List<Element> = racines.flatMap { r -> File(r, CORBEILLE).listFiles()?.toList() ?: emptyList() }.filter { it.isDirectory }.flatMap { lot ->
        val t = lot.name.substringBefore('.').toLongOrNull() ?: return@flatMap emptyList()
        var l = listOf(lot)
        repeat(lot.name.substringAfter('.').toIntOrNull() ?: 0) { l = l.flatMap { it.listFiles()?.toList() ?: emptyList() } }
        l.flatMap { it.listFiles()?.toList() ?: emptyList() }.map { decrire(it).copy(date = t) }
    }.sortedByDescending { it.date }

    fun remettre(chemins: List<String>) = chemins.forEach { c ->
        val f = fichier(c)
        val racine = racineDe(f)
        val rel = f.relativeTo(File(racine, CORBEILLE)).path
        check(!rel.startsWith("..") && rel.count { it == '/' } > 0) { "Ce fichier n'est pas dans la corbeille." }
        val place = File(racine, rel.substringAfter('/'))
        place.parentFile!!.mkdirs()
        bouger(f, libre(place.parentFile!!, place.name))
        var vide = f.parentFile!!
        while (vide.name != CORBEILLE && vide.list()?.isEmpty() == true) { vide.delete(); vide = vide.parentFile!! }
    }

    /** Supprime pour de bon ce qui y est depuis plus de trente jours, ou tout. */
    fun vider(tout: Boolean, maintenant: Long = System.currentTimeMillis()) = racines.forEach { r ->
        File(r, CORBEILLE).listFiles()?.forEach { if (it.isDirectory && (tout || (it.name.substringBefore('.').toLongOrNull() ?: 0) < maintenant - 30L * 86_400_000)) it.deleteRecursively() }
    }

    // ---- Lire et écrire par morceaux

    fun lire(chemin: String, de: Long, n: Int): JSONObject {
        val f = fichier(chemin)
        if (f.isDirectory) error("C'est un dossier.")
        if (!f.exists()) error("Il n'existe plus à cet endroit.")
        val b = RandomAccessFile(f, "r").use { r ->
            val b = ByteArray((f.length() - de).coerceIn(0, n.coerceIn(0, 4 shl 20).toLong()).toInt())
            r.seek(de)
            r.readFully(b)
            b
        }
        return JSONObject().put("b", Base64.getEncoder().encodeToString(b)).put("taille", f.length()).put("date", f.lastModified()).put("type", typeDe(f.name))
    }

    /** Un fichier arrive en plusieurs fois, sous un nom provisoire. Il ne prend le sien qu'une fois entier : on renvoie alors son chemin. */
    fun ecrire(dossier: String, nom: String, id: String, de: Long, b: ByteArray, fin: Boolean, date: Long): String {
        check(ARRIVEE.matches(id) && de >= 0) { "morceau invalide" }
        val d = fichier(dossier)
        val sur = nomSur(nom)
        val provisoire = File(d, ".$id.echo")
        if (de > 0 && !provisoire.exists()) error("L'arrivée de ce fichier a été interrompue. Recommence.")
        runCatching { RandomAccessFile(provisoire, "rw").use { if (de == 0L) it.setLength(0); it.seek(de); it.write(b) } }.onFailure { provisoire.delete(); throw IllegalStateException(if (d.usableSpace < b.size) "Il n'y a plus de place." else "Android n'a pas voulu écrire dans ce dossier.") }
        if (!fin) return ""
        val f = libre(d, sur)
        if (!provisoire.renameTo(f)) { provisoire.delete(); error("Android n'a pas voulu écrire dans ce dossier.") }
        if (date > 0) f.setLastModified(date)
        change(listOf(f))
        return f.path
    }

    companion object {
        const val CORBEILLE = ".echo-corbeille"
        private val SYSTEME = setOf("Android", "DCIM", "Download", "Pictures", "Movies", "Music", "Documents")
    }
}

/** Les fichiers et les photos de ce téléphone. */
object Fichiers {
    private val ECRITURE = arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    /** Pour la Galerie seule. L'accès à tous les fichiers la comprend. */
    val PHOTOS = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    /** Ce qu'Android demande avec une simple question. Depuis Android 11, l'accès aux fichiers se donne dans les réglages : [reglages]. */
    val DEMANDE = if (Build.VERSION.SDK_INT >= 30) null else ECRITURE

    fun permis(ctx: Context) = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else ctx.permis(*ECRITURE)
    fun photosPermises(ctx: Context) = permis(ctx) || ctx.permis(*PHOTOS)
    fun reglages(ctx: Context) = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", ctx.packageName, null))

    @Volatile private var rangement: Rangement? = null
    private fun volumes(ctx: Context): List<File> =
        if (Build.VERSION.SDK_INT >= 30) ctx.getSystemService(StorageManager::class.java).storageVolumes.filter { it.state == Environment.MEDIA_MOUNTED }.mapNotNull { it.directory }
        else ctx.getExternalFilesDirs(null).filterNotNull().map { File(it.path.substringBefore("/Android/")) }

    fun rangement(ctx: Context): Rangement {
        val v = volumes(ctx)
        return rangement?.takeIf { r -> r.racines == v.map { it.canonicalFile } } ?: Rangement(v) { l ->
            MediaScannerConnection.scanFile(ctx.applicationContext, l.map { it.path }.toTypedArray(), null, null)
            oublier()
        }.also { rangement = it }
    }

    fun racines(ctx: Context): Racines {
        val r = rangement(ctx)
        r.vider(false)
        val m = r.racines.first()
        val lieux = r.racines.mapIndexed { i, f -> if (i == 0) Lieu("Mémoire du téléphone", f.path, "telephone") else Lieu("Carte mémoire", f.path, "carte") } +
            listOf(Lieu("Photos", "DCIM", "images"), Lieu("Images", "Pictures", "images"), Lieu("Téléchargements", "Download", "telechargements"), Lieu("Documents", "Documents", "documents"), Lieu("Musique", "Music", "musique"), Lieu("Vidéos", "Movies", "videos"))
                .map { it.copy(chemin = File(m, it.chemin).path) }.filter { File(it.chemin).isDirectory || it.genre == "telechargements" && File(it.chemin).mkdirs() }
        return Racines(Settings.Global.getString(ctx.contentResolver, "device_name") ?: Build.MODEL, lieux, m.usableSpace, m.totalSpace)
    }

    // ---- Ce qu'Android a déjà rangé : les photos, les vidéos, et le nom de tous les fichiers

    private val COLONNES = arrayOf("_id", "_data", "_size", "date_modified", "mime_type", "media_type", "datetaken", "duration")
    private val TABLE: Uri = MediaStore.Files.getContentUri("external")

    private fun <T> tous(ctx: Context, ou: String?, f: (Cursor) -> T?): List<T> {
        val l = ArrayList<T>()
        ctx.contentResolver.query(TABLE, COLONNES, ou, null, null)?.use { while (it.moveToNext()) f(it)?.let(l::add) }
        return l
    }

    private fun element(c: Cursor): Element? {
        val chemin = c.getString(1) ?: return null
        if ("/." in chemin) return null
        val nom = chemin.substringAfterLast('/')
        // une photo reçue garde la date où elle a été prise, sauf si l'appareil n'en a pas mis
        val prise = if (c.getInt(5) in intArrayOf(IMAGE, VIDEO)) c.getLong(6) else 0
        return Element(chemin, nom, false, c.getLong(2), if (prise > 0) prise else c.getLong(3) * 1000, c.getString(4) ?: typeDe(nom), chemin.substringBeforeLast('/').substringAfterLast('/'), c.getLong(7))
    }

    @Volatile private var photos: List<Element>? = null
    private val adresses = HashMap<String, Uri>()
    private var observe = false
    fun oublier() { photos = null }

    /** Toutes les photos et les vidéos, de la plus récente à la plus ancienne. */
    @Synchronized
    fun galerie(ctx: Context): List<Element> {
        photos?.let { return it }
        if (!photosPermises(ctx)) error("Ouvre Galerie sur le téléphone et autorise les photos.")
        if (!observe) {
            observe = true
            ctx.contentResolver.registerContentObserver(MediaStore.AUTHORITY_URI, true, object : ContentObserver(null) { override fun onChange(selfChange: Boolean) = oublier() })
        }
        val ids = HashMap<String, Uri>()
        val l = tous(ctx, "media_type IN ($IMAGE, $VIDEO)") { c ->
            element(c)?.also { ids[it.chemin] = ContentUris.withAppendedId(if (c.getInt(5) == VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }
        }.sortedByDescending { it.date }
        synchronized(adresses) { adresses.clear(); adresses.putAll(ids) }
        photos = l
        return l
    }

    /** L'adresse d'une photo de la galerie, pour demander à Android de la mettre à la corbeille quand on n'a pas accès à tous les fichiers. */
    fun adresse(chemin: String): Uri? = synchronized(adresses) { adresses[chemin] }

    fun chercher(ctx: Context, racine: String, q: String): List<Element> {
        val r = rangement(ctx).fichier(racine).path
        val mot = sansAccent(q.trim()).lowercase()
        if (mot.isEmpty()) return emptyList()
        return tous(ctx, null) { c -> element(c)?.takeIf { it.chemin.startsWith("$r/") && mot in sansAccent(it.nom).lowercase() } }
            .sortedByDescending { it.date }.take(300).map { if (File(it.chemin).isDirectory) it.copy(dossier = true, type = "") else it }
    }

    /** Les derniers fichiers arrivés ou modifiés. */
    fun recents(ctx: Context, n: Int): List<Element> = tous(ctx, "date_modified > ${System.currentTimeMillis() / 1000 - 60 * 86_400}") { c -> if (c.getLong(2) > 0) element(c)?.copy(date = c.getLong(3) * 1000) else null }
        .sortedByDescending { it.date }.asSequence().filter { "/Android/" !in it.chemin && File(it.chemin).isFile }.take(n).toList()

    /** Une image réduite d'une photo, d'une vidéo, d'une musique ou d'un PDF. */
    fun vignette(ctx: Context, f: File, cote: Int): Bitmap {
        val type = typeDe(f.name)
        val id = Uri.fromFile(f).toString()
        if (Build.VERSION.SDK_INT >= 29) {
            val t = Size(cote, cote)
            val b = adresse(f.path)?.let { runCatching { ctx.contentResolver.loadThumbnail(it, t, null) }.getOrNull() } ?: when {
                type.startsWith("video/") -> ThumbnailUtils.createVideoThumbnail(f, t, null)
                type.startsWith("audio/") -> ThumbnailUtils.createAudioThumbnail(f, t, null)
                else -> null
            }
            // celle qu'un appareil met dans ses photos est parfois minuscule
            if (b != null && (maxOf(b.width, b.height) > cote * .7 || !type.startsWith("image/"))) return b
        }
        return Medias.lire(ctx, if (type == "application/pdf") "$id#0" else id, cote.coerceAtLeast(Medias.VIGNETTE + 1)) ?: error("Pas de vignette.")
    }

    /** Un geste demandé par le PC, ou par nos pages. Les mêmes noms et les mêmes réponses que pc/fichiers.go. */
    fun faire(ctx: Context, m: String, p: JSONObject): Any {
        val photo = m in setOf("galerie", "vignette", "lire", "infos")
        if (!(if (photo) photosPermises(ctx) else permis(ctx))) error("Ouvre Fichiers sur le téléphone et autorise l'accès.")
        val r = rangement(ctx)
        fun chemins() = p.getJSONArray("chemins").let { a -> List(a.length()) { a.getString(it) } }
        return when (m) {
            "racines" -> racines(ctx).json()
            "infos" -> r.fichier(p.getString("chemin")).let { if (!it.exists()) error("Il n'existe plus à cet endroit."); decrire(it).json() }
            "lister" -> JSONArray(r.lister(p.getString("chemin")).map(Element::json))
            "chercher" -> JSONArray(chercher(ctx, p.getString("chemin"), p.optString("q")).map(Element::json))
            "galerie" -> galerie(ctx).let { l -> val de = p.optInt("de").coerceIn(0, l.size); JSONArray(l.subList(de, minOf(l.size, de + p.optInt("n").coerceIn(1, 2000))).map(Element::json)) }
            "vignette" -> {
                val o = ByteArrayOutputStream()
                vignette(ctx, r.fichier(p.getString("chemin")), p.optInt("cote", 256).coerceIn(32, 1024)).let { (if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it).compress(Bitmap.CompressFormat.JPEG, 82, o) }
                JSONObject().put("b", Base64.getEncoder().encodeToString(o.toByteArray())).put("type", "image/jpeg")
            }
            "lire" -> r.lire(p.getString("chemin"), p.optLong("de"), p.optInt("n"))
            "ecrire" -> r.ecrire(p.getString("dossier"), p.getString("nom"), p.getString("id"), p.optLong("de"), Base64.getDecoder().decode(p.optString("b")), p.optBoolean("fin"), p.optLong("date"))
            "creer" -> r.creer(p.getString("dossier"), p.getString("nom")).json()
            "renommer" -> r.renommer(p.getString("chemin"), p.getString("nom"))
            "deplacer" -> { r.deplacer(chemins(), p.getString("dossier"), p.optBoolean("garder")); true }
            "supprimer" -> { r.jeter(chemins()); true }
            else -> error("Mets à jour Echo-system sur le téléphone.")
        }
    }

    private const val IMAGE = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
    private const val VIDEO = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
}
