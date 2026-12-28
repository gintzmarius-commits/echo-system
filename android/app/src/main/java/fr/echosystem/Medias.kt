package fr.echosystem

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/** Une pièce prête à partir avec un message. */
class Joint(val nom: String, val type: String, val octets: ByteArray)

/**
 * Photos et pièces jointes. Un identifiant commence par sa provenance :
 * c = photo d'un contact, C = la même en grand (suivies du numéro de la photo, qui change avec elle), p = pièce d'un MMS, n = photo reçue en RCS, sinon l'adresse d'un fichier choisi sur le téléphone.
 */
object Medias {
    /** Côté auquel les photos des conversations sont lues. La visionneuse part de cette image. */
    const val COTE = 1000
    /** Taille des photos dans la liste des conversations, en dp. */
    const val VISAGE = 54

    private val images = object : LruCache<String, Bitmap>(64 shl 20) {
        override fun sizeOf(cle: String, b: Bitmap) = b.allocationByteCount
    }
    private val absentes: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val tailles = ConcurrentHashMap<String, Pair<Int, Int>>()

    private val INTERNE = Regex("[cCpn](\\d+)(\\.\\d+)?")
    /** Vrai pour nos identifiants, faux pour l'adresse d'un fichier. */
    fun interne(id: String) = INTERNE.matches(id)

    private fun flux(ctx: Context, id: String): InputStream? {
        val n = INTERNE.matchEntire(id)?.groupValues?.get(1)?.toLong() ?: return ctx.contentResolver.openInputStream(Uri.parse(id))
        return when (id[0]) {
            'c' -> Repertoire.flux(ctx, n, false)
            'C' -> Repertoire.flux(ctx, n, true)
            'n' -> note(ctx, n).inputStream()
            else -> ctx.contentResolver.openInputStream(Uri.parse("content://mms/part/$n"))
        }
    }

    /** Les photos des conversations du haut de la liste, lues d'avance : la première image affichée est complète. */
    fun visages(ctx: Context, l: List<Fil>) {
        val cote = Math.round(VISAGE * ctx.resources.displayMetrics.density)
        for (f in l.take(12)) f.photo?.let { lire(ctx, it, cote) }
    }

    private fun note(ctx: Context, id: Long) = File(File(ctx.filesDir, "notes").apply { mkdirs() }, "$id")
    fun ranger(ctx: Context, note: Long, b: ByteArray) = note(ctx, note).writeBytes(b)

    fun octets(ctx: Context, id: String): ByteArray = (flux(ctx, id) ?: error("Pièce jointe illisible.")).use { it.readBytes() }

    fun type(ctx: Context, id: String): String = when {
        interne(id) && id[0] == 'p' -> ctx.contentResolver.query(Uri.parse("content://mms/part/${id.drop(1).toLong()}"), arrayOf("ct"), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        id.startsWith("content:") -> ctx.contentResolver.getType(Uri.parse(id))
        else -> "image/jpeg"
    } ?: "application/octet-stream"

    fun enMemoire(id: String, cote: Int): Bitmap? = images["$id@$cote"]

    /** Lit une image, réduite à peu près à la taille affichée. null si elle manque ou n'est pas lisible. */
    fun lire(ctx: Context, id: String, cote: Int): Bitmap? {
        enMemoire(id, cote)?.let { return it }
        if (id in absentes) return null
        return runCatching { decoder(octets(ctx, id), cote) }.getOrNull()?.also { images.put("$id@$cote", it) } ?: run { absentes += id; null }
    }

    private fun decoder(b: ByteArray, cote: Int, logiciel: Boolean = false): Bitmap =
        if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(b))) { d, info, _ ->
            val k = maxOf(info.size.width, info.size.height).toFloat() / cote
            if (k > 1) d.setTargetSize(maxOf(1, (info.size.width / k).toInt()), maxOf(1, (info.size.height / k).toInt()))
            if (logiciel) d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        } else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(b, 0, b.size, o)
            BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(o.outWidth, o.outHeight) / cote) }) ?: error("Image illisible.")
        }

    /** Largeur et hauteur de l'image une fois dans le bon sens, sans la décoder. */
    fun taille(ctx: Context, id: String): Pair<Int, Int> = tailles[id] ?: run {
        runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            flux(ctx, id)!!.use { BitmapFactory.decodeStream(it, null, o) }
            val tourne = o.outMimeType == "image/jpeg" && flux(ctx, id)!!.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } >= 5
            if (tourne) o.outHeight to o.outWidth else o.outWidth to o.outHeight
        }.getOrNull()?.takeIf { it.first > 0 }?.also { tailles[id] = it } ?: (0 to 0) // pas encore écrite : on réessaiera
    }

    /** Une photo de contact : carrée, 720 points au plus. */
    fun portrait(ctx: Context, uri: Uri): ByteArray {
        val b = decoder(octets(ctx, "$uri"), 1440, true)
        val c = minOf(b.width, b.height)
        val cote = c.coerceIn(128, 720) // plus petite, Android ne la rangerait pas dans un fichier à part
        val carre = Bitmap.createScaledBitmap(Bitmap.createBitmap(b, (b.width - c) / 2, (b.height - c) / 2, c, c), cote, cote, true)
        return ByteArrayOutputStream().also { carre.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    /**
     * Prépare des pièces pour un MMS. Les photos sont réduites jusqu'à tenir ensemble dans la limite de l'opérateur ;
     * au passage elles perdent la position GPS qu'un appareil photo y inscrit.
     */
    fun preparer(ctx: Context, ids: List<String>, limite: Int): List<Joint> {
        val pieces = ids.map { id ->
            val type = type(ctx, id)
            // une vidéo de 200 Mo ne doit même pas être lue
            if (poids(ctx, id) > if (type.startsWith("image/")) 60 shl 20 else limite) trop(limite)
            Joint(nom(ctx, id), type, octets(ctx, id))
        }
        return reduire(pieces, limite)
    }

    private fun trop(limite: Int): Nothing = error("Trop lourd pour un MMS : ton opérateur accepte ${limite / 1024} Ko en tout.")

    private fun poids(ctx: Context, id: String): Long = runCatching { ctx.contentResolver.openAssetFileDescriptor(Uri.parse(id), "r")!!.use { it.length } }.getOrDefault(-1)

    fun reduire(pieces: List<Joint>, limite: Int): List<Joint> {
        fun photo(p: Joint) = p.type.startsWith("image/") && p.type != "image/gif"
        val fixe = pieces.filterNot(::photo).sumOf { it.octets.size }
        val n = pieces.count(::photo)
        val part = if (n > 0) (limite - fixe) / n else 0
        if (fixe > limite || n > 0 && part < 20_000) trop(limite)
        val noms = HashSet<String>()
        return pieces.mapIndexed { i, p ->
            if (!photo(p)) return@mapIndexed Joint(nomSur(p.nom, p.type).let { if (noms.add(it)) it else "${i + 1}-$it" }, p.type, p.octets)
            var cote = 1920
            var q = 88
            var o: ByteArray
            do {
                o = jpeg(p.octets, cote, q)
                if (q > 60) q -= 10 else cote = cote * 3 / 4
            } while (o.size > part)
            Joint("photo${i + 1}.jpg", "image/jpeg", o)
        }
    }

    private fun jpeg(b: ByteArray, cote: Int, q: Int): ByteArray {
        val i = runCatching { decoder(b, cote, true) }.getOrElse { error("Cette image n'est pas lisible.") }
        return ByteArrayOutputStream().also { i.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
    }

    /** Type et contenu d'une pièce pour le PC. Une photo énorme est réduite : la liaison coupe au-delà de 16 Mo. */
    fun pourPC(ctx: Context, id: String): Pair<String, ByteArray> {
        val type = type(ctx, id)
        val b = octets(ctx, id)
        return when {
            b.size < 8 shl 20 -> type to b
            type.startsWith("image/") -> "image/jpeg" to jpeg(b, 3000, 90)
            else -> error("Trop lourd pour passer sur le PC.")
        }
    }

    fun nom(ctx: Context, id: String): String =
        (if (!id.startsWith("content:")) null else runCatching {
            ctx.contentResolver.query(Uri.parse(id), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()) ?: Uri.parse(id).lastPathSegment ?: "fichier"

    /** Un nom reçu d'ailleurs ne doit pas pouvoir désigner un autre dossier. */
    fun nomSur(nom: String, type: String): String {
        val n = sansAccent(nom).replace(Regex("[^A-Za-z0-9._-]+"), "_").trimStart('.').takeLast(60)
        if (n.contains('.')) return n
        val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "bin"
        return "${n.ifEmpty { "fichier" }}.$ext"
    }

    /** Un fichier neuf que d'autres applis pourront lire (appareil photo, partage…). */
    fun fichier(ctx: Context, nom: String): Pair<File, Uri> {
        val d = File(ctx.cacheDir, "echange").apply { mkdirs() }
        d.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000) it.deleteRecursively() }
        val f = File(File(d, "${System.nanoTime()}").apply { mkdirs() }, nom)
        return f to FileProvider.getUriForFile(ctx, "${ctx.packageName}.fichiers", f)
    }

    private fun copie(ctx: Context, p: Piece): Uri {
        val (f, uri) = fichier(ctx, nomSur(p.nom.ifEmpty { p.id }, p.type))
        f.writeBytes(octets(ctx, p.id))
        return uri
    }

    fun partager(ctx: Context, p: Piece): Intent {
        val uri = copie(ctx, p)
        return Intent.createChooser(Intent(Intent.ACTION_SEND).setType(p.type).putExtra(Intent.EXTRA_STREAM, uri).apply {
            clipData = android.content.ClipData.newRawUri(null, uri)
        }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
    }

    fun ouvrir(ctx: Context, p: Piece): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(copie(ctx, p), p.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** Range la pièce dans la galerie ou les téléchargements. */
    @androidx.annotation.RequiresApi(29)
    fun enregistrer(ctx: Context, p: Piece) {
        val r = ctx.contentResolver
        val (table, dossier) = when {
            p.image -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
            p.type.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
            else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
        }
        val uri = r.insert(table, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, nomSur(p.nom.ifEmpty { "photo-${p.id}" }, p.type))
            put(MediaStore.MediaColumns.MIME_TYPE, p.type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dossier/Messages")
        }) ?: error("La galerie n'accepte pas ce fichier.")
        (r.openOutputStream(uri) ?: error("La galerie est inaccessible.")).use { it.write(octets(ctx, p.id)) }
    }
}
