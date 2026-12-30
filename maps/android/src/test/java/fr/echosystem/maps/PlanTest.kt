package fr.echosystem.maps

import org.json.JSONArray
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

    private fun heure(s: String) = java.time.Instant.parse(s).toEpochMilli()

    @Test fun lireLesPassages() {
        fun passage(vararg plus: Pair<String, Any>, depart: String = "2026-12-30T10:09:00Z") = JSONObject("""{"place":{"name":"Gare","lat":43.41,"lon":3.69,"departure":"$depart","scheduledDeparture":"2026-12-30T10:05:00Z","track":null},"mode":"BUS","realTime":true,"headsign":"Centre-ville","tripTo":{"name":"Corniche"},"routeShortName":"3","displayName":"3","routeColor":"FFD500","routeTextColor":"FFFFFF","pickupDropoffType":"NORMAL","cancelled":false,"tripCancelled":false}""").apply { for ((k, v) in plus) put(k, v) }
        val l = Transports.lirePassages(JSONObject().put("stopTimes", JSONArray().put(passage()).put(passage("pickupDropoffType" to "NOT_ALLOWED")).put(passage("pickupDropoffType" to "NOT_ALLOWED", "cancelled" to true))
            .put(passage("mode" to "REGIONAL_RAIL", "headsign" to "876543", "displayName" to "TER 876543", "routeColor" to JSONObject.NULL, depart = "2026-12-30T10:05:00Z"))))
        assertEquals("un arrêt où l'on ne monte pas ne compte pas", 3, l.size)
        assertEquals(Passage(Ligne("3", Vehicule.BUS, 0xFFD500, 0), "Centre-ville", heure("2026-12-30T10:09:00Z"), heure("2026-12-30T10:05:00Z"), true, false, ""), l[0])
        assertTrue(l[1].supprime)
        assertEquals("le numéro d'un train n'est pas sa destination", "Corniche", l[2].vers)
        assertEquals(Ligne("TER 876543", Vehicule.TRAIN, null, 0xFFFFFF), l[2].ligne)
        assertEquals(listOf("4 min de retard", "Supprimé", "À l'heure"), l.map { Transports.ponctualite(it.heure, it.prevu, it.direct, it.supprime) })
        assertEquals("", Transports.ponctualite(9, 5, false, false))
        assertEquals(listOf("Maintenant", "4 min", null), listOf(30_000L, 299_000L, 3_700_000L).map { Transports.bientot(it, 0) })
    }

    @Test fun lireLesVoyages() {
        val marche = """{"mode":"WALK","from":{"name":"START"},"to":{"name":"Gare"},"startTime":"2026-12-30T10:00:00Z","endTime":"2026-12-30T10:05:00Z","scheduledStartTime":"2026-12-30T10:00:00Z","distance":380.5,"legGeometry":{"points":"_izlhA~rlgdF_{geC~ywl@","precision":6,"length":2}}"""
        val bus = """{"mode":"BUS","from":{"name":"Gare","track":"B"},"to":{"name":"Mairie"},"startTime":"2026-12-30T10:07:00+00:00","endTime":"2026-12-30T10:19:00Z","scheduledStartTime":"2026-12-30T10:07:00Z","realTime":true,"headsign":"Corniche","displayName":"3","intermediateStops":[{},{}],"legGeometry":{"points":"","precision":6,"length":0}}"""
        val r = Transports.lireVoyages(JSONObject("""{"itineraries":[{"startTime":"2026-12-30T10:00:00Z","endTime":"2026-12-30T10:19:00Z","legs":[$marche,$bus]},{"startTime":"2026-12-30T10:00:00Z","endTime":"2026-12-30T10:05:00Z","legs":[$marche]}],"nextPageCursor":"LATER|1"}"""))
        assertEquals("LATER|1", r.suite)
        assertEquals("la marche seule n'est pas un trajet en transports", 1, r.liste.size)
        val (a, b) = r.liste[0].troncons
        assertNull(a.ligne)
        assertEquals(listOf(380.5, 2), listOf(a.m, a.trace.size))
        assertEquals(listOf("3", "Corniche", "B", 3, true), listOf(b.ligne!!.nom, b.vers, b.quai, b.arrets, b.direct))
        assertEquals(heure("2026-12-30T10:07:00Z"), b.depart)
    }

    @Test fun lireLesArrets() {
        fun arret(id: String, nom: String, lat: Double, modes: String) = """{"type":"STOP","name":"$nom","id":"$id","lat":$lat,"lon":3.69,"modes":[$modes]}"""
        val l = Transports.lireArrets(JSONArray("[${arret("1", "Mairie", 43.4, "\"BUS\"")},${arret("2", "Mairie", 43.4003, "\"BUS\"")},${arret("3", "Gare", 43.41, "\"BUS\",\"REGIONAL_RAIL\"")}]"))
        assertEquals(listOf("Mairie" to "Arrêt de bus", "Gare" to "Gare"), l.map { it.nom to it.genre })
        assertTrue(l.all(Transports::estArret) && Transports.estArret(Lieu("x", Point(0.0, 0.0), "", cle = "highway", valeur = "bus_stop")) && !Transports.estArret(Lieu("x", Point(0.0, 0.0), "", cle = "amenity", valeur = "cafe")))
    }

    @Test fun lireLesRelais() {
        val poste = Relais.lirePoste(JSONObject("""{"results":[{"libelle_du_site":"SETE PRINCIPAL","adresse":"3 QUAI DE BOSC","code_postal":"34200","localite":"SETE","latitude":43.4028,"longitude":3.6966,"caracteristique_du_site":"Bureau de Poste"},{"libelle_du_site":"SANS PLACE"}]}"""))
        assertEquals(listOf(Lieu("Sete Principal", Point(3.6966, 43.4028), "La Poste, bureau", "3 Quai de Bosc, 34200 Sete", "colis")), poste)
        val mondial = Relais.lireMondial(JSONObject("""{"items":[{"name":"FR1","type":["pok","pop"],"location":{"longitude":3.70,"latitude":43.41},"location_description_1":"TABAC DU PORT","opening_hours":null,"location_247":false,"address":{"line1":"1 RUE X"},"address_details":{"city":"SETE","post_code":"34200"},
            "operating_hours_extended":{"customer":{"monday":[{"start":480,"end":720},{"start":840,"end":1140}],"tuesday":[{"start":480,"end":720},{"start":840,"end":1140}],"wednesday":[{"start":480,"end":720}],"thursday":[],"friday":[],"saturday":[],"sunday":[]}}},
            {"name":"FR2","type":["parcel_locker"],"location":{"longitude":3.71,"latitude":43.41},"location_description_1":null,"opening_hours":"24/7","location_247":true,"address":{"line1":"2 Rue Y"},"address_details":{"city":"Sète","post_code":"34200"},"operating_hours_extended":{"customer":null}}]}"""))
        assertEquals(listOf("Tabac du Port", "Mondial Relay, commerce", "1 Rue X, 34200 Sete", "lun. à mar. 08:00 à 12:00, 14:00 à 19:00\nmer. 08:00 à 12:00\njeu. à dim. fermé"), mondial[0].run { listOf(nom, genre, adresse, horaires) })
        assertEquals(listOf("Casier FR2", "Mondial Relay, casier", "Ouvert jour et nuit"), mondial[1].run { listOf(nom, genre, horaires) })
        val autres = Relais.lireAutres(JSONObject("""{"elements":[{"type":"node","id":7,"lat":43.41,"lon":3.7001,"tags":{"amenity":"parcel_locker","brand":"Mondial Relay"}},{"type":"way","id":8,"center":{"lat":43.42,"lon":3.70},"tags":{"amenity":"parcel_locker","brand":"Amazon Locker","name":"Amazon Locker - Plume"}},
            {"type":"node","id":9,"lat":43.42,"lon":3.70,"tags":{"amenity":"parcel_locker","brand":"Amazon Locker"}},{"type":"node","id":10,"lat":43.43,"lon":3.70,"tags":{"shop":"florist","name":"Fleurs","post_office":"post_partner","post_office:brand":"Pickup;UPS"}},{"type":"node","id":11,"lat":43.44,"lon":3.70,"tags":{"amenity":"parcel_locker"}}]}"""))
        assertEquals(listOf("Amazon Locker - Plume" to "Amazon Locker, casier à colis", "Fleurs" to "Pickup, point relais", "Casier à colis" to "Casier à colis"), Relais.reunir(poste, mondial, autres).drop(3).map { it.nom to it.genre })
        assertEquals("sans leur liste, on garde ceux d'OpenStreetMap", 4, Relais.reunir(poste, emptyList(), autres).size - 1)
    }
}
