package fr.echosystem

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanTest {
    // une rue vers l'est sur 1 km, puis à droite vers le sud sur 500 m
    private val ligne = List(11) { Point(3.69 + it * 100 / 111_195.0 / 0.7265, 43.4) }.let { l -> l + List(5) { Point(l.last().lon, 43.4 - (it + 1) * 100 / 111_195.0) } }
    private val trajet = Trajet(ligne, listOf(Etape(1, "Conduisez vers l'est.", 0, 1000.0, 100.0), Etape(10, "Tournez à droite sur Rue des Pêcheurs.", 10, 500.0, 60.0), Etape(4, "Vous êtes arrivé.", 15, 0.0, 0.0)))
    private fun a(m: Double, cote: Double = 0.0) = Point(3.69 + m / 111_195.0 / 0.7265, 43.4 + cote / 111_195.0)

    @Test fun traceDeValhalla() = assertEquals(listOf(Point(-120.2, 38.5), Point(-120.95, 40.7), Point(-126.453, 43.252)), Plan.derouler("_izlhA~rlgdF_{geC~ywl@_kwzCn`{nI"))

    @Test fun suivreUnTrajet() {
        val s = Suivi(trajet, Mode.VOITURE)
        val e = s.avancer(a(20.0, 6.0), 8.0)
        assertEquals(980.0, e.dans, 6.0)
        assertEquals(1480.0, e.reste, 8.0)
        assertEquals(158.0, e.duree, 2.0)
        assertEquals(90.0, e.cap, 1.0)
        assertEquals("Tournez à droite sur Rue des Pêcheurs.", e.etape.dit)
        assertNull(e.dire)
        assertNull(s.avancer(a(500.0), 8.0).dire)
        assertEquals("Dans 350 mètres, tournez à droite sur Rue des Pêcheurs.", s.avancer(a(640.0), 8.0).dire)
        assertNull("une seule fois", s.avancer(a(700.0), 8.0).dire)
        assertEquals("Tournez à droite sur Rue des Pêcheurs.", s.avancer(a(945.0), 8.0).dire)
        assertNull(s.avancer(a(990.0), 8.0).dire)
        val f = s.avancer(Point(ligne[12].lon, ligne[12].lat), 8.0)
        assertEquals(180.0, f.cap, 1.0)
        assertEquals("Vous êtes arrivé.", f.etape.dit)
        assertFalse(f.arrive)
        assertTrue(s.avancer(Point(ligne[15].lon, ligne[15].lat + 1e-4), 8.0).let { it.arrive && it.dire == "Vous êtes arrivé." })
    }

    @Test fun prevenirPlusTotQuandOnRouleVite() {
        val s = Suivi(trajet, Mode.VOITURE)
        assertEquals("Dans 1 kilomètre, tournez à droite sur Rue des Pêcheurs.", s.avancer(a(5.0), 8.0, 36.0).dire)
        assertEquals("Tournez à droite sur Rue des Pêcheurs.", s.avancer(a(800.0), 8.0, 36.0).dire)
    }

    @Test fun quitterLeChemin() {
        val s = Suivi(trajet, Mode.VOITURE)
        s.avancer(a(300.0), 8.0)
        repeat(2) { s.avancer(a(320.0 + 20 * it, 80.0), 8.0) }
        assertFalse("un seul écart ne suffit pas", s.perdu)
        s.avancer(a(380.0, 90.0), 8.0)
        assertTrue(s.perdu)
        s.avancer(a(400.0), 8.0)
        assertFalse("de retour sur le chemin", s.perdu)
        repeat(4) { s.avancer(a(420.0, 50.0), 60.0) }
        assertFalse("un GPS imprécis n'est pas un écart", s.perdu)
    }

    @Test fun dire() {
        assertEquals(listOf("10 m", "340 m", "1,0 km", "3,4 km", "12 km"), listOf(3.0, 342.0, 960.0, 3420.0, 12_300.0).map(Plan::distance))
        assertEquals(listOf("1 min", "12 min", "1 h 05"), listOf(10.0, 700.0, 3890.0).map(Plan::duree))
        assertEquals("lun. à ven. 08:00 à 12:00, 14:00 à 19:00\nsam. 09:00 à 13:00\ndim. fermé", Plan.horaires("Mo-Fr 08:00-12:00,14:00-19:00; Sa 09:00-13:00; Su off"))
        assertEquals("Ouvert jour et nuit", Plan.horaires("24/7"))
    }

    @Test fun lienGeo() {
        assertEquals(Plan.Demande(Point(3.695, 43.402), ""), Plan.geo("geo:0,0?q=43.402,3.695"))
        assertEquals(Plan.Demande(Point(3.695, 43.402), "Le Môle (phare)"), Plan.geo("geo:43.402,3.695?q=43.402,3.695(Le%20M%C3%B4le%20(phare))"))
        assertEquals(Plan.Demande(null, "", "12 rue des Pêcheurs, Sète"), Plan.geo("geo:0,0?q=12%20rue%20des%20P%C3%AAcheurs%2C%20S%C3%A8te"))
        assertEquals(Plan.Demande(Point(-3.5, 48.0), "", "boulangerie"), Plan.geo("geo:48.0,-3.5?z=12&q=boulangerie"))
        assertEquals(Plan.Demande(Point(-3.5, 48.0), ""), Plan.geo("geo:48.0,-3.5;u=35"))
        assertEquals(Plan.Demande(null, ""), Plan.geo("geo:999,999?q=%"))
    }

    @Test fun lireUnLieu() {
        val f = JSONObject("""{"geometry":{"coordinates":[3.7,43.4]},"properties":{"osm_type":"N","osm_id":12,"osm_key":"amenity","osm_value":"cafe","name":"Le Café","housenumber":"4","street":"Quai Bosc","postcode":"34200","city":"Sète","countrycode":"FR","country":"France"}}""")
        assertEquals(Lieu("Le Café", Point(3.7, 43.4), "Café", "4 Quai Bosc, 34200 Sète", "amenity", "cafe", "N", 12), Plan.lire(f) { c, v -> if ("$c:$v" == "amenity:cafe") "Café" else "?" })
        f.getJSONObject("properties").remove("name")
        assertEquals(listOf("4 Quai Bosc", "Adresse", "34200 Sète"), Plan.lire(f) { _, _ -> "?" }.run { listOf(nom, genre, adresse) })
    }
}
