package fr.echosystem

import android.content.Context
import android.util.AtomicFile
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Une carte de fidélité ou un billet. [code] : ce que dit son code, un caractère par octet. [couleur] : son rang dans TEINTES. */
data class Carte(val id: Long, val nom: String, val note: String, val code: String, val forme: BarcodeFormat, val couleur: Int)

/** Les cartes d'Echo-pay. Elles restent dans ce téléphone : rien ne part sur Internet ni vers le PC. */
class Portefeuille(ctx: Context) {
    private val fichier = AtomicFile(File(ctx.filesDir, "cartes.json"))
    val cartes = MutableStateFlow(lire())

    private fun lire(): List<Carte> {
        val t = try { String(fichier.readFully()) } catch (_: FileNotFoundException) { return emptyList() }
        return runCatching {
            JSONArray(t).objets().map { Carte(it.getLong("id"), it.getString("nom"), it.getString("note"), it.getString("code"), BarcodeFormat.valueOf(it.getString("forme")), it.getInt("couleur")) }
        }.getOrElse { File(fichier.baseFile.path + ".illisible").writeText(t); emptyList() } // gardé de côté : la prochaine carte écrirait par-dessus
    }

    private fun ecrire(l: List<Carte>) {
        val o = fichier.startWrite()
        try {
            o.write(JSONArray(l.map { JSONObject().put("id", it.id).put("nom", it.nom).put("note", it.note).put("code", it.code).put("forme", it.forme.name).put("couleur", it.couleur) }).toString().toByteArray())
            fichier.finishWrite(o)
        } catch (e: Exception) {
            fichier.failWrite(o)
            throw e
        }
        cartes.value = l
    }

    /** Renvoie son identifiant. Une carte neuve arrive avec 0. */
    @Synchronized fun enregistrer(c: Carte): Long {
        if (c.id > 0) { ecrire(cartes.value.map { if (it.id == c.id) c else it }); return c.id }
        val id = (cartes.value.maxOfOrNull { it.id } ?: 0) + 1
        ecrire(cartes.value + c.copy(id = id))
        return id
    }

    @Synchronized fun supprimer(id: Long) = ecrire(cartes.value.filter { it.id != id })
}

object Codes {
    /** Les formes qu'on sait à la fois lire et redessiner. */
    private val CARRES = setOf(BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.PDF_417, BarcodeFormat.DATA_MATRIX)
    val FORMES = CARRES + setOf(
        BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E, BarcodeFormat.CODE_128, BarcodeFormat.CODE_39, BarcodeFormat.CODE_93, BarcodeFormat.CODABAR, BarcodeFormat.ITF,
    )
    fun barres(f: BarcodeFormat) = f !in CARRES

    /** Un billet de train contient des octets, pas du texte. En lisant et en écrivant en latin-1, chacun revient tel quel. */
    const val OCTETS = "ISO-8859-1"
    private val LIRE = mapOf<DecodeHintType, Any>(DecodeHintType.POSSIBLE_FORMATS to FORMES, DecodeHintType.TRY_HARDER to true, DecodeHintType.CHARACTER_SET to OCTETS)

    private val CENTRES = LIRE + (DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX))

    /** Le code, un point par carré, sans marge. */
    fun dessiner(code: String, f: BarcodeFormat): BitMatrix =
        MultiFormatWriter().encode(code, f, 1, 1, buildMap { put(EncodeHintType.MARGIN, 0); if (code.any { it > 'ÿ' }) put(EncodeHintType.CHARACTER_SET, "UTF-8") })

    /**
     * Cherche un code dans une image, claire ou en négatif. [partout] : les codes des billets de train ne se cherchent qu'autour
     * du centre de l'image, alors qu'ils sont souvent dans un coin de la page ; on la parcourt par morceaux.
     */
    fun lire(points: IntArray, l: Int, h: Int, partout: Boolean = false): com.google.zxing.Result? {
        val image = RGBLuminanceSource(l, h, points)
        fun essayer(x: LuminanceSource, indices: Map<DecodeHintType, Any>) = listOf(HybridBinarizer(x), GlobalHistogramBinarizer(x)).firstNotNullOfOrNull { runCatching { MultiFormatReader().decode(BinaryBitmap(it), indices) }.getOrNull() }
        if (!partout) return essayer(image, LIRE) ?: essayer(image.invert(), LIRE)
        for (t in listOf(maxOf(l, h) / 2, maxOf(l, h) / 4)) for (y in 0 until h step t / 2) for (x in 0 until l step t / 2)
            essayer(image.crop(x, y, minOf(t, l - x), minOf(t, h - y)), CENTRES)?.let { return it }
        return null
    }

    /** Ce qui est imprimé sous le code de la carte, quand ça se lit. */
    fun numero(c: Carte): String? = c.code.takeIf { it.length <= 40 && it.all { x -> x in ' '..'~' } }

    /** La forme d'un numéro recopié à la main. Trop long pour des barres, il va dans un QR. */
    fun forme(t: String): BarcodeFormat = when {
        !chiffres(t) -> if (t.length <= 30 && t.all { it in ' '..'~' }) BarcodeFormat.CODE_128 else BarcodeFormat.QR_CODE
        t.length == 13 && cle(t) -> BarcodeFormat.EAN_13
        t.length == 12 && cle(t) -> BarcodeFormat.UPC_A
        t.length == 8 && cle(t) -> BarcodeFormat.EAN_8
        else -> if (t.length <= 40) BarcodeFormat.CODE_128 else BarcodeFormat.QR_CODE
    }

    private fun chiffres(t: String) = t.all { it in '0'..'9' }
    private fun cle(t: String) = t.reversed().withIndex().sumOf { (i, c) -> (c - '0') * if (i % 2 == 0) 1 else 3 } % 10 == 0

    /** Une carte bancaire tapée par erreur (Visa, Mastercard, American Express) : Echo-pay n'en garde jamais. */
    fun bancaire(saisie: String): Boolean {
        val t = saisie.filterNot { it == ' ' || it == '-' }
        if (t.isEmpty() || !chiffres(t)) return false
        val debut = t.take(4).padEnd(4, '0').toInt()
        val reseau = t.length == 16 && (debut in 4000..4999 || debut in 5100..5599 || debut in 2221..2720) || t.length == 15 && (debut / 100 == 34 || debut / 100 == 37)
        return reseau && t.reversed().withIndex().sumOf { (i, c) -> (c - '0').let { if (i % 2 == 0) it else if (it > 4) 2 * it - 9 else 2 * it } } % 10 == 0
    }
}
