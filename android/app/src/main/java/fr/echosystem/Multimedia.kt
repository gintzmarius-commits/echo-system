package fr.echosystem

import java.io.ByteArrayOutputStream

/** Écrit un MMS au format des opérateurs (WAP-209, M-Send.req). Android sait l'envoyer, mais pas le fabriquer. */
object Multimedia {
    private class Tampon : ByteArrayOutputStream() {
        fun o(vararg x: Int) = apply { x.forEach(::write) }
        fun octets(b: ByteArray) = apply { write(b, 0, b.size) }
        fun texte(s: String) = apply { octets(s.toByteArray()); write(0) }
        fun nombre(n: Int) = apply { // uintvar : 7 bits par octet
            var d = 28
            while (d > 0 && n shr d == 0) d -= 7
            while (d > 0) { write(n shr d and 0x7f or 0x80); d -= 7 }
            write(n and 0x7f)
        }
        fun longueur(n: Int) = apply { if (n < 31) write(n) else { write(31); nombre(n) } }
    }

    fun composer(a: List<String>, texte: String, pieces: List<Joint>, id: String): ByteArray {
        val parts = pieces + if (texte.isEmpty()) emptyList() else listOf(Joint("texte.txt", "text/plain", texte.toByteArray()))
        val smil = Joint("smil.xml", "application/smil", smil(parts).toByteArray())
        val t = Tampon()
        t.o(0x8C, 0x80, 0x98).texte(id).o(0x8D, 0x92, 0x89, 1, 0x81) // demande d'envoi, version 1.2, expéditeur ajouté par le réseau
        for (n in a) t.o(0x97).texte("$n/TYPE=PLMN")
        t.o(0x8A, 0x80, 0x8F, 0x81, 0x86, 0x81, 0x90, 0x81) // message personnel, priorité normale, sans accusés
        val type = Tampon().o(0xB3, 0x8A).texte("<smil>").o(0x89).texte("application/smil")
        t.o(0x84).longueur(type.size()).octets(type.toByteArray())
        t.nombre(parts.size + 1)
        for (p in listOf(smil) + parts) {
            val ct = Tampon()
            if (p.type == "text/plain") ct.o(0x83) else ct.texte(p.type)
            ct.o(0x85).texte(p.nom)
            if (p.type == "text/plain") ct.o(0x81, 0xEA) // UTF-8
            val tete = Tampon().longueur(ct.size()).octets(ct.toByteArray())
                .o(0xC0, 0x22).texte("<${p.nom.substringBeforeLast('.')}>").o(0x8E).texte(p.nom)
            t.nombre(tete.size()).nombre(p.octets.size).octets(tete.toByteArray()).octets(p.octets)
        }
        return t.toByteArray()
    }

    private fun smil(parts: List<Joint>) = buildString {
        append("""<smil><head><layout><root-layout/><region id="Image" top="0%" left="0%" height="70%" width="100%" fit="meet"/><region id="Text" top="70%" left="0%" height="30%" width="100%" fit="scroll"/></layout></head><body>""")
        for (p in parts) {
            val b = when { p.type == "text/plain" -> "text"; p.type.startsWith("image/") -> "img"; p.type.startsWith("video/") -> "video"; p.type.startsWith("audio/") -> "audio"; else -> "ref" }
            append("""<par dur="5000ms"><$b src="${p.nom}"${if (b == "text") """ region="Text"""" else if (b == "audio") "" else """ region="Image""""}/></par>""")
        }
        append("</body></smil>")
    }
}
