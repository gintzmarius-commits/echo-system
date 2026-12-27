package fr.echosystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LienTest {
    // Même vecteur que pc/noyau_test.go : les deux programmes doivent chiffrer pareil.
    @Test fun vecteurPartage() {
        val (a, b) = deriver(ByteArray(32) { 1 }, ByteArray(16) { 2 }, ByteArray(16) { 3 })
        a.chiffrer(ByteArray(0)) // le Go vérifie aussi la deuxième trame
        val hex = { x: ByteArray -> x.joinToString("") { "%02x".format(it) } }
        assertEquals("df32c2f56efbfe034499c0e204e0eadc468e72fa21 f1f1920ade20452954e21cf2deaeed6951f0376824",
            hex(a.chiffrer("salut".toByteArray())) + " " + hex(b.chiffrer("salut".toByteArray())))
    }

    @Test fun numeros() {
        assertTrue(memeNumero("+33 6 12 34 56 78", "06.12.34.56.78"))
        assertTrue(memeNumero("38200", "38200"))
        assertFalse(memeNumero("Free", "Orange"))
        assertFalse(memeNumero("0612345678", "0612345679"))
    }
}
