package fr.echosystem.maps

import android.Manifest
import android.content.Context
import android.content.Intent
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import fr.echosystem.Position
import fr.echosystem.joliNumero
import fr.echosystem.permis
import fr.echosystem.ui.*
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val RAPIDES = listOf(
    Triple(Icones.Restaurant, "Restaurants", "amenity:restaurant"), Triple(Icones.Cafe, "Cafés", "amenity:cafe"), Triple(Icones.Courses, "Courses", "shop:supermarket"),
    Triple(Icones.Bus, "Arrêts", "arrets"), Triple(Icones.Colis, "Points relais", "colis"), Triple(Icones.Essence, "Essence", "amenity:fuel"), Triple(Icones.Pharmacie, "Pharmacies", "amenity:pharmacy"), Triple(Icones.Parking, "Parkings", "amenity:parking"),
)
private val MODES = mapOf(Mode.VOITURE to Icones.Voiture, Mode.TRANSPORTS to Icones.Bus, Mode.VELO to Icones.Velo, Mode.PIED to Icones.Pied)
/** Les manœuvres de Valhalla. Les autres vont tout droit. */
private val VIRAGES = mapOf(
    4 to Icones.Drapeau, 5 to Icones.Drapeau, 6 to Icones.Drapeau, 9 to Icones.LegerDroite, 10 to Icones.Droite, 11 to Icones.Droite, 12 to Icones.DemiTour, 13 to Icones.DemiTour, 14 to Icones.Gauche, 15 to Icones.Gauche,
    16 to Icones.LegerGauche, 18 to Icones.LegerDroite, 19 to Icones.LegerGauche, 20 to Icones.LegerDroite, 21 to Icones.LegerGauche, 23 to Icones.LegerDroite, 24 to Icones.LegerGauche, 26 to Icones.RondPoint, 27 to Icones.RondPoint,
)
private val Etape.dessin get() = VIRAGES[type] ?: Icones.ToutDroit
private val LARGE = 480.dp

/** Ce que montre la feuille de verre du bas. */
private sealed interface Vue {
    class Liste(val titre: String, val lieux: List<Lieu>) : Vue
    class Fiche(val lieu: Lieu) : Vue
    class Chemin(val vers: Lieu) : Vue
}

internal suspend fun <T> ailleurs(f: () -> T): Result<T> = withContext(Dispatchers.IO) { runCatching(f) }

/** L'accueil d'Echo-maps : la carte partout, et du verre posé dessus. */
@Composable
fun AccueilMaps() {
    val a = LocalActivite.current
    val portee = rememberCoroutineScope()
    val foyer = LocalFocusManager.current
    val champ = remember { FocusRequester() }
    val reperes = rememberReperes()
    val plan = remember { Planisphere(a, reperes) }
    val reglages = remember { a.getSharedPreferences("maps", Context.MODE_PRIVATE) }
    DisposableEffect(plan) {
        a.lifecycle.addObserver(plan.suiveur)
        onDispose { a.lifecycle.removeObserver(plan.suiveur); plan.vue.onDestroy() }
    }
    val nuit = couleurs.nuit
    LaunchedEffect(nuit) { plan.habiller(nuit) }

    var vue by remember { mutableStateOf<Vue?>(null) }
    var liste by remember { mutableStateOf<Vue.Liste?>(null) } // celle où l'on revient
    var texte by remember { mutableStateOf("") }
    var saisie by remember { mutableStateOf(false) }
    var trouves by remember { mutableStateOf<Result<List<Lieu>>?>(null) }
    var depart by remember { mutableStateOf<Lieu?>(null) } // vide : là où l'on est
    var choisirDepart by remember { mutableStateOf<Lieu?>(null) } // la destination du trajet dont on cherche le départ
    var mode by remember { mutableStateOf(Mode.entries[reglages.getInt("mode", 0)]) }
    var trajet by remember { mutableStateOf<Trajet?>(null) }
    var voyages by remember { mutableStateOf<Voyages?>(null) }
    var voyage by remember { mutableStateOf<Voyage?>(null) } // celui dont on lit le détail
    var souci by remember { mutableStateOf<String?>(null) }

    // ---- Où l'on est
    var ici by remember { mutableStateOf<Location?>(null) }
    val permise = remember(a.autorisations) { Position.permise(a) }
    LaunchedEffect(permise) { if (permise) a.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { Position.suivre(a).collect { ici = it } } }
    LaunchedEffect(Unit) { if (!plan.connue && !permise) a.avec(*Position.PERMISSION) { plan.suivre() } }
    fun meSuivre() {
        if (!permise) a.avec(*Position.PERMISSION) { plan.suivre() }
        else if (!Position.allumee(a)) { a.dire("Allume la localisation du téléphone."); a.lancer(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
        else { plan.suivre(); if (ici == null) a.dire("Recherche de ta position…") }
    }

    // ---- Le guidage
    var suivi by remember { mutableStateOf<Suivi?>(null) }
    var etat by remember { mutableStateOf<Suivi.Etat?>(null) }
    val voix = remember { Voix(a) }
    DisposableEffect(voix) { onDispose { voix.fermer() } }
    val recalcul = remember { longArrayOf(0) }
    LaunchedEffect(ici, suivi == null) { if (suivi == null) ici?.let(plan::placer) }
    LaunchedEffect(suivi) {
        val s = suivi ?: return@LaunchedEffect
        val vers = (vue as? Vue.Chemin)?.vers?.point ?: return@LaunchedEffect
        snapshotFlow { ici }.filterNotNull().transformWhile { l ->
            val e = s.avancer(Point(l.longitude, l.latitude), l.accuracy.toDouble(), l.speed.toDouble())
            emit(l to e)
            !e.arrive
        }.collect { (l, e) ->
            etat = e
            // tant qu'on est sur le chemin, la flèche reste sur la route et regarde devant elle
            plan.placer(if (e.ecart < 30) Location(l).apply { longitude = e.ici.lon; latitude = e.ici.lat; bearing = e.cap.toFloat() } else l)
            e.dire?.let(voix::dire)
            val t = SystemClock.elapsedRealtime()
            if (s.perdu && t > recalcul[0]) {
                recalcul[0] = t + 10_000
                launch { ailleurs { Plan.trajet(Point(l.longitude, l.latitude), vers, mode) }.onSuccess { voix.dire("Nouvel itinéraire. ${it.etapes[0].dit}"); trajet = it; plan.tracer(it); suivi = Suivi(it, mode) } }
            }
        }
    }
    fun partir(t: Trajet) = a.avec(*Position.PERMISSION) {
        if (!a.permis(Manifest.permission.ACCESS_FINE_LOCATION)) return@avec a.dire("Pour te guider, Echo-maps a besoin de ta position exacte.")
        a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        plan.guider(mode)
        voix.dire(t.etapes[0].dit)
        suivi = Suivi(t, mode)
    }
    fun arreter() {
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val fini = etat?.arrive == true
        voix.taire()
        suivi = null
        etat = null
        plan.finir()
        if (fini) { vue = null; liste = null; texte = "" } else trajet?.let { plan.cadrer(it.ligne) }
    }

    // ---- Chercher
    LaunchedEffect(texte, saisie) {
        if (!saisie || texte.trim().length < 2) { trouves = null; return@LaunchedEffect }
        delay(220)
        trouves = ailleurs { Plan.chercher(a, texte.trim(), plan.centre, plan.echelle) }
    }
    fun ouvrir(v: Vue?) { foyer.clearFocus(); if (v is Vue.Liste) liste = v; texte = when (v) { is Vue.Liste -> v.titre; is Vue.Fiche -> v.lieu.nom; else -> "" }; vue = v }
    fun choisir(l: Lieu) {
        val vers = choisirDepart ?: return ouvrir(Vue.Fiche(l))
        depart = l
        choisirDepart = null
        ouvrir(Vue.Chemin(vers))
    }
    fun autour(nom: String, tag: String) { portee.launch { val moi = ici?.let { Point(it.longitude, it.latitude) }; ailleurs { when (tag) { "arrets" -> Transports.autour(plan.centre, moi); "colis" -> Relais.autour(plan.centre, moi); else -> Plan.autour(a, tag, plan.centre, moi) } }.onSuccess { ouvrir(Vue.Liste(nom, it)) }.onFailure { a.dire(it.message ?: "Réessaie.") } } }
    fun chercher(q: String, pres: Point = plan.centre, seul: Boolean = false) {
        portee.launch {
            ailleurs { Plan.chercher(a, q, pres, plan.echelle) }
                .onSuccess { l -> if (choisirDepart != null || seul && l.isNotEmpty()) l.firstOrNull()?.let(::choisir) ?: a.dire("Rien trouvé.") else ouvrir(Vue.Liste(q, l)) }.onFailure { a.dire(it.message ?: "Réessaie.") }
        }
    }
    fun quoi(p: Point, nom: String = "") {
        portee.launch { ailleurs { Plan.ici(a, p) }.onSuccess { l -> choisir(if (nom.isEmpty() || nom == l.nom) l else l.copy(nom = nom, genre = "Lieu", cle = "", valeur = "", type = "", id = 0)) }.onFailure { choisir(Lieu(nom.ifEmpty { "Point sur la carte" }, p, "Lieu")) } }
    }
    fun revenir() {
        val v = vue
        val vers = choisirDepart
        when {
            suivi != null -> arreter()
            voyage != null -> voyage = null
            vers != null -> { choisirDepart = null; ouvrir(Vue.Chemin(vers)) }
            saisie -> { foyer.clearFocus(); texte = (v as? Vue.Fiche)?.lieu?.nom ?: (v as? Vue.Liste)?.titre ?: "" }
            v is Vue.Chemin -> ouvrir(Vue.Fiche(v.vers))
            v is Vue.Fiche && liste != null -> ouvrir(liste)
            else -> { liste = null; ouvrir(null) }
        }
    }
    BackHandler(vue != null || saisie || choisirDepart != null, ::revenir)
    SideEffect {
        plan.tenir = { if (suivi == null) quoi(it) }
        plan.toucher = { rang, nom, p, arret ->
            if (saisie && choisirDepart == null) foyer.clearFocus()
            else if (suivi != null) Unit
            else if (rang != null) (vue as? Vue.Liste)?.lieux?.getOrNull(rang)?.let(::choisir)
            else if (nom != null && arret.isNotEmpty()) choisir(Lieu(nom, p, if (arret == "railway") "Gare" else if (arret == "railway:tram_stop") "Arrêt de tram" else "Arrêt de bus", cle = arret.substringBefore(':'), valeur = arret.substringAfter(':', "station")))
            else if (nom != null) portee.launch {
                // la carte ne donne que son nom : la recherche le retrouve à cet endroit
                val l = ailleurs { Plan.chercher(a, nom, p, 17.0) }.getOrNull()?.filter { it.nom == nom }?.minByOrNull { it.point.loin(p) }
                if (l != null && l.point.loin(p) < if (l.cle == "place") 20_000 else 250) choisir(l) else quoi(p, nom)
            }
        }
    }
    // un lieu envoyé par le PC, par un contact ou par une autre appli
    LaunchedEffect(a.demande, plan.style) {
        val g = a.demande?.takeIf { plan.style != null } ?: return@LaunchedEffect
        a.demande = null
        if (suivi != null) return@LaunchedEffect a.dire("Arrête d'abord le guidage.")
        choisirDepart = null
        if (g.cherche.isNotEmpty()) chercher(g.cherche, g.point ?: plan.centre, true) else g.point?.let { quoi(it, g.nom) }
    }

    // ---- Ce que la carte montre
    LaunchedEffect(vue, plan.style) {
        if (plan.style == null) return@LaunchedEffect
        val v = vue
        if (v !is Vue.Chemin) plan.tracer()
        if (v is Vue.Liste) { launch { plan.planter(null) }; if (v.lieux.isNotEmpty()) plan.cadrer(v.lieux.take(12).map { it.point }); plan.semer(v.lieux) }
        else {
            launch { plan.semer(emptyList()) }
            if (v is Vue.Fiche) plan.cadrer(v.lieu.cadre?.let { (o, s, e, n) -> listOf(Point(o, s), Point(e, n)) } ?: listOf(v.lieu.point))
            plan.planter(when (v) { is Vue.Fiche -> v.lieu.point; is Vue.Chemin -> v.vers.point; else -> null })
        }
    }
    LaunchedEffect(vue, mode, depart, permise, plan.style) {
        val v = vue as? Vue.Chemin ?: return@LaunchedEffect
        if (plan.style == null) return@LaunchedEffect
        trajet = null
        voyages = null
        voyage = null
        souci = null
        plan.tracer()
        val de = depart?.point ?: if (!permise) null else withTimeoutOrNull(9000) { snapshotFlow { ici }.filterNotNull().first() }?.let { Point(it.longitude, it.latitude) }
        if (de == null) { souci = if (permise) "Ton téléphone n'arrive pas à se situer. Tu peux choisir un autre départ." else "Autorise la position, ou choisis un autre départ."; return@LaunchedEffect }
        if (mode == Mode.TRANSPORTS) ailleurs { Transports.voyages(de, v.vers.point) }.onSuccess { voyages = it }.onFailure { souci = it.message }
        else ailleurs { Plan.trajet(de, v.vers.point, mode) }.onSuccess { trajet = it; plan.tracer(it); plan.cadrer(it.ligne) }.onFailure { souci = it.message }
    }
    // le trajet qu'on lit, sinon le premier de la liste
    LaunchedEffect(voyage, voyages, plan.style) {
        val v = voyage ?: voyages?.liste?.firstOrNull() ?: return@LaunchedEffect
        plan.tracer(v)
        plan.cadrer(v.troncons.flatMap { it.trace })
    }
    fun plusTard(v: Voyages) {
        val (de, vers) = v.liste[0].troncons[0].trace.firstOrNull() to (vue as? Vue.Chemin)?.vers?.point
        if (de != null && vers != null) portee.launch { ailleurs { Transports.voyages(depart?.point ?: ici?.let { Point(it.longitude, it.latitude) } ?: de, vers, v.suite) }.onSuccess { if (voyages === v) voyages = Voyages(v.liste + it.liste, it.suite) }.onFailure { a.dire(it.message ?: "Réessaie.") } }
    }

    Ecran({ d ->
        val feuille = remember { mutableFloatStateOf(0f) } // sa hauteur
        val bas = with(LocalDensity.current) { WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx() }
        val pousse = animateFloatAsState(if (vue != null || suivi != null) feuille.floatValue else bas, DOUX, label = "pousse")
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().graphicsLayer { translationY = -pousse.value }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
            // la licence des cartes demande cette ligne, toujours visible
            Texte("© OpenStreetMap", Modifier.touche { a.lancer(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright"))) }.background(couleurs.fond.copy(alpha = .5f), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp), Style.mini, couleurs.doux)
            Box(Modifier.weight(1f))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (abs(plan.cap) > 1f && suivi == null) BoutonVerre(d, Icones.Fleche, "Remettre le nord en haut", Modifier.arrivee(x = 80.dp), dessin = Modifier.graphicsLayer { rotationZ = -45f - plan.cap }, teinte = couleurs.verreChamp) { plan.auNord() }
                if (suivi == null) BoutonVerre(d, Icones.Position, "Ma position", Modifier.arrivee(x = 80.dp), 54.dp, if (plan.suit) couleurs.lien else couleurs.texte, couleurs.verreChamp) { meSuivre() }
                else if (!plan.suit) Box(Modifier.arrivee(x = 160.dp)) { BoutonPlein("Recentrer") { plan.guider(mode) } }
            }
        }

        Volet(vue !is Vue.Chemin && suivi == null, true) {
            Column(Modifier.fillMaxSize().statusBarsPadding().imePadding().padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                val g = rememberGoutte()
                Row(Modifier.padding(horizontal = 14.dp).widthIn(max = LARGE).elastique(g).fillMaxWidth().height(56.dp).verre(d, teinte = couleurs.fond.copy(alpha = .62f), goutte = g), verticalAlignment = Alignment.CenterVertically) {
                    val ouvert = saisie || vue != null || choisirDepart != null
                    Icone(if (ouvert) Icones.Retour else Icones.Chercher, if (ouvert) "Retour" else null, Modifier.touche { if (ouvert) revenir() else champ.requestFocus() }.padding(start = 18.dp, end = 12.dp).height(56.dp), if (ouvert) couleurs.texte else couleurs.doux, 22.dp)
                    Champ(
                        texte, { texte = it }, if (choisirDepart != null) "D'où pars-tu ?" else "Chercher un lieu, une adresse", Modifier.weight(1f).focusRequester(champ).onFocusChanged { saisie = it.isFocused },
                        options = KeyboardOptions(imeAction = ImeAction.Search), actions = KeyboardActions(onSearch = { if (texte.isNotBlank()) chercher(texte.trim()) }),
                    )
                    if (texte.isNotEmpty()) Icone(Icones.Croix, "Effacer", Modifier.arrivee(echelle = 0f).touche { texte = ""; if (choisirDepart == null) { liste = null; vue = null }; champ.requestFocus() }.padding(17.dp), couleurs.doux, 22.dp)
                }
                if (saisie) Propositions(d, trouves, choisirDepart != null, { depart = null; val v = choisirDepart!!; choisirDepart = null; ouvrir(Vue.Chemin(v)) }, ::choisir)
                else if (vue == null || vue is Vue.Liste) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp)) {
                    RAPIDES.forEachIndexed { i, (icone, nom, tag) ->
                        Row(Modifier.arrivee(x = (90 + 40 * i).dp).touche { autour(nom, tag) }.verre(d, teinte = couleurs.verreChamp, flou = 2.dp, ombre = 5.dp).padding(start = 12.dp, end = 15.dp).height(40.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                            Icone(icone, null, couleur = couleurs.lien, taille = 18.dp)
                            Texte(nom, style = Style.petit, graisse = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        Volet(vue != null && suivi == null, false) {
            Feuillet(d, vue, Modifier.onSizeChanged { if (suivi == null) feuille.floatValue = it.height.toFloat() }) { v ->
                when (v) {
                    is Vue.Liste -> VueListe(v, ::choisir)
                    is Vue.Fiche -> VueFiche(v.lieu, ici) { depart = null; ouvrir(Vue.Chemin(v.lieu)); if (!permise) a.avec(*Position.PERMISSION) {} }
                    is Vue.Chemin -> VueChemin(
                        v.vers, depart?.nom, mode, trajet, voyages, voyage, souci, { if (it != mode) { reglages.edit().putInt("mode", it.ordinal).apply(); mode = it } },
                        { choisirDepart = v.vers; texte = ""; vue = null; portee.launch { attendre(60); champ.requestFocus() } }, { ouvrir(Vue.Fiche(v.vers)) }, if (depart == null) ::partir else null, { voyage = it }, ::plusTard, plan::cadrer,
                    )
                }
            }
        }

        Volet(suivi != null && etat != null, true) {
            var dernier by remember { mutableStateOf(etat) }
            etat?.let { dernier = it }
            dernier?.let { e ->
                Row(
                    Modifier.statusBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp).widthIn(max = LARGE).fillMaxWidth().verre(d, RoundedCornerShape(30.dp), couleurs.accent.copy(alpha = .84f), 6.dp, 14.dp)
                        .pointerInput(Unit) { detectTapGestures { } }.padding(start = 18.dp, end = 20.dp, top = 16.dp, bottom = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
                ) {
                    key(e.etape) { Icone(e.etape.dessin, null, Modifier.arrivee(x = 40.dp), Color.White, 46.dp) }
                    Column {
                        if (!e.arrive) Texte(Plan.distance(e.dans), style = Style.titre, couleur = Color.White, lignes = 1)
                        // la dernière manœuvre dit « Vous êtes arrivé » : trop tôt tant qu'on roule
                        Texte(if (e.arrive || e.etape.m > 0) e.etape.dit else (vue as? Vue.Chemin)?.vers?.nom ?: "Arrivée", style = Style.nom, couleur = Color.White, lignes = 3)
                    }
                }
            }
        }

        Volet(suivi != null, false) {
            Row(
                Modifier.onSizeChanged { if (suivi != null) feuille.floatValue = it.height.toFloat() }.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp).widthIn(max = LARGE).fillMaxWidth().plaque(d).padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                val e = etat
                Column(Modifier.weight(1f)) {
                    Texte(if (e == null) "Recherche de ta position…" else if (e.arrive) "Tu es arrivé" else Plan.duree(e.duree), style = Style.page, lignes = 1)
                    if (e != null && !e.arrive) Texte("${Plan.distance(e.reste)}, arrivée à ${heure(System.currentTimeMillis() + (e.duree * 1000).toLong())}", style = Style.petit, couleur = couleurs.doux, lignes = 1)
                }
                Rond(if (voix.muette) Icones.Muet else Icones.HautParleur, if (voix.muette) "Remettre la voix" else "Couper la voix") { voix.muette = !voix.muette }
                BoutonPlein(if (e?.arrive == true) "Terminer" else "Arrêter", couleur = if (e?.arrive == true) couleurs.accent else couleurs.rouge, clic = ::arreter)
            }
        }
    }) { AndroidView({ plan.vue }, Modifier.fillMaxSize()) }
}

/** Un morceau d'interface qui entre et sort par le haut ou par le bas de l'écran. */
@Composable
private fun BoxScope.Volet(ouvert: Boolean, haut: Boolean, contenu: @Composable () -> Unit) {
    val y = remember { Animatable(1f) }
    var la by remember { mutableStateOf(false) }
    LaunchedEffect(ouvert) { if (ouvert) { la = true; y.animateTo(0f, DOUX) } else if (la) { y.animateTo(1f, spring(1f, 700f, .002f)); la = false } }
    if (la) Box(Modifier.align(if (haut) Alignment.TopCenter else Alignment.BottomCenter).graphicsLayer { translationY = y.value * if (haut) -240.dp.toPx() else size.height }) { contenu() }
}

/** Le verre d'une feuille posée sur la carte : assez plein pour qu'on y lise. */
@Composable
private fun Modifier.plaque(d: Decor) = verre(d, RoundedCornerShape(32.dp), couleurs.fond.copy(alpha = .68f), 10.dp, 16.dp).pointerInput(Unit) { detectTapGestures { } }

/** La feuille du bas. Elle change de taille avec ce qu'elle montre, et garde la dernière vue pendant qu'elle s'en va. */
@Composable
private fun Feuillet(d: Decor, vue: Vue?, modifier: Modifier, contenu: @Composable ColumnScope.(Vue) -> Unit) {
    var derniere by remember { mutableStateOf(vue) }
    if (vue != null) derniere = vue
    Column(modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp).widthIn(max = LARGE).fillMaxWidth().plaque(d).animateContentSize(spring(.82f, 380f)).padding(10.dp)) {
        derniere?.let { key(it) { Column(Modifier.arrivee(x = 60.dp)) { contenu(it) } } }
    }
}

@Composable
private fun Rond(icone: ImageVector, nom: String, clic: () -> Unit) =
    Box(Modifier.touche(clic = clic).size(48.dp).background(couleurs.lien.copy(alpha = .12f), CircleShape), Alignment.Center) { Icone(icone, nom, couleur = couleurs.lien, taille = 21.dp) }

@Composable
private fun LigneLieu(icone: ImageVector, nom: String, detail: String, loin: Double?, clic: () -> Unit) = Rangee(clic) {
    Box(Modifier.padding(start = 10.dp, end = 13.dp).size(40.dp).background(couleurs.lien.copy(alpha = .12f), CircleShape), Alignment.Center) { Icone(icone, null, couleur = couleurs.lien, taille = 19.dp) }
    Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
        Texte(nom, style = Style.nom, lignes = 1)
        if (detail.isNotEmpty()) Texte(detail, style = Style.petit, couleur = couleurs.doux, lignes = 1)
    }
    if (loin != null) Texte(Plan.distance(loin), Modifier.padding(horizontal = 12.dp), Style.petit, couleurs.doux, 1)
}

@Composable
private fun LigneLieu(l: Lieu, clic: (Lieu) -> Unit) = LigneLieu(l.dessin, l.nom, listOf(l.genre, l.adresse).filter { it.isNotEmpty() }.joinToString(", "), l.loin) { clic(l) }

/** Ce que la recherche propose, sous la barre, pendant qu'on tape. */
@Composable
private fun Propositions(d: Decor, trouves: Result<List<Lieu>>?, depart: Boolean, ici: () -> Unit, choisir: (Lieu) -> Unit) {
    if (trouves == null && !depart) return
    Column(Modifier.padding(horizontal = 14.dp).arrivee(y = (-60).dp).widthIn(max = LARGE).fillMaxWidth().plaque(d).animateContentSize(spring(.82f, 380f)).padding(8.dp)) {
        if (depart) LigneLieu(Icones.Position, "Ma position", "", null, ici)
        trouves?.onSuccess { l ->
            if (l.isEmpty()) Texte("Rien trouvé. Essaie un autre mot, ou une adresse.", Modifier.padding(12.dp), couleur = couleurs.doux)
            LazyColumn { items(l) { LigneLieu(it, choisir) } }
        }?.onFailure { Texte(it.message ?: "Réessaie.", Modifier.padding(12.dp), couleur = couleurs.doux) }
    }
}

@Composable
internal fun hauteurMax() = LocalConfiguration.current.screenHeightDp.dp * .42f

@Composable
private fun ColumnScope.VueListe(v: Vue.Liste, choisir: (Lieu) -> Unit) {
    val l = v.lieux
    Texte(v.titre, Modifier.padding(start = 12.dp, top = 8.dp, bottom = 6.dp), Style.page, lignes = 1)
    if (l.isEmpty()) Texte("Rien trouvé près d'ici. Déplace la carte, puis recommence.", Modifier.padding(horizontal = 12.dp, vertical = 8.dp), couleur = couleurs.doux)
    LazyColumn(Modifier.weight(1f, false).heightIn(max = hauteurMax())) { items(l) { LigneLieu(it, choisir) } }
    if (l.firstOrNull()?.cle == "colis") Texte("Sources : La Poste, Mondial Relay et OpenStreetMap", Modifier.padding(horizontal = 12.dp, vertical = 9.dp), Style.mini, couleurs.doux, 1)
}

@Composable
private fun ColumnScope.VueFiche(l: Lieu, moi: Location?, aller: () -> Unit) {
    val a = LocalActivite.current
    var plus by remember { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(Unit) { plus = ailleurs { Plan.fiche(l) }.getOrDefault(emptyMap()) }
    Texte(l.nom, Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp), Style.page, lignes = 3)
    Texte(l.genre + (moi?.let { ", à ${Plan.distance(l.point.loin(Point(it.longitude, it.latitude)))}" } ?: ""), Modifier.padding(horizontal = 12.dp).padding(top = 1.dp), Style.petit, couleurs.doux, 1)
    Row(Modifier.padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        BoutonPlein("Itinéraire", Modifier.weight(1f), clic = aller)
        Rond(Icones.Partager, "Partager ce lieu") {
            val (lon, lat) = l.point
            a.lancer(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${l.nom}\nhttps://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=17/$lat/$lon"), null))
        }
    }
    if (l.adresse.isNotEmpty()) Renseignement(Icones.Lieu, l.adresse) { a.copier(l.adresse) }
    (plus["opening_hours"]?.let(Plan::horaires) ?: l.horaires.ifEmpty { null })?.let { Renseignement(Icones.Horloge, it) }
    (plus["phone"] ?: plus["contact:phone"])?.substringBefore(';')?.trim()?.let { n -> Renseignement(Icones.Appeler, joliNumero(n)) { a.lancer(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n, null))) } }
    (plus["website"] ?: plus["contact:website"])?.let { s ->
        val u = if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(s)) s else "https://$s"
        Renseignement(Icones.Site, u.substringAfter("://").removePrefix("www.").removeSuffix("/")) { a.lancer(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }
    }
    if (Transports.estArret(l)) Passages(l)
}

@Composable
private fun Renseignement(icone: ImageVector, texte: String, clic: (() -> Unit)? = null) = Rangee({ clic?.invoke() }, Modifier.arrivee(y = 26.dp)) {
    Icone(icone, null, Modifier.padding(13.dp), if (clic == null) couleurs.doux else couleurs.lien, 21.dp)
    Texte(texte, Modifier.weight(1f).padding(top = 10.dp, bottom = 10.dp, end = 12.dp), lignes = 7)
}

/** [partir] : vide quand le départ est ailleurs qu'ici, on ne peut pas y guider. */
@Composable
private fun ColumnScope.VueChemin(
    vers: Lieu, depart: String?, mode: Mode, trajet: Trajet?, voyages: Voyages?, voyage: Voyage?, souci: String?, changer: (Mode) -> Unit, choisirDepart: () -> Unit, fermer: () -> Unit, partir: ((Trajet) -> Unit)?,
    lire: (Voyage?) -> Unit, plusTard: (Voyages) -> Unit, montrer: (List<Point>) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Rangee(choisirDepart) { Icone(Icones.Position, null, Modifier.padding(horizontal = 13.dp, vertical = 9.dp), couleurs.lien, 19.dp); Texte(depart ?: "Ma position", Modifier.weight(1f), Style.nom, lignes = 1); Icone(Icones.Crayon, "Changer le départ", Modifier.padding(horizontal = 12.dp), couleurs.doux, 16.dp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Icone(Icones.Lieu, null, Modifier.padding(horizontal = 13.dp, vertical = 9.dp), couleurs.lien, 19.dp); Texte(vers.nom, Modifier.weight(1f), Style.nom, lignes = 1) }
        }
        Icone(Icones.Croix, "Fermer l'itinéraire", Modifier.touche(clic = fermer).padding(13.dp), couleurs.doux, 22.dp)
    }
    // les façons d'y aller : une goutte de couleur glisse de l'une à l'autre
    val x = animateFloatAsState(mode.ordinal.toFloat(), DOUX, label = "mode")
    Box(Modifier.padding(horizontal = 6.dp, vertical = 8.dp).fillMaxWidth().background(couleurs.lien.copy(alpha = .1f), CircleShape)) {
        Box(Modifier.fillMaxWidth(1f / Mode.entries.size).graphicsLayer { translationX = x.value * size.width }.padding(4.dp).height(42.dp).gel(couleurs.accent))
        Row {
            for (m in Mode.entries) Box(Modifier.weight(1f).touche { changer(m) }.height(50.dp).semantics { selected = m == mode }, Alignment.Center) { Icone(MODES.getValue(m), m.nom, couleur = if (m == mode) Color.White else couleurs.texte, taille = 22.dp) }
        }
    }
    if (voyage != null) DetailVoyage(voyage, vers.nom, { lire(null) }, montrer)
    else if (voyages != null) ListeVoyages(voyages.liste, lire, if (voyages.suite.isEmpty()) null else ({ plusTard(voyages) }))
    else if (trajet == null) Texte(souci ?: if (mode == Mode.TRANSPORTS) "Recherche des horaires…" else "Recherche du chemin…", Modifier.padding(horizontal = 12.dp, vertical = 12.dp), couleur = couleurs.doux)
    else {
        Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 6.dp).arrivee(y = 40.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Texte(Plan.duree(trajet.s), style = Style.page, graisse = FontWeight.Bold)
                Texte("${Plan.distance(trajet.m)}, arrivée à ${heure(System.currentTimeMillis() + (trajet.s * 1000).toLong())}", style = Style.petit, couleur = couleurs.doux, lignes = 2)
            }
            if (partir != null) BoutonPlein("Démarrer") { partir(trajet) }
        }
        LazyColumn(Modifier.heightIn(max = hauteurMax() * .5f).arrivee(y = 60.dp)) {
            items(trajet.etapes) { e ->
                Rangee({ montrer(listOf(trajet.ligne[e.rang])) }) {
                    Icone(e.dessin, null, Modifier.padding(12.dp), couleurs.lien, 21.dp)
                    Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
                        Texte(e.dit, style = Style.petit)
                        if (e.m > 0) Texte(Plan.distance(e.m), style = Style.mini, couleur = couleurs.doux)
                    }
                }
            }
        }
    }
}

/** La voix du téléphone, en français. La musique baisse pendant qu'elle parle. */
@Stable
private class Voix(ctx: Context) {
    private val reglages = ctx.getSharedPreferences("maps", Context.MODE_PRIVATE)
    private val son = ctx.getSystemService(AudioManager::class.java)
    private val usage = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val baisser = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(usage).build()
    private var prete = false
    private var attend: String? = null // ce qu'on a demandé avant qu'elle soit prête
    private var parole: TextToSpeech? = null
    private var coupee by mutableStateOf(reglages.getBoolean("muette", false))
    var muette: Boolean
        get() = coupee
        set(v) { coupee = v; reglages.edit().putBoolean("muette", v).apply(); if (v) taire() }

    init {
        parole = TextToSpeech(ctx) { r ->
            val p = parole
            if (r != TextToSpeech.SUCCESS || p == null) return@TextToSpeech
            p.language = Locale.FRANCE
            p.setAudioAttributes(usage)
            p.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { son.abandonAudioFocusRequest(baisser) }
                override fun onStop(id: String?, coupee: Boolean) { son.abandonAudioFocusRequest(baisser) }
                @Deprecated("remplacée") override fun onError(id: String?) { son.abandonAudioFocusRequest(baisser) }
            })
            prete = true
            attend?.let(::dire)
        }
    }

    fun dire(t: String) {
        if (coupee) return
        if (BuildConfig.ESSAI) Log.i("Echo", "voix : $t")
        if (!prete) { attend = t; return }
        attend = null
        son.requestAudioFocus(baisser)
        parole?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "guide")
    }

    fun taire() { attend = null; parole?.stop() }
    fun fermer() { parole?.shutdown() }
}
