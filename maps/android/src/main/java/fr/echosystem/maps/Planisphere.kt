package fr.echosystem.maps

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.location.Location
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import fr.echosystem.ui.DOUX
import fr.echosystem.ui.Icones
import fr.echosystem.ui.REBOND
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponent
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.OnLocationCameraTransitionListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style as StyleCarte
import org.maplibre.android.style.expressions.Expression.coalesce
import org.maplibre.android.style.expressions.Expression.color
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.iconTranslate
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point as PointGeo

/** Le dessin de chaque genre de lieu, comme sur le PC (maps.js). */
private val GENRES = mapOf(
    "amenity:restaurant" to Icones.Restaurant, "amenity:fast_food" to Icones.Restaurant, "amenity:cafe" to Icones.Cafe, "amenity:bar" to Icones.Cafe, "amenity:pub" to Icones.Cafe,
    "shop" to Icones.Courses, "amenity:fuel" to Icones.Essence, "amenity:pharmacy" to Icones.Pharmacie, "amenity:hospital" to Icones.Pharmacie, "amenity:doctors" to Icones.Pharmacie,
    "amenity:parking" to Icones.Parking, "tourism:hotel" to Icones.Hotel, "colis" to Icones.Colis, "arret:BUS" to Icones.Bus, "arret:TRAM" to Icones.Tram, "arret:METRO" to Icones.Train, "arret:TRAIN" to Icones.Train, "arret:BATEAU" to Icones.Bateau,
    "highway:bus_stop" to Icones.Bus, "amenity:bus_station" to Icones.Bus, "railway:tram_stop" to Icones.Tram, "railway" to Icones.Train,
)
private val DESSINS = (listOf(Icones.Lieu) + GENRES.values).distinct()
internal val Lieu.dessin: ImageVector get() = GENRES["$cle:$valeur"] ?: GENRES[cle] ?: Icones.Lieu

/** Les arrêts dessinés sur la carte (« kind » dans les carreaux), tels qu'OpenStreetMap les nomme. */
private val ARRETS = mapOf("bus_stop" to "highway:bus_stop", "tram_stop" to "railway:tram_stop", "station" to "railway", "halt" to "railway")

private val LILAS = Color(0xFFA566FF)
private val VIOLET = Color(0xFF7438F6)

/** Les repères, dessinés une fois pour toutes : une pastille par genre de lieu, et la goutte plantée sur le lieu choisi. */
@Composable
internal fun rememberReperes(): Map<String, Bitmap> {
    val densite = LocalDensity.current
    val traits = DESSINS.map { rememberVectorPainter(it) }
    fun peindre(l: Float, h: Float, dessin: DrawScope.() -> Unit) = with(densite) { Size(l.dp.toPx(), h.dp.toPx()) }.let { t ->
        ImageBitmap(t.width.toInt(), t.height.toInt()).also { CanvasDrawScope().draw(densite, LayoutDirection.Ltr, Canvas(it), t, dessin) }.asAndroidBitmap()
    }
    return remember(densite) {
        traits.withIndex().associate { (i, p) ->
            "dessin$i" to peindre(38f, 38f) {
                drawCircle(Color(0x331B2A44), 18.dp.toPx(), center + Offset(0f, 1.dp.toPx()))
                drawCircle(Color.White, 17.dp.toPx())
                drawCircle(Brush.verticalGradient(listOf(LILAS, VIOLET)), 14.6.dp.toPx())
                val c = 16.dp.toPx()
                translate(center.x - c / 2, center.y - c / 2) { with(p) { draw(Size(c, c), colorFilter = ColorFilter.tint(Color.White)) } }
            }
        } + ("cible" to peindre(40f, 45f) {
            val r = 17.dp.toPx()
            val o = Offset(center.x, 20.dp.toPx())
            val goutte = Path().apply { CornerRadius(r).let { k -> addRoundRect(RoundRect(Rect(o, r), k, k, CornerRadius(4.dp.toPx()), k)) } }
            rotate(45f, o) { drawPath(goutte, Brush.linearGradient(listOf(Color(0xFFECB4FF), LILAS, VIOLET), o - Offset(r, r), o + Offset(r, r))) }
            drawCircle(Color.White, 6.dp.toPx(), o)
        })
    }
}

/** La carte elle-même, et ce qu'on y dessine. Les morceaux de verre posés dessus sont dans Maps.kt. */
@SuppressLint("MissingPermission") // on lui donne la position, elle ne la demande jamais
@Stable
internal class Planisphere(private val a: MapsActivity, private val reperes: Map<String, Bitmap>) {
    private val garde = a.getSharedPreferences("maps", Context.MODE_PRIVATE)
    private val dp = a.resources.displayMetrics.density
    /** Faux la toute première fois : on n'a encore rien regardé. */
    val connue = garde.contains("zoom")
    val vue: MapView
    private var carte: MapLibreMap? = null
    private var noms = emptyArray<String>()
    private var moi: Location? = null

    /** Change quand la carte est prête, et quand elle passe du jour à la nuit : il faut alors y remettre ses repères. */
    var style: StyleCarte? by mutableStateOf(null)
        private set
    /** Elle suit la position, tant qu'on ne la pousse pas du doigt. */
    var suit by mutableStateOf(false)
        private set
    /** De combien elle est tournée, en degrés. */
    var cap by mutableFloatStateOf(0f)
        private set
    /** On a touché une pastille, un nom écrit sur la carte, ou rien. arret : son genre dans OpenStreetMap, si c'est un arrêt ou une gare. */
    var toucher: (rang: Int?, nom: String?, ici: Point, arret: String) -> Unit = { _, _, _, _ -> }
    var tenir: (Point) -> Unit = {}

    init {
        MapLibre.getInstance(a)
        // la France, la première fois
        val depart = CameraPosition.Builder().target(LatLng(garde.getFloat("lat", 46.6f).toDouble(), garde.getFloat("lon", 2.6f).toDouble())).zoom(garde.getFloat("zoom", 4.8f).toDouble()).build()
        // en « texture », la carte se dessine avec le reste de la page : le verre peut la courber
        vue = MapView(a, MapLibreMapOptions.createFromAttributes(a).textureMode(true).camera(depart).maxZoomPreference(19.5).logoEnabled(false).attributionEnabled(false).compassEnabled(false))
        vue.onCreate(null)
        vue.getMapAsync { c ->
            carte = c
            vue.contentDescription = "Carte"
            c.addOnMapClickListener { p -> trouver(c, p); true }
            c.addOnMapLongClickListener { p -> tenir(p.point()); true }
            c.addOnCameraMoveListener { cap = c.cameraPosition.bearing.toFloat() }
            c.addOnCameraIdleListener { c.cameraPosition.run { target?.let { garde.edit().putFloat("lat", it.latitude.toFloat()).putFloat("lon", it.longitude.toFloat()).putFloat("zoom", zoom.toFloat()).apply() } } }
            habille?.let(::habiller)
        }
    }

    val suiveur = LifecycleEventObserver { _, e ->
        when (e) { Lifecycle.Event.ON_START -> vue.onStart(); Lifecycle.Event.ON_RESUME -> vue.onResume(); Lifecycle.Event.ON_PAUSE -> vue.onPause(); Lifecycle.Event.ON_STOP -> vue.onStop(); else -> Unit }
    }

    private var habille: Boolean? = null
    fun habiller(nuit: Boolean) {
        habille = nuit
        val c = carte ?: return
        style = null
        val s = a.assets.open(if (nuit) "carte/nuit.json" else "carte/jour.json").use { it.readBytes().decodeToString() }
        c.setStyle(StyleCarte.Builder().fromJson(s.replace(Plan.CARREAUX, Plan.adresse(Plan.CARREAUX)))) { f ->
            for ((nom, i) in reperes) f.addImage(nom, i)
            f.addSource(GeoJsonSource("trajet"))
            for ((id, couleur, k) in listOf(Triple("trajet-bord", if (nuit) Color(0xFF0B0D11) else Color.White, 1.55f), Triple("trajet-ligne", if (nuit) Color(0xFF8F6BFF) else VIOLET, 1f)))
                f.addLayerBelow(LineLayer(id, "trajet").withProperties(lineCap("round"), lineJoin("round"), lineColor(if (id == "trajet-ligne") coalesce(get("couleur"), color(couleur.toArgb())) else color(couleur.toArgb())), lineWidth(interpolate(linear(), zoom(), stop(8, 4 * k), stop(14, 7 * k), stop(18, 15 * k)))), "slot-below-symbols")
            f.addSource(GeoJsonSource("pastilles"))
            f.addLayer(SymbolLayer("pastilles", "pastilles").withProperties(iconImage(get("dessin")), iconAllowOverlap(true), iconIgnorePlacement(true)))
            f.addSource(GeoJsonSource("cible"))
            f.addLayer(SymbolLayer("cible", "cible").withProperties(iconImage("cible"), iconAnchor("bottom"), iconAllowOverlap(true), iconIgnorePlacement(true)).apply { iconTranslateTransition = TransitionOptions(0, 0) })
            noms = f.layers.map { it.id }.filter { Regex("^(poi-|symbol-transit|label-place)").containsMatchIn(it) }.toTypedArray()
            c.locationComponent.run {
                if (!isLocationComponentActivated) {
                    val o = LocationComponentOptions.builder(a).trackingGesturesManagement(true).build()
                    activateLocationComponent(LocationComponentActivationOptions.builder(a, f).useDefaultLocationEngine(false).locationComponentOptions(o).build())
                    isLocationComponentEnabled = true
                    renderMode = RenderMode.COMPASS
                    addOnCameraTrackingChangedListener(object : OnCameraTrackingChangedListener {
                        override fun onCameraTrackingDismissed() { suit = false }
                        override fun onCameraTrackingChanged(mode: Int) { suit = mode != CameraMode.NONE }
                    })
                }
            }
            moi?.let(::placer)
            style = f
        }
    }

    private fun LatLng.point() = Point(longitude, latitude)
    val centre get() = carte?.cameraPosition?.target?.point() ?: Point(2.6, 46.6)
    val echelle get() = carte?.cameraPosition?.zoom ?: 5.0

    private fun trouver(c: MapLibreMap, p: LatLng) {
        val e = c.projection.toScreenLocation(p)
        val r = 14 * dp
        val zone = RectF(e.x - r, e.y - r, e.x + r, e.y + r)
        c.queryRenderedFeatures(zone, "pastilles").firstOrNull()?.let { return toucher(it.getNumberProperty("rang").toInt(), null, p.point(), "") }
        val f = c.queryRenderedFeatures(zone, *noms).firstOrNull { it.hasNonNullValueForProperty("name") }
        toucher(null, f?.getStringProperty("name"), (f?.geometry() as? PointGeo)?.let { Point(it.longitude(), it.latitude()) } ?: p.point(), ARRETS[f?.takeIf { it.hasNonNullValueForProperty("kind") }?.getStringProperty("kind")].orEmpty())
    }

    // ---- Ce qu'on y pose

    private fun poser(source: String, l: List<Feature>) { style?.getSourceAs<GeoJsonSource>(source)?.setGeoJson(FeatureCollection.fromFeatures(l)) }
    private fun geo(p: Point) = PointGeo.fromLngLat(p.lon, p.lat)

    private fun trait(l: List<Point>) = Feature.fromGeometry(LineString.fromLngLats(l.map(::geo)))
    fun tracer() = poser("trajet", emptyList())
    fun tracer(t: Trajet) = poser("trajet", listOf(trait(t.ligne)))
    /** Chaque ligne dans sa couleur, la marche en gris. */
    fun tracer(v: Voyage) = poser("trajet", v.troncons.filter { it.trace.size > 1 }.map { t -> trait(t.trace).apply { t.couleur?.let { addStringProperty("couleur", "#%06X".format(it.toArgb() and 0xFFFFFF)) } } })

    /** Une pastille par lieu. Elles grossissent en rebondissant. */
    suspend fun semer(l: List<Lieu>) {
        poser("pastilles", l.mapIndexed { i, x -> Feature.fromGeometry(geo(x.point)).apply { addNumberProperty("rang", i); addStringProperty("dessin", "dessin${DESSINS.indexOf(x.dessin)}") } })
        val c = style?.getLayerAs<SymbolLayer>("pastilles") ?: return
        if (l.isNotEmpty()) animate(0f, 1f, animationSpec = REBOND) { k, _ -> c.setProperties(iconSize(maxOf(0f, k))) }
    }

    /** La goutte tombe du ciel et se plante sur le lieu choisi. */
    suspend fun planter(p: Point?) {
        poser("cible", listOfNotNull(p?.let { Feature.fromGeometry(geo(it)) }))
        val c = style?.getLayerAs<SymbolLayer>("cible") ?: return
        if (p != null) animate(-420f, 0f, animationSpec = DOUX) { y, _ -> c.setProperties(iconTranslate(arrayOf(0f, y))) }
    }

    /** Montre tous ces points, entre la barre du haut et la feuille du bas. */
    fun cadrer(l: List<Point>) {
        val c = carte ?: return
        moteur?.cameraMode = CameraMode.NONE
        val milieu = Point((l.minOf { it.lon } + l.maxOf { it.lon }) / 2, (l.minOf { it.lat } + l.maxOf { it.lat }) / 2)
        val pas = .0016 // autour d'un seul point, on garde le quartier
        val bords = LatLngBounds.from((l.maxOf { it.lat }).coerceIn(milieu.lat + pas, 85.0), maxOf(l.maxOf { it.lon }, milieu.lon + pas), l.minOf { it.lat }.coerceIn(-85.0, milieu.lat - pas), minOf(l.minOf { it.lon }, milieu.lon - pas))
        val h = vue.height
        c.animateCamera(CameraUpdateFactory.newLatLngBounds(bords, 0.0, 0.0, (44 * dp).toInt(), minOf(150 * dp, h * .2f).toInt(), (44 * dp).toInt(), (h * .54f).toInt()), 900)
    }

    fun auNord() { carte?.animateCamera(CameraUpdateFactory.bearingTo(0.0), 600) }

    // ---- Suivre

    private val moteur: LocationComponent? get() = carte?.locationComponent?.takeIf { it.isLocationComponentActivated }

    fun placer(l: Location) { moi = l; moteur?.forceLocationUpdate(l) }

    fun suivre() { moteur?.setCameraMode(CameraMode.TRACKING, 800, maxOf(echelle, 16.0), 0.0, 0.0, null) }

    /** La carte se penche et tourne avec la route, le véhicule en bas de l'écran. */
    fun guider(mode: Mode) {
        val m = moteur ?: return
        m.renderMode = RenderMode.GPS
        m.setCameraMode(CameraMode.TRACKING_GPS, 1000, when (mode) { Mode.VOITURE -> 16.8; Mode.VELO -> 17.2; else -> 17.8 }, null, 52.0, object : OnLocationCameraTransitionListener {
            override fun onLocationCameraTransitionFinished(mode: Int) = m.paddingWhileTracking(doubleArrayOf(0.0, vue.height * .34, 0.0, 0.0))
            override fun onLocationCameraTransitionCanceled(mode: Int) = Unit
        })
    }

    fun finir() {
        val c = carte ?: return
        moteur?.run { cameraMode = CameraMode.NONE; renderMode = RenderMode.COMPASS }
        c.easeCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(c.cameraPosition).tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0).build()), 700)
    }
}
