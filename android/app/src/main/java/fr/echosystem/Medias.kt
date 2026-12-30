package fr.echosystem

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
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
 * c = photo d'un contact, C = la même en grand (suivies du numéro de la photo, qui change avec elle), p = pièce d'un MMS, n = pièce reçue en RCS, f = fond d'écran d'une conversation, « pc: » puis un chemin = un fichier du PC, sinon l'adresse d'un fichier de ce téléphone. « p12#3 » : la quatrième page de ce PDF.
 */
object Medias {
    /** Côté auquel les photos des conversations sont lues. La visionneuse part de cette image. */
    const val COTE = 1000
    /** Celui d'un fond d'écran de conversation. */
    const val ECRAN = 2400
    /** Jusqu'à ce côté, un fichier se montre par la vignette qu'Android en garde déjà. */
    const val VIGNETTE = 512
    /** Taille des photos dans la liste des conversations, en dp. */
    const val VISAGE = 54

    private val images = object : LruCache<String, Bitmap>(64 shl 20) {
        override fun sizeOf(cle: String, b: Bitmap) = b.allocationByteCount
    }
    private val absentes: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val tailles = ConcurrentHashMap<String, Pair<Int, Int>>()

    const val PC = "pc:"
    private val INTERNE = Regex("[cCpnf](\\d+)(\\.\\d+)?")
    /** Vrai pour nos identifiants, faux pour l'adresse d'un fichier. */
    fun interne(id: String) = INTERNE.matches(id)

    private fun flux(ctx: Context, id: String): InputStream? {
        if (id.startsWith(PC)) return SurPC.copie(ctx, SurPC.chemin(id)).inputStream()
        val n = INTERNE.matchEntire(id)?.groupValues?.get(1)?.toLong() ?: return ctx.contentResolver.openInputStream(Uri.parse(id))
        return when (id[0]) {
            'c' -> Repertoire.flux(ctx, n, false)
            'C' -> Repertoire.flux(ctx, n, true)
            'n' -> note(ctx, n).inputStream()
            'f' -> papier(ctx, n).inputStream()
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
    fun oublier(ctx: Context, note: Long) { note(ctx, note).delete() }

    private fun papier(ctx: Context, n: Long) = File(File(ctx.filesDir, "fonds").apply { mkdirs() }, "$n")
    /** Garde cette photo comme fond d'écran, réduite à la taille d'un écran. Renvoie son identifiant, qui finit par .1 si elle est sombre et .0 sinon. */
    fun rangerFond(ctx: Context, b: ByteArray): String {
        val n = System.currentTimeMillis()
        papier(ctx, n).writeBytes(jpeg(b, ECRAN, 88))
        val i = decoder(b, 24, true)
        val p = IntArray(i.width * i.height).also { i.getPixels(it, 0, i.width, 0, 0, i.width, i.height) }
        return "f$n." + if (p.sumOf { android.graphics.Color.luminance(it).toDouble() } / p.size < .3) 1 else 0
    }
    fun oublierFond(ctx: Context, id: String) { papier(ctx, id.drop(1).substringBefore('.').toLong()).delete() }

    /** Où lire cette pièce quand on ne veut pas la charger d'un bloc. */
    fun adresse(ctx: Context, id: String): Uri {
        val n = INTERNE.matchEntire(id)?.groupValues?.get(1)?.toLong() ?: return Uri.parse(id)
        return if (id[0] == 'n') Uri.fromFile(note(ctx, n)) else Uri.parse("content://mms/part/$n")
    }

    fun octets(ctx: Context, id: String): ByteArray = (flux(ctx, id) ?: error("Pièce jointe illisible.")).use { it.readBytes() }

    fun type(ctx: Context, id: String): String = when {
        interne(id) && id[0] == 'p' -> ctx.contentResolver.query(Uri.parse("content://mms/part/${id.drop(1).toLong()}"), arrayOf("ct"), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        interne(id) && id[0] == 'n' -> (ctx.applicationContext as Echo).boite.notes.type(id.drop(1).toLong())
        id.startsWith("content:") -> ctx.contentResolver.getType(Uri.parse(id))
        id.startsWith("file:") || id.startsWith(PC) -> typeDe(id.substringAfterLast('/'))
        else -> "image/jpeg"
    } ?: "application/octet-stream"

    fun enMemoire(id: String, cote: Int): Bitmap? = images["$id@$cote"]

    /** Lit une image, réduite à peu près à la taille affichée. null si elle manque ou n'est pas lisible. */
    fun lire(ctx: Context, id: String, cote: Int): Bitmap? {
        enMemoire(id, cote)?.let { return it }
        if (id in absentes) return null
        if (id.startsWith(PC) && cote <= COTE) return runCatching { SurPC.vignette(ctx, SurPC.chemin(id), cote) }.getOrNull()?.also { images.put("$id@$cote", it) } // sinon il reviendra peut-être avec la liaison
        return runCatching { if (id.startsWith("file:") && '#' !in id && cote <= VIGNETTE) Fichiers.vignette(ctx, File(Uri.parse(id).path!!), cote) else if ('#' in id) feuille(ctx, id, cote) else if (type(ctx, id).startsWith("video/")) vignette(ctx, id, cote) else decoder(octets(ctx, id), cote) }.getOrNull()?.also { images.put("$id@$cote", it) } ?: run { absentes += id; null }
    }

    private fun <T> film(ctx: Context, id: String, f: (MediaMetadataRetriever) -> T): T {
        val m = MediaMetadataRetriever()
        try { m.setDataSource(ctx, adresse(ctx, id)); return f(m) } finally { m.release() }
    }

    /** La première image d'une vidéo. */
    private fun vignette(ctx: Context, id: String, cote: Int): Bitmap = film(ctx, id) { m ->
        val b = m.getFrameAtTime(0) ?: error("Vidéo illisible.")
        val k = maxOf(b.width, b.height).toFloat() / cote
        if (k <= 1f) b else Bitmap.createScaledBitmap(b, maxOf(1, (b.width / k).toInt()), maxOf(1, (b.height / k).toInt()), true)
    }

    /** Une page d'un PDF, sur fond blanc. PdfRenderer n'accepte qu'une page ouverte à la fois. */
    @Synchronized
    private fun feuille(ctx: Context, id: String, cote: Int): Bitmap = pdf(ctx, id.substringBefore('#')) { d ->
        d.openPage(id.substringAfter('#').toInt()).use { p ->
            val k = cote.toFloat() / maxOf(p.width, p.height)
            Bitmap.createBitmap(maxOf(1, (p.width * k).toInt()), maxOf(1, (p.height * k).toInt()), Bitmap.Config.ARGB_8888).also { it.eraseColor(android.graphics.Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        }
    }

    /** Le code-barres d'une image, ou celui qu'on trouve en premier dans un PDF. Null s'il n'y en a pas. */
    fun code(ctx: Context, id: String): com.google.zxing.Result? {
        val b = if (type(ctx, id) == "application/pdf") null else octets(ctx, id)
        try { for (cote in intArrayOf(1600, 800, 3000)) for (n in 0 until if (b == null) minOf(feuilles(ctx, id).size, 10) else 1) {
            val i = if (b == null) feuille(ctx, "$id#$n", cote) else decoder(b, cote, true)
            val points = IntArray(i.width * i.height).also { i.getPixels(it, 0, i.width, 0, 0, i.width, i.height) }
            for (k in points.indices) if (points[k] ushr 24 < 128) points[k] = -1 // transparent : comme posé sur du papier
            Codes.lire(points, i.width, i.height)?.let { return it }
        } } finally { copie(ctx, id).delete() } // un billet n'a pas à traîner dans le cache
        return null
    }

    /** Largeur et hauteur de chaque page. */
    @Synchronized
    fun feuilles(ctx: Context, id: String): List<Pair<Int, Int>> = pdf(ctx, id) { d -> List(d.pageCount) { i -> d.openPage(i).use { it.width to it.height } } }

    private fun copie(ctx: Context, id: String) = File(File(ctx.cacheDir, "pdf").apply { mkdirs() }, Integer.toHexString(id.hashCode()))
    /** PdfRenderer veut un vrai fichier, qu'il puisse lire dans tous les sens : on en garde une copie. */
    private fun <T> pdf(ctx: Context, id: String, f: (PdfRenderer) -> T): T {
        val copie = if (id.startsWith("file:")) File(Uri.parse(id).path!!) else copie(ctx, id)
        if (!copie.exists()) File(copie.path + ".tmp").let { it.writeBytes(octets(ctx, id)); it.renameTo(copie) }
        return ParcelFileDescriptor.open(copie, ParcelFileDescriptor.MODE_READ_ONLY).use { d -> PdfRenderer(d).use(f) }
    }

    /** Le début d'un fichier texte, tel qu'il se lit. */
    fun texte(ctx: Context, id: String): String {
        val b = (flux(ctx, id) ?: error("Pièce jointe illisible.")).use { it.readNBytesCompat(400_000) }
        return runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString() }.getOrElse { String(b, Charsets.ISO_8859_1) }.removePrefix("\uFEFF")
    }

    private fun InputStream.readNBytesCompat(n: Int): ByteArray {
        val o = ByteArrayOutputStream()
        val t = ByteArray(16_384)
        while (o.size() < n) { val l = read(t); if (l < 0) break; o.write(t, 0, l) }
        return o.toByteArray()
    }

    /** Un son prêt à dessiner : sa durée en millisecondes, et la hauteur de son onde, de 0 à 1. */
    class Onde(val duree: Int, val hauteurs: FloatArray)
    private val ondes = ConcurrentHashMap<String, Onde>()
    fun ondeEnMemoire(id: String): Onde? = ondes[id]

    fun onde(ctx: Context, id: String): Onde = ondes[id] ?: run {
        val duree = runCatching { film(ctx, id) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toInt() } }.getOrNull() ?: 0
        val pics = ArrayList<Float>()
        // une longue musique ne vaut pas la peine d'être décodée pour dessiner son onde
        if (duree in 1..240_000) runCatching {
            decoder(ctx, id) { f, canaux, b ->
                val pas = maxOf(1, f * canaux / 50) // vingt millisecondes
                val s = ByteBuffer.wrap(b).order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                var i = 0
                while (i < s.limit()) { var m = 0; for (j in i until minOf(i + pas, s.limit())) m = maxOf(m, Math.abs(s.get(j).toInt())); pics += m / 32768f; i += pas }
            }
        }
        val haut = pics.maxOrNull()?.coerceAtLeast(.02f) ?: 1f
        Onde(duree, FloatArray(BARRES) { b ->
            val (de, a) = pics.size * b / BARRES to pics.size * (b + 1) / BARRES
            if (a > de) Math.sqrt((pics.subList(de, a).average() / haut)).toFloat().coerceIn(.08f, 1f) else .3f
        }).also { ondes[id] = it }
    }
    private const val BARRES = 34

    /** Décode un son et le donne par morceaux : fréquence, nombre de voies, échantillons sur 16 bits. */
    private fun decoder(ctx: Context, id: String, bloc: (Int, Int, ByteArray) -> Unit) {
        val source = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            source.setDataSource(ctx, adresse(ctx, id), null)
            val piste = (0 until source.trackCount).first { source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            source.selectTrack(piste)
            val forme = source.getTrackFormat(piste)
            var f = forme.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var voies = forme.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val d = MediaCodec.createDecoderByType(forme.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            d.configure(forme, null, null, 0)
            d.start()
            val info = MediaCodec.BufferInfo()
            var lu = false
            var rien = 0
            while (rien < 400) { // deux secondes sans rien : le décodeur est bloqué
                if (!lu) d.dequeueInputBuffer(5000).let { i ->
                    if (i < 0) return@let
                    val n = source.readSampleData(d.getInputBuffer(i)!!, 0)
                    if (n < 0) { d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); lu = true }
                    else { d.queueInputBuffer(i, 0, n, source.sampleTime, 0); source.advance() }
                }
                val o = d.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { f = d.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE); voies = d.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                if (o < 0) { rien++; continue }
                rien = 0
                if (info.size > 0) ByteArray(info.size).let { t -> d.getOutputBuffer(o)!!.run { position(info.offset); get(t) }; bloc(f, voies, t) }
                d.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        } finally {
            codec?.release()
            source.release()
        }
    }

    /** Le même son en WAV : le PC ne sait pas lire l'AMR, le format des vieux messages vocaux. */
    private fun wav(ctx: Context, id: String): ByteArray {
        val son = ByteArrayOutputStream()
        var frequence = 8000
        var voies = 1
        decoder(ctx, id) { f, v, b -> frequence = f; voies = v; if (son.size() < 12 shl 20) son.write(b) }
        return ByteBuffer.allocate(44 + son.size()).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + son.size()); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(voies.toShort())
            putInt(frequence); putInt(frequence * voies * 2); putShort((voies * 2).toShort()); putShort(16); put("data".toByteArray()); putInt(son.size()); put(son.toByteArray())
        }.array()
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
            if (type(ctx, id).startsWith("video/")) return@runCatching film(ctx, id) { m ->
                fun lire(cle: Int) = m.extractMetadata(cle)?.toInt() ?: 0
                val (l, h) = lire(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) to lire(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                if (lire(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0) h to l else l to h
            }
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

    private val AMR = setOf("audio/amr", "audio/amr-wb", "audio/3gpp", "audio/3gpp2")

    /** Type et contenu d'une pièce pour le PC. Une photo énorme est réduite : la liaison coupe au-delà de 16 Mo. */
    fun pourPC(ctx: Context, id: String, leger: Boolean): Pair<String, ByteArray> {
        if ('#' in id) return "image/jpeg" to ByteArrayOutputStream().also { feuille(ctx, id, 1800).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        val type = type(ctx, id)
        if (type in AMR) return "audio/wav" to wav(ctx, id)
        val b = octets(ctx, id)
        return when {
            leger && b.size > 500_000 && type.startsWith("image/") && type != "image/gif" -> "image/jpeg" to jpeg(b, 1600, 82)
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
        if (p.id.startsWith("file:")) return FileProvider.getUriForFile(ctx, "${ctx.packageName}.fichiers", File(Uri.parse(p.id).path!!)) // un film n'a pas à être recopié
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

    fun partager(ctx: Context, l: List<Piece>): Intent {
        if (l.size == 1) return partager(ctx, l[0])
        val uris = ArrayList(l.map { copie(ctx, it) })
        val type = l.map { it.type.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
        return Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).apply {
            clipData = android.content.ClipData.newRawUri(null, uris[0]).also { c -> uris.drop(1).forEach { c.addItem(android.content.ClipData.Item(it)) } }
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
