package fr.echosystem

import java.io.File
import java.nio.file.Files
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les mêmes gestes que pc/fichiers_test.go, sur un dossier qui joue le rôle de la mémoire du téléphone. */
class FichiersTest {
    private val racine: File = Files.createTempDirectory("memoire").toFile().canonicalFile
    private val r = Rangement(listOf(racine))
    private fun poser(chemin: String, texte: String) = File(racine, chemin).apply { parentFile!!.mkdirs(); writeText(texte) }.path
    private fun noms(d: String) = r.lister(d).map { it.nom }.sorted()

    @Test fun gestes() {
        val a = poser("Été.txt", "un")
        poser(".secret", "caché")
        val neuf = r.creer(racine.path, "Vacances").chemin
        assertEquals(listOf("Vacances", "Été.txt"), noms(racine.path))
        r.deplacer(listOf(a), neuf, true)
        r.deplacer(listOf(a), neuf, false)
        assertEquals(listOf("Été (2).txt", "Été.txt"), noms(neuf))
        assertThrows(IllegalStateException::class.java) { r.deplacer(listOf(neuf), "$neuf/dedans", false) }
        val b = r.renommer("$neuf/Été.txt", "../../plage.txt")
        assertEquals(neuf, File(b).parent)
        assertThrows(IllegalStateException::class.java) { r.renommer(b, "Été (2).txt") }
        for (n in listOf("", "..", " . ")) assertThrows(IllegalStateException::class.java) { r.nomSur(n) }

        assertEquals("", r.ecrire(neuf, "film.mp4", "0123456789abcdef", 0, "abc".toByteArray(), false, 0))
        assertFalse("film.mp4" in noms(neuf))
        val f = r.ecrire(neuf, "film.mp4", "0123456789abcdef", 3, "def".toByteArray(), true, 1_700_000_000_000)
        val m = r.lire(f, 2, 3)
        assertEquals("cde", String(Base64.getDecoder().decode(m.getString("b"))))
        assertEquals(6L, m.getLong("taille"))
        assertEquals(1_700_000_000_000, m.getLong("date"))
        assertEquals("video/mp4", m.getString("type"))
        assertThrows(IllegalStateException::class.java) { r.ecrire(neuf, "x", "../../x", 0, ByteArray(1), true, 0) }
    }

    @Test fun jamaisDehors() {
        val dehors = Files.createTempDirectory("ailleurs").toFile().canonicalFile
        File(dehors, "cle.txt").writeText("secret")
        Files.createSymbolicLink(File(racine, "lien").toPath(), dehors.toPath())
        poser("DCIM/a.jpg", "a")
        for (c in listOf("${dehors.path}/cle.txt", "${racine.path}/../${dehors.name}/cle.txt", "${racine.path}/lien/cle.txt", "${racine.path}2/x", "/data/data/fr.echosystem/shared_prefs/echo.xml"))
            assertThrows(IllegalStateException::class.java) { r.lire(c, 0, 9) }
        assertThrows(IllegalStateException::class.java) { r.jeter(listOf("${racine.path}/DCIM")) }
        assertThrows(IllegalStateException::class.java) { r.jeter(listOf(racine.path)) }
        assertThrows(IllegalStateException::class.java) { r.ecrire("${racine.path}/lien", "x", "0123456789abcdef", 0, ByteArray(1), true, 0) }
    }

    @Test fun corbeille() {
        val a = poser("DCIM/Camera/a.jpg", "a")
        val b = poser("DCIM/Camera/b.jpg", "b")
        val v = File(poser("Vacances/c.jpg", "c")).parent!!
        r.jeter(listOf(a, b, v), 1000)
        assertEquals(emptyList<String>(), noms("${racine.path}/DCIM/Camera"))
        assertFalse("rien de la corbeille ne se voit dans les dossiers", noms(racine.path).any { it != "DCIM" })
        val l = r.jetes()
        assertEquals(listOf("Vacances", "a.jpg", "b.jpg"), l.map { it.nom }.sorted())
        poser("DCIM/Camera/a.jpg", "un autre")
        r.remettre(l.map { it.chemin })
        assertEquals("a", File(racine, "DCIM/Camera/a (2).jpg").readText())
        assertEquals("un autre", File(a).readText())
        assertEquals("c", File(racine, "Vacances/c.jpg").readText())
        assertEquals(emptyList<Element>(), r.jetes())
        r.jeter(listOf(b), 5000)
        r.vider(false, 5000 + 29L * 86_400_000)
        assertEquals(1, r.jetes().size)
        r.vider(false, 5001 + 30L * 86_400_000)
        assertEquals(0, r.jetes().size)
        assertTrue(File(a).exists())
    }
}
