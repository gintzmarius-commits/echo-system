package fr.echosystem.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import fr.echosystem.EchoService
import fr.echosystem.Element
import fr.echosystem.Fichiers
import fr.echosystem.GalerieActivity
import fr.echosystem.Medias
import fr.echosystem.SurPC
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Une case de la galerie : le jour, ou une photo et son rang. */
private class Case(val cle: String, val jour: String?, val nombre: Int, val e: Element?, val rang: Int)

/** Range par jour. Quand les photos sont petites, par mois : sinon il n'y aurait que des titres. */
private fun ranger(l: List<Element>, parMois: Boolean): List<Case> {
    val r = ArrayList<Case>(l.size + l.size / 8)
    var i = 0
    while (i < l.size) {
        val titre = if (parMois) moisDe(l[i].date) else jourDe(l[i].date)
        var j = i
        while (j < l.size && (if (parMois) moisDe(l[j].date) == titre else memeJour(l[i].date, l[j].date))) j++
        r += Case("jour ${l[i].chemin}", titre, j - i, null, -1)
        for (k in i until j) r += Case(l[k].chemin, null, 0, l[k], k)
        i = j
    }
    return r
}

/** Lit les photos d'un appareil. Celles du PC arrivent par paquets, pour montrer les premières tout de suite. */
private suspend fun lirePhotos(a: GalerieActivity, ou: String) {
    if (ou == "tel") { a.photos[ou] = withContext(Dispatchers.IO) { Fichiers.galerie(a) }; return }
    val l = ArrayList<Element>()
    do {
        val p = elements(a, ou, "galerie", JSONObject().put("de", l.size).put("n", 400))
        l += p
        if (l.size > (a.photos[ou]?.size ?: 0) || p.size < 400) a.photos[ou] = l.toList()
    } while (p.size == 400)
}

@Composable
fun AccueilGalerie() {
    val a = LocalActivite.current as GalerieActivity
    val permis = remember(a.autorisations) { Fichiers.photosPermises(a) }
    var ou by rememberSaveable { mutableStateOf("tel") }
    var albums by rememberSaveable { mutableStateOf(false) }
    var erreur by remember { mutableStateOf("") }
    val etat = rememberLazyGridState()
    val portee = rememberCoroutineScope()
    LaunchedEffect(permis, ou, a.autorisations) { if (permis || ou == "pc") runCatching { lirePhotos(a, ou) }.onSuccess { erreur = "" }.onFailure { erreur = it.message ?: "" } }
    BackHandler(albums) { albums = false }
    val pied: @Composable BoxScope.(Decor) -> Unit = { d ->
        Row(Modifier.align(Alignment.BottomCenter).arrivee(y = 110.dp).navigationBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp)) {
            Bascule(d, listOf("Photos", "Albums"), if (albums) 1 else 0) { albums = it == 1 }
            BoutonVerre(d, if (ou == "tel") Icones.Ordinateur else Icones.Telephone, if (ou == "tel") "Voir les photos du PC" else "Voir celles de ce téléphone", taille = 54.dp) { ou = if (ou == "tel") "pc" else "tel"; portee.launch { etat.scrollToItem(0) } }
        }
    }
    val l = a.photos[ou]
    if (ou == "tel" && !permis) Ecran({ d -> pied(d) }) {
        Invitation(Icones.Albums, "Tes photos, ici et sur ton PC", "Autorise l'accès aux photos et aux vidéos pour les voir. Elles ne vont que sur ton PC, quand il est relié.", "Autoriser") { a.avec(*Fichiers.PHOTOS) {} }
    }
    else if (albums) PageAlbums(ou, l.orEmpty(), pied)
    else GrillePhotos(ou, l, if (ou == "tel") "Galerie" else "Sur ton PC", etat, false, erreur, pied)
    a.vue?.let { p -> Visionneuse(p, null) { a.vue = null; if (a.photos.isEmpty()) a.finish() } }
}

/** Deux choix ou plus dans une pièce de verre : une goutte de couleur glisse de l'un à l'autre. */
@Composable
internal fun Bascule(d: Decor, noms: List<String>, ici: Int, choisir: (Int) -> Unit) {
    val x = animateFloatAsState(ici.toFloat(), DOUX, label = "bascule")
    val large = 104.dp
    Box(Modifier.height(54.dp).verre(d, teinte = couleurs.verreChamp, flou = 4.5.dp)) {
        Box(Modifier.graphicsLayer { translationX = x.value * large.toPx() }.padding(5.dp).size(large, 44.dp).gel(couleurs.accent.copy(alpha = .9f)))
        Row(Modifier.padding(5.dp)) {
            noms.forEachIndexed { i, n ->
                Box(Modifier.touche { choisir(i) }.semantics { selected = i == ici }.size(large, 44.dp), Alignment.Center) { Texte(n, style = Style.petit, couleur = if (i == ici) Color.White else couleurs.texte, graisse = FontWeight.SemiBold, lignes = 1) }
            }
        }
    }
}

/** La frise des photos. Deux doigts changent leur taille ; un appui long en choisit. [retour] : dans un album. */
@Composable
internal fun GrillePhotos(ou: String, l: List<Element>?, titre: String, etat: LazyGridState, retour: Boolean, erreur: String, pied: @Composable BoxScope.(Decor) -> Unit) {
    val a = LocalActivite.current as GalerieActivity
    val portee = rememberCoroutineScope()
    var colonnes by rememberSaveable { mutableIntStateOf(4) }
    val pince = remember { Animatable(1f) }
    val cases = remember(l, colonnes > 5) { ranger(l.orEmpty(), colonnes > 5) }
    var choisis by remember { mutableStateOf(emptySet<Element>()) }
    var jeter by remember { mutableStateOf(false) }
    var ici by remember { mutableIntStateOf(-1) }
    var depart by remember { mutableStateOf<Rect?>(null) }
    val places = remember { HashMap<String, LayoutCoordinates>() }
    val marges = margesPage(92.dp, if (retour) 78.dp else 0.dp)
    BackHandler(choisis.isNotEmpty()) { choisis = emptySet() }

    fun supprimer(s: List<Element>) {
        fun fini() { a.photos[ou] = a.photos[ou].orEmpty() - s.toSet(); choisis = emptySet(); ici = minOf(ici, l.orEmpty().size - s.size - 1) }
        if (ou == "tel" && !Fichiers.permis(a) && Build.VERSION.SDK_INT >= 30) a.jeter(s.mapNotNull { Fichiers.adresse(it.chemin) }) { fini() }
        else portee.tenter(a) { geste(a, ou, "supprimer", JSONObject().put("chemins", JSONArray(s.map { it.chemin }))); fini() }
    }
    fun envoyer(s: List<Element>) = portee.tenter(a) { withContext(Dispatchers.IO) { SurPC.transferer(a, ou, s.map { it.chemin }) }; a.dire(if (ou == "tel") "Arrivé dans les téléchargements de ton PC" else "Arrivé dans les téléchargements de ce téléphone") }

    Ecran({ d ->
        Voile(if (retour) 74.dp else 18.dp)
        if (retour || choisis.isNotEmpty()) Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            BoutonVerre(d, if (choisis.isEmpty()) Icones.Retour else Icones.Croix, if (choisis.isEmpty()) "Retour" else "Ne plus rien choisir") { if (choisis.isEmpty()) a.pile.fermer() else choisis = emptySet() }
            Box(Modifier.weight(1f), Alignment.Center) { Box(Modifier.height(50.dp).verre(d).padding(horizontal = 20.dp), Alignment.Center) { Texte(if (choisis.isEmpty()) titre else "${choisis.size} choisie${if (choisis.size > 1) "s" else ""}", style = Style.nom, graisse = FontWeight.SemiBold, lignes = 1) } }
            Box(Modifier.size(50.dp))
        }
        if (cases.size > 80) Curseur(d, etat, cases, marges)
        if (choisis.isEmpty()) pied(d)
        else BarreGestes(d) {
            if (EchoService.connecte) Geste(if (ou == "tel") Icones.Ordinateur else Icones.Telephone, if (ou == "tel") "Vers le PC" else "Vers ici") { envoyer(choisis.toList()); choisis = emptySet() }
            Geste(Icones.Partager, "Partager") { val c = choisis.map { it.piece(ou) }; portee.tenter(a) { a.lancer(withContext(Dispatchers.IO) { Medias.partager(a, c) }) } }
            Geste(Icones.Poubelle, "Supprimer", couleurs.rouge) { if (ou == "tel" && !Fichiers.permis(a) && Build.VERSION.SDK_INT >= 30) supprimer(choisis.toList()) else jeter = true }
        }
        Feuille(d, jeter, { jeter = false }) {
            val n = if (ici >= 0) 1 else choisis.size
            Question(if (n > 1) "Supprimer ces $n éléments ?" else "Supprimer cette photo ?", if (ou == "tel") "Tu pourras la retrouver trente jours dans la corbeille de Fichiers." else "Tu pourras la retrouver dans la corbeille de ton PC.", "Supprimer", { jeter = false }, true) { supprimer(choisis.toList()) }
        }
        val e = l?.getOrNull(ici)
        if (e != null) Visionneuse(e.piece(ou), depart, gestes = { g ->
            if (EchoService.connecte) BoutonVerre(g, if (ou == "tel") Icones.Ordinateur else Icones.Telephone, if (ou == "tel") "Envoyer sur le PC" else "Enregistrer sur ce téléphone", taille = 54.dp) { envoyer(listOf(e)) }
            BoutonVerre(g, Icones.Partager, "Partager", taille = 54.dp) { portee.tenter(a) { a.lancer(withContext(Dispatchers.IO) { Medias.partager(a, e.piece(ou)) }) } }
            BoutonVerre(g, Icones.Poubelle, "Supprimer", taille = 54.dp) { supprimer(listOf(e)); a.dire("Mise à la corbeille") }
        }, avant = l.getOrNull(ici - 1)?.piece(ou), apres = l.getOrNull(ici + 1)?.piece(ou), changer = { s ->
            ici += s
            // la grille suit derrière, pour que la photo rentre dans sa case en se fermant
            portee.launch {
                val c = cases.indexOfFirst { it.rang == ici }
                if (etat.layoutInfo.visibleItemsInfo.none { it.index == c }) etat.scrollToItem(maxOf(0, c - colonnes))
                attendre(60)
                depart = l.getOrNull(ici)?.let { places[it.chemin] }?.takeIf { it.isAttached }?.boundsInRoot()
            }
        }) { ici = -1 }
    }) {
        LazyVerticalGrid(
            GridCells.Fixed(colonnes),
            Modifier.fillMaxSize().graphicsLayer { scaleX = pince.value; scaleY = pince.value }.pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(false, PointerEventPass.Initial)
                    var z = 1f
                    do {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.changes.count { it.pressed } > 1) {
                            z *= e.calculateZoom()
                            e.changes.forEach { it.consume() }
                            if (z > 1.28f && colonnes > 2) { colonnes--; z = 1f } else if (z < .78f && colonnes < 8) { colonnes++; z = 1f }
                            portee.launch { pince.snapTo(1f + (z - 1f) * .25f) }
                        }
                    } while (e.changes.any { it.pressed })
                    portee.launch { pince.animateTo(1f, REBOND) }
                }
            },
            etat, marges, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (!retour) item(span = { GridItemSpan(maxLineSpan) }) { Texte(titre, Modifier.padding(start = 24.dp, top = 22.dp, bottom = 4.dp), Style.titre) }
            items(cases, { it.cle }, { if (it.e == null) GridItemSpan(maxLineSpan) else GridItemSpan(1) }, { if (it.e == null) 0 else 1 }) { c ->
                val place = Modifier.animateItem(null, spring(.8f, 380f, androidx.compose.ui.unit.IntOffset(1, 1)), null)
                if (c.e == null) Row(place.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
                    Texte(c.jour!!, style = Style.nom, graisse = FontWeight.SemiBold)
                    Texte("${c.nombre}", style = Style.petit, couleur = couleurs.doux)
                }
                else Vignette(c.e, ou, c.e in choisis, choisis.isNotEmpty(), place, places, { choisis = choisis + c.e }) { r ->
                    if (choisis.isEmpty()) { depart = r; ici = c.rang } else choisis = if (c.e in choisis) choisis - c.e else choisis + c.e
                }
            }
        }
        if (erreur.isNotEmpty() && l.isNullOrEmpty()) Invitation(Icones.Ordinateur, "Les photos de ton PC", erreur)
        else if (l != null && l.isEmpty()) Invitation(Icones.Albums, "Aucune photo", if (ou == "tel") "Celles que tu prendras arriveront ici." else "Celles des dossiers Images et Vidéos de ton PC se montrent ici.")
    }
}

@Composable
private fun Vignette(e: Element, ou: String, choisi: Boolean, choix: Boolean, modifier: Modifier, places: HashMap<String, LayoutCoordinates>, tenir: () -> Unit, clic: (Rect?) -> Unit) {
    val i = image(e.piece(ou).id, 384)
    val k = animateFloatAsState(if (choisi) 1f else 0f, REBOND, label = "choisi")
    val video = e.type.startsWith("video/")
    Box(
        modifier.touche(enfonce = .95f, tenir = tenir) { clic(places[e.chemin]?.takeIf { it.isAttached }?.boundsInRoot()) }.onGloballyPositioned { places[e.chemin] = it }
            .semantics { contentDescription = (if (video) "Vidéo" else "Photo") + " du ${jourDe(e.date)}"; if (choix) selected = choisi }.aspectRatio(1f),
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { val s = 1f - .14f * k.value; scaleX = s; scaleY = s; clip = true; shape = RoundedCornerShape((3 + 15 * k.value.coerceAtLeast(0f)).dp) }.background(couleurs.carte)) {
            if (i != null) Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (video) Row(Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(CircleShape).background(Color(0x8C000000)).padding(horizontal = 7.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Icone(Icones.LirePlein, null, couleur = Color.White, taille = 9.dp)
                if (e.duree > 0) Texte(chrono(e.duree / 1000), Modifier.padding(start = 4.dp), Style.mini, Color.White, 1)
            }
        }
        if (choix) Canvas(Modifier.align(Alignment.TopEnd).padding(7.dp).size(23.dp)) {
            drawCircle(Color(0x66000000))
            drawCircle(Color.White, size.minDimension / 2 - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx()))
            drawCircle(Color(0xFF7438F6), (size.minDimension / 2 - 1.dp.toPx()) * k.value.coerceAtLeast(0f))
        }
    }
}

/** Une poignée au bord de l'écran : on la tire, et une goutte de verre dit à quel mois on est. */
@Composable
private fun BoxScope.Curseur(d: Decor, etat: LazyGridState, cases: List<Case>, marges: PaddingValues) {
    val portee = rememberCoroutineScope()
    var haut by remember { mutableIntStateOf(1) }
    var tenu by remember { mutableStateOf(false) }
    var y by remember { mutableFloatStateOf(0f) }
    val part by remember(cases) { derivedStateOf { (etat.firstVisibleItemIndex.toFloat() / maxOf(1, cases.size - etat.layoutInfo.visibleItemsInfo.size)).coerceIn(0f, 1f) } }
    val dehors = animateFloatAsState(if (tenu || etat.isScrollInProgress) 0f else 1f, spring(1f, 240f), label = "curseur")
    val dp = LocalDensity.current
    fun course() = maxOf(1f, haut - with(dp) { 54.dp.toPx() })
    val ou = if (tenu) y else part * course()
    val mois by remember(cases) { derivedStateOf { cases.drop(etat.firstVisibleItemIndex).firstOrNull { it.e != null }?.e?.date?.let(::moisDe) ?: "" } }
    Box(
        Modifier.align(Alignment.CenterEnd).padding(top = marges.calculateTopPadding() + 60.dp, bottom = marges.calculateBottomPadding()).fillMaxHeight().width(34.dp).onSizeChanged { haut = it.height }
            .pointerInput(cases) {
                detectVerticalDragGestures({ tenu = true; y = (it.y - 27.dp.toPx()).coerceIn(0f, course()) }, { tenu = false }, { tenu = false }) { c, m ->
                    c.consume()
                    y = (y + m).coerceIn(0f, course())
                    portee.launch { etat.scrollToItem((y / course() * (cases.size - 1)).toInt().coerceIn(0, cases.lastIndex)) }
                }
            },
    ) {
        Box(Modifier.offset { IntOffset((dehors.value * 40.dp.toPx()).roundToInt(), ou.roundToInt()) }.align(Alignment.TopEnd).padding(end = 6.dp).size(24.dp, 54.dp).verre(d, teinte = couleurs.accent.copy(alpha = if (tenu) .85f else .55f), flou = 1.dp, ombre = 4.dp))
    }
    if (tenu && mois.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(top = marges.calculateTopPadding() + 60.dp, end = 50.dp).offset { IntOffset(0, y.roundToInt()) }.arrivee(x = 160.dp).height(54.dp).verre(d, teinte = couleurs.verreChamp, flou = 4.dp).padding(horizontal = 20.dp), Alignment.Center) {
        Texte(mois, style = Style.nom, graisse = FontWeight.SemiBold, lignes = 1)
    }
}

// ---- Les albums

@Composable
private fun PageAlbums(ou: String, l: List<Element>, pied: @Composable BoxScope.(Decor) -> Unit) {
    val a = LocalActivite.current as GalerieActivity
    fun parent(e: Element) = e.chemin.substringBeforeLast(if (ou == "pc") '\\' else '/', e.chemin.substringBeforeLast('/'))
    val albums = remember(l) { l.groupBy(::parent).toList() } // le plus récent d'abord, comme les photos
    Ecran({ d -> Voile(); pied(d) }) {
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize(), contentPadding = margesPage(92.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { Texte("Albums", Modifier.padding(start = 24.dp, top = 22.dp, bottom = 10.dp), Style.titre) }
            items(albums, { it.first }) { (dossier, photos) ->
                val nom = NOMS[photos[0].album] ?: photos[0].album
                Column(Modifier.touche(enfonce = .95f) { a.pile.ouvrir(Route.Album(ou, dossier, nom)) }.padding(horizontal = 10.dp, vertical = 9.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(28.dp)).background(couleurs.carte)) { image(photos[0].piece(ou).id, 384)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
                    Texte(nom, Modifier.padding(start = 6.dp, top = 9.dp), Style.nom, lignes = 1)
                    Texte("${photos.size}", Modifier.padding(start = 6.dp), Style.petit, couleurs.doux)
                }
            }
        }
    }
}
private val NOMS = mapOf("Camera" to "Appareil photo", "Screenshots" to "Captures d'écran", "Download" to "Téléchargements", "Pictures" to "Images", "Movies" to "Vidéos")

@Composable
fun PageAlbum(ou: String, dossier: String, nom: String) {
    val a = LocalActivite.current as GalerieActivity
    val tous = a.photos[ou]
    val l = remember(tous) { tous.orEmpty().filter { it.chemin.length > dossier.length + 1 && it.chemin.startsWith(dossier) && it.chemin.indexOfAny(charArrayOf('/', '\\'), dossier.length + 1) < 0 } }
    GrillePhotos(ou, l, nom, rememberLazyGridState(), true, "") {}
}
