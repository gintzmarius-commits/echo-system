package fr.echosystem

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les mêmes règles que pc/navigation_test.go. */
class CarnetTest {
    @Test fun adresses() {
        assertEquals("https://sete.fr", versAdresse(" sete.fr "))
        assertEquals("https://fr.wikipedia.org/wiki/Sète", versAdresse("fr.wikipedia.org/wiki/Sète"))
        assertEquals("http://localhost:8080/x", versAdresse("localhost:8080/x"))
        assertEquals("http://exemple.fr/", versAdresse("http://exemple.fr/"))
        for (s in listOf("sète", "3.5", "quoi de neuf ?", "javascript:alert(1)", "file:///sdcard/x", "moi@exemple.fr")) assertNull(s, versAdresse(s))
        assertEquals("https://www.google.com/search?q=quoi+de+neuf+%3F", Carnet(null).aller("quoi de neuf ?"))
        assertTrue(pageSure("https://sete.fr/"))
        for (s in listOf("file:///data/x", "intent://x#Intent;end", "https://", "content://x")) assertFalse(s, pageSure(s))
    }

    @Test fun propositions() {
        val c = Carnet(null)
        c.visiter("https://fr.wikipedia.org/wiki/Sète", "Sète")
        repeat(2) { c.visiter("https://www.youtube.com/", "YouTube") }
        c.visiter("https://exemple.fr/?q=youtube", "Autre chose")
        c.visiter("file:///x", "youtube")
        assertEquals(listOf("YouTube", "Autre chose"), c.proposer("you", 5).map { it.titre })
        assertEquals(listOf("Sète"), c.proposer("sete wiki", 5).map { it.titre })
        c.oublier()
        assertEquals(0, c.proposer("", 5).size)
    }

    @Test fun partage() {
        var partages = 0
        val f = File.createTempFile("navigateur", ".json")
        val c = Carnet(f) { partages++ }
        c.aimer(PageWeb("https://www.youtube.com/", "YouTube"), true)
        assertEquals(1, partages)
        val p = c.recevoir(JSONObject("""{"favoris":[{"url":"https://sete.fr/","titre":"Sète","date":5},{"url":"file:///etc","titre":"x","date":5},{"url":"https://www.youtube.com/","date":1,"ote":true}],
            "onglets":[{"url":"https://roblox.com/","titre":"Roblox"},{"url":"intent://x","titre":"x"}],"ouvrir":{"url":"file:///x","titre":"piège"}}"""))
        assertNull(p)
        assertTrue(c.favori("https://sete.fr/") && c.favori("https://www.youtube.com/"))
        assertEquals(listOf("Roblox"), c.lointains.value.map { it.titre })
        c.recevoir(JSONObject("""{"favoris":[{"url":"https://sete.fr/","date":9,"ote":true}]}"""))
        assertFalse(c.favori("https://sete.fr/"))
        assertEquals("https://sete.fr/plages", c.recevoir(JSONObject("""{"ouvrir":{"url":"https://sete.fr/plages","titre":"Les plages"}}"""))?.url)
        c.ecrire()
        assertTrue(Carnet(f).favori("https://www.youtube.com/"))
        assertFalse("roblox" in f.readText())
    }
}
