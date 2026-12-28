package fr.echosystem

import com.google.zxing.BarcodeFormat
import fr.echosystem.ui.chercherPersonnes
import fr.echosystem.ui.chrono
import fr.echosystem.ui.duree
import fr.echosystem.ui.initiale
import fr.echosystem.ui.queDesEmojis
import fr.echosystem.ui.ranger
import fr.echosystem.ui.t9
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogiqueTest {
    private fun m(cle: String, moi: Boolean, minutes: Int, de: String = "") = Message(cle, if (moi) Sens.ENVOYE else Sens.RECU, 1_700_000_000_000 + minutes * 60_000L, "x", de = de)

    @Test fun groupesDeMessages() {
        // du plus récent au plus ancien : deux envois collés, une réponse, puis un message de la veille
        val r = ranger(listOf(m("d", true, 11), m("c", true, 10), m("b", false, 9), m("a", false, -3000)))
        assertEquals(listOf(true, false, false, false), r.map { it.colleHaut })
        assertEquals(listOf(false, true, false, false), r.map { it.colleBas })
        assertEquals(listOf(false, false, true, true), r.map { it.moment != null })
    }

    @Test fun nomsEtNumeros() {
        assertEquals("06 12 34 56 78", joliNumero("+33612345678"))
        assertEquals("06 12 34 56 78", joliNumero("0612345678"))
        assertEquals("38200", joliNumero("38200"))
        assertEquals("+16505550100", joliNumero("+16505550100"))
        assertTrue(estNumero("+33 6"))
        assertFalse(estNumero("Chronopost"))
        assertEquals("4637", t9("Inès"))
        assertEquals("É", initiale("élodie"))
        assertNull(initiale("06 12"))
        assertEquals('E', Personne(1, "", "Élodie", null, false, emptyList()).lettre)
        assertEquals('#', Personne(1, "", "118 218", null, false, emptyList()).lettre)
    }

    @Test fun recherche() {
        val l = listOf(Personne(1, "", "Inès Martin", null, false, listOf("+33612345678")), Personne(2, "", "Tom", null, false, listOf("0467000000")))
        assertEquals(listOf(1L), chercherPersonnes(l, "ines").map { it.id })
        assertEquals(listOf(1L), chercherPersonnes(l, "mart").map { it.id })
        assertEquals(listOf(1L), chercherPersonnes(l, "06 12 34").map { it.id })
        assertEquals(2, chercherPersonnes(l, " ").size)
        assertEquals(0, chercherPersonnes(l, "nes").size)
    }

    @Test fun emojisEtDurees() {
        assertTrue(queDesEmojis("😄👍🏽"))
        assertTrue(queDesEmojis("❤️"))
        assertFalse(queDesEmojis("ok 😄"))
        assertFalse(queDesEmojis(""))
        assertEquals("1:04:07", chrono(3847))
        assertEquals("4:07", chrono(247))
        assertEquals("3 min 12 s", duree(192))
    }

    @Test fun mms() {
        val b = Multimedia.composer(listOf("+33612345678"), "é", listOf(Joint("photo1.jpg", "image/jpeg", ByteArray(200) { 7 })), "E1")
        val debut = byteArrayOf(0x8C.toByte(), 0x80.toByte(), 0x98.toByte(), 'E'.code.toByte(), '1'.code.toByte(), 0, 0x8D.toByte(), 0x92.toByte(), 0x89.toByte(), 1, 0x81.toByte(), 0x97.toByte())
        assertArrayEquals(debut, b.copyOf(debut.size))
        val t = String(b, Charsets.ISO_8859_1)
        assertTrue("+33612345678/TYPE=PLMN\u0000" in t)
        assertTrue("<photo1>\u0000" in t && "src=\"photo1.jpg\"" in t && "src=\"texte.txt\"" in t)
        assertArrayEquals("é".toByteArray(), b.copyOfRange(b.size - 2, b.size)) // le texte ferme le message, en UTF-8
        assertTrue(b.size in 700..1500)
    }

    /** Le code redessiné, agrandi comme à l'écran, doit se relire à l'identique : la caisse ne verra que lui. */
    @Test fun codesRedessines() {
        val octets = String(CharArray(180) { (it * 7 % 256).toChar() }) // un billet de train : des octets, pas du texte
        for ((f, code) in listOf(
            BarcodeFormat.EAN_13 to "3017620422003", BarcodeFormat.EAN_8 to "96385074", BarcodeFormat.UPC_A to "036000291452", BarcodeFormat.UPC_E to "01234565", BarcodeFormat.CODE_128 to "FID-0042 a",
            BarcodeFormat.CODE_39 to "ABC-1234", BarcodeFormat.CODE_93 to "ABC1234", BarcodeFormat.CODABAR to "2901234567", BarcodeFormat.ITF to "12345678901231", BarcodeFormat.QR_CODE to "https://example.com/é",
            BarcodeFormat.QR_CODE to octets, BarcodeFormat.QR_CODE to "Sète → Montpellier", BarcodeFormat.AZTEC to octets, BarcodeFormat.PDF_417 to octets, BarcodeFormat.DATA_MATRIX to "FID0042-7781",
        )) {
            val m = Codes.dessiner(code, f)
            val (pas, marge) = 5 to 60
            val barres = Codes.barres(f)
            val l = m.width * pas + 2 * marge
            val h = (if (barres) 120 else m.height * pas) + 2 * marge
            val points = IntArray(l * h) { i ->
                val (x, y) = i % l - marge to i / l - marge
                val noir = x >= 0 && y >= 0 && x / pas < m.width && (if (barres) y < 120 && m[x / pas, 0] else y / pas < m.height && m[x / pas, y / pas])
                if (noir) -0x1000000 else -1
            }
            val r = Codes.lire(points, l, h)
            assertEquals("$f", f to code, r?.let { it.barcodeFormat to it.text })
        }
    }

    @Test fun billetDansUnCoin() {
        val octets = String(CharArray(150) { (it * 11 % 256).toChar() })
        val m = Codes.dessiner(octets, BarcodeFormat.AZTEC)
        val (l, h) = 1130 to 1600
        for ((dx, dy) in listOf(60 to 60, 700 to 1200)) {
            val points = IntArray(l * h) { i -> val x = (i % l - dx).floorDiv(6); val y = (i / l - dy).floorDiv(6); if (x in 0 until m.width && y in 0 until m.height && m[x, y]) -0x1000000 else -1 }
            assertEquals(octets, Codes.lire(points, l, h, true)?.text)
        }
    }

    @Test fun numerosTapes() {
        assertEquals(BarcodeFormat.EAN_13, Codes.forme("3017620422003"))
        assertEquals(BarcodeFormat.CODE_128, Codes.forme("3017620422004")) // clé fausse : ce n'est pas un EAN
        assertEquals(BarcodeFormat.CODE_128, Codes.forme("FID 0042"))
        assertEquals(BarcodeFormat.QR_CODE, Codes.forme("carte de Zoé"))
        assertTrue(Codes.bancaire("4111 1111 1111 1111"))
        assertTrue(Codes.bancaire("378282246310005"))
        assertFalse(Codes.bancaire("4111111111111112"))
        assertFalse(Codes.bancaire("3017620422003"))
        assertFalse(Codes.bancaire("FID 0042"))
    }
}
