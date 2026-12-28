package fr.echosystem.ui

import android.app.DatePickerDialog
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.echosystem.Fiche
import fr.echosystem.Ligne
import fr.echosystem.Medias
import fr.echosystem.Personne
import fr.echosystem.Piece
import fr.echosystem.TYPES_LIEU
import fr.echosystem.TYPES_NUMERO
import fr.echosystem.estNumero
import fr.echosystem.etiquetteAdresse
import fr.echosystem.etiquetteMail
import fr.echosystem.etiquetteNumero
import fr.echosystem.joliNumero
import fr.echosystem.permis
import fr.echosystem.sansAccent
import java.util.Calendar
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Cherche au début de chaque mot du nom, sans tenir compte des accents, ou dans les numéros. */
fun chercherPersonnes(l: List<Personne>, q: String): List<Personne> {
    val t = sansAccent(q.trim()).lowercase()
    if (t.isEmpty()) return l
    val d = q.filter(Char::isDigit).trimStart('0').takeIf { it.length > 1 && q.none(Char::isLetter) }
    return l.filter { p ->
        val n = sansAccent(p.nom).lowercase()
        n.startsWith(t) || n.contains(" $t") || d != null && p.nums.any { it.filter(Char::isDigit).contains(d) }
    }
}

/** Le répertoire rangé par lettre. [entete] : ce qui défile avec la liste, au-dessus des noms. */
@Composable
fun BoxScope.ListeContacts(l: List<Personne>, etat: LazyListState, marges: PaddingValues, trie: Boolean = true, nEntete: Int = 0, entete: LazyListScope.() -> Unit = {}, clic: (Personne, String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), etat, marges) {
        entete()
        itemsIndexed(l, key = { _, p -> p.id }, contentType = { _, _ -> 1 }) { i, p ->
            Rangee({ clic(p, "c${p.id}") }, Modifier.padding(end = if (trie) 18.dp else 6.dp, start = 6.dp)) {
                Box(Modifier.width(38.dp), Alignment.Center) {
                    if (trie && (i == 0 || l[i - 1].lettre != p.lettre)) Texte("${p.lettre}", style = Style.nom, couleur = couleurs.lien, graisse = FontWeight.Bold)
                }
                Avatar(p.nom, p.photo, 46.dp, Modifier.padding(vertical = 7.dp), vol = "c${p.id}")
                Texte(p.nom, Modifier.padding(horizontal = 14.dp).weight(1f), Style.nom, lignes = 1)
            }
        }
    }
    if (trie && l.size > 25) Alphabet(l, etat, nEntete, marges)
}

/** Les lettres au bord de l'écran : on glisse le doigt pour aller droit au but. */
@Composable
private fun BoxScope.Alphabet(l: List<Personne>, etat: LazyListState, decalage: Int, marges: PaddingValues) {
    val lettres = remember(l) { l.map { it.lettre }.distinct() }
    val portee = rememberCoroutineScope()
    val vibre = LocalHapticFeedback.current
    var ici by remember { mutableIntStateOf(-1) }
    var haut by remember { mutableIntStateOf(1) }
    fun aller(y: Float) {
        val n = (y / haut * lettres.size).toInt().coerceIn(0, lettres.lastIndex)
        if (n == ici) return
        ici = n
        vibre.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        portee.launch { etat.scrollToItem(l.indexOfFirst { it.lettre == lettres[n] } + decalage) }
    }
    Column(
        Modifier.align(Alignment.CenterEnd).padding(top = marges.calculateTopPadding() + 60.dp, bottom = marges.calculateBottomPadding()).width(26.dp)
            .onSizeChanged { haut = maxOf(1, it.height) }
            .pointerInput(l) { detectVerticalDragGestures({ aller(it.y) }, { ici = -1 }, { ici = -1 }) { c, _ -> aller(c.position.y) } },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        lettres.forEachIndexed { i, c -> Texte("$c", Modifier.weight(1f, false), Style.mini, if (i == ici) couleurs.lien else couleurs.doux, graisse = if (i == ici) FontWeight.Bold else null) }
    }
    if (ici >= 0) Box(Modifier.align(Alignment.CenterEnd).padding(end = 44.dp).arrivee(x = 130.dp).size(72.dp).gel(couleurs.accent), Alignment.Center) {
        Texte("${lettres.getOrElse(ici) { ' ' }}", style = Style.titre, couleur = Color.White)
    }
}

/** L'accueil de Contacts. */
@Composable
fun AccueilContacts() {
    val a = LocalActivite.current
    val tous by a.app.repertoire.liste.collectAsState()
    var q by remember { mutableStateOf("") }
    val etat = rememberLazyListState()
    val l = remember(tous, q) { chercherPersonnes(tous ?: emptyList(), q) }
    val favoris = remember(tous) { tous?.filter { it.favori } ?: emptyList() }
    val autorise = remember(a.autorisations) { a.permis(*Activite.CONTACTS) }
    LaunchedEffect(autorise) { if (autorise) withContext(Dispatchers.IO) { a.app.repertoire.assurer() } }
    LaunchedEffect(q) { etat.scrollToItem(0) }
    val marges = margesPage(86.dp)
    Ecran({ d ->
        Voile()
        if (autorise) BarreRecherche(d, q, { q = it }, "Chercher un contact", Icones.AjouterPersonne, "Nouveau contact") { a.pile.ouvrir(Route.Edition(0)) }
    }) {
        if (!autorise) Invitation(Icones.Gens, "Tes contacts, ici", "Autorise l'accès au répertoire pour les voir et les modifier.", "Autoriser") { a.avec(*Activite.CONTACTS) {} }
        else if (tous != null) {
            ListeContacts(l, etat, marges, q.isEmpty(), if (favoris.isEmpty()) 1 else 2, {
                item(contentType = 0) { Texte("Contacts", Modifier.padding(start = 24.dp, top = 22.dp, bottom = 14.dp), Style.titre) }
                if (favoris.isNotEmpty() && q.isEmpty()) item(contentType = 2) {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                        items(favoris, key = { it.id }) { p ->
                            Column(Modifier.touche { a.pile.ouvrir(Route.Contact(p.id), "v${p.id}") }.width(82.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Avatar(p.nom, p.photo, 62.dp, vol = "v${p.id}")
                                Texte(p.nom.substringBefore(' '), Modifier.padding(top = 7.dp), Style.petit, lignes = 1)
                            }
                        }
                    }
                }
            }) { p, vol -> a.pile.ouvrir(Route.Contact(p.id), vol) }
            if (l.isEmpty()) Invitation(Icones.Chercher, if (q.isEmpty()) "Aucun contact" else "Personne à ce nom", if (q.isEmpty()) "Ajoute le premier avec le bouton en bas à droite." else "Vérifie l'orthographe, ou essaie avec son numéro.")
        }
    }
}

/** Recherche et bouton principal, en verre, au bas de l'écran. */
@Composable
fun BoxScope.BarreRecherche(d: Decor, q: String, changer: (String) -> Unit, indice: String, icone: ImageVector, nom: String, bouton: Modifier = Modifier, clic: () -> Unit) {
    val g = rememberGoutte()
    Row(Modifier.align(Alignment.BottomCenter).arrivee(y = 90.dp).imePadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.weight(1f).elastique(g).height(54.dp).verre(d, teinte = couleurs.verreChamp, flou = 4.5.dp, goutte = g).padding(start = 17.dp), verticalAlignment = Alignment.CenterVertically) {
            Icone(Icones.Chercher, null, couleur = couleurs.doux, taille = 21.dp)
            Champ(q, changer, indice, Modifier.weight(1f).padding(horizontal = 11.dp))
            if (q.isNotEmpty()) Icone(Icones.Croix, "Effacer la recherche", Modifier.touche { changer("") }.padding(15.dp), couleurs.doux, 21.dp)
        }
        BoutonVerre(d, icone, nom, bouton, 54.dp, Color.White, couleurs.accent.copy(alpha = .78f), clic = clic)
    }
}

// ---- La fiche

@Composable
private fun Carte(contenu: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth().carte().padding(4.dp), content = contenu)

@Composable
private fun Donnee(icone: ImageVector?, valeur: String, detail: String, clic: () -> Unit, tenir: () -> Unit, bout: @Composable () -> Unit = {}) = Rangee(clic, tenir = tenir) {
    Box(Modifier.padding(start = 16.dp).width(36.dp)) { if (icone != null) Icone(icone, null, couleur = couleurs.doux, taille = 21.dp) }
    Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
        Texte(valeur, style = Style.nom)
        if (detail.isNotEmpty()) Texte(detail, style = Style.petit, couleur = couleurs.doux)
    }
    bout()
}

@Composable
private fun Action(icone: ImageVector, nom: String, actif: Boolean, clic: () -> Unit) =
    Column(Modifier.width(92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        BoutonVerre(LocalFond.current, icone, nom, taille = 64.dp, couleur = if (actif) Color.White else couleurs.doux, teinte = if (actif) couleurs.accent.copy(alpha = .8f) else couleurs.verre, actif = actif, clic = clic)
        Texte(nom, Modifier.padding(top = 8.dp), Style.petit, couleurs.doux)
    }

private val GRANDE = 128.dp

/** La photo touchée grandit jusqu'à la fiche, et retourne d'où elle vient. */
@Composable
private fun PhotoEnVol(page: Entree<*>, nom: String, photo: String?, arrivee: () -> LayoutCoordinates?) {
    val pile = LocalActivite.current.pile
    Avatar(nom, photo, GRANDE, Modifier.graphicsLayer {
        val v = page.place
        val la = arrivee()?.takeIf { it.isAttached }?.let { page.coin?.localBoundingBoxOf(it, false) }
        val de = pile.depart(page)
        if (v == 0f || la == null || de == null) { alpha = 0f; return@graphicsLayer }
        val z = 1f + (de.width / la.width - 1f) * v
        val s = (abs(page.x.velocity) * .01f).coerceAtMost(.1f)
        transformOrigin = TransformOrigin(.5f, .5f)
        scaleX = z * (1f - s * .5f)
        scaleY = z * (1f + s)
        translationX = la.center.x + (de.center.x - la.center.x) * v - size.width / 2 - page.largeur * v
        translationY = la.center.y + (de.center.y - la.center.y) * v - size.height / 2
    })
}

@Composable
fun PageContact(connu: Long, num: String) {
    val a = LocalActivite.current
    val rep = a.app.repertoire
    val liste by rep.liste.collectAsState()
    val id = if (connu > 0) connu else remember(liste) { rep.qui(num)?.id ?: 0 } // le numéro vient peut-être d'être ajouté
    // Ce qu'on sait déjà s'affiche tout de suite, le reste arrive dès qu'il est lu.
    val court = remember(liste) { liste?.firstOrNull { it.id == id } }
    var f by remember { mutableStateOf(court?.let { p -> Fiche(id = id, nom = p.nom, photo = p.photo?.uppercase(), favori = p.favori, nums = p.nums.map { Ligne(0, it, 2) }) } ?: Fiche(nom = joliNumero(num), nums = listOf(Ligne(0, num, 0)))) }
    LaunchedEffect(liste) { if (id > 0) withContext(Dispatchers.IO) { rep.fiche(id) }?.let { f = it } }
    val portee = rememberCoroutineScope()
    var enlever by remember { mutableStateOf(false) }
    var choix by remember { mutableStateOf<Pair<ImageVector, (String) -> Unit>?>(null) }
    var grande by remember { mutableStateOf(false) }
    val numeros = f.nums.filter { estNumero(it.valeur) }
    val page = LocalEntree.current
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }

    /** Agit avec le numéro s'il n'y en a qu'un, sinon demande lequel. */
    fun avecNumero(icone: ImageVector, action: (String) -> Unit) { if (numeros.size == 1) action(numeros[0].valeur) else choix = icone to action }
    fun copier(t: String): () -> Unit = { a.copier(t) }

    Ecran({ d ->
        Voile(40.dp)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp)) {
            BoutonVerre(d, Icones.Retour, "Retour", Modifier.duBord(page, x = (-80).dp)) { a.pile.fermer() }
            Spacer(Modifier.weight(1f))
            if (f.existe) {
                BoutonVerre(d, if (f.favori) Icones.EtoilePleine else Icones.Etoile, if (f.favori) "Retirer des favoris" else "Mettre en favori", couleur = if (f.favori) Color(0xFFF2A100) else couleurs.texte) {
                    a.avec(*Activite.CONTACTS) { f = f.copy(favori = !f.favori); portee.launch(Dispatchers.IO) { rep.favori(id, f.favori) } }
                }
                if (f.modifiable) BoutonVerre(d, Icones.Crayon, "Modifier") { a.avec(*Activite.CONTACTS) { a.pile.ouvrir(Route.Edition(id)) } }
            }
        }
        Feuille(d, enlever, { enlever = false }) {
            Question("Supprimer ${f.nom} ?", "Le contact disparaît du téléphone et du compte Google. Tes messages restent.", "Supprimer", { enlever = false }, true) {
                portee.launch { withContext(Dispatchers.IO) { rep.supprimer(f) }; a.pile.fermer() }
            }
        }
        var garde by remember { mutableStateOf<Pair<ImageVector, (String) -> Unit>?>(null) }
        choix?.let { garde = it }
        Feuille(d, choix != null, { choix = null }) {
            garde?.let { (icone, action) -> for (n in numeros) Choix(icone, joliNumero(n.valeur), etiquetteNumero(n)) { choix = null; action(n.valeur) } }
        }
        if (page?.vol != null) PhotoEnVol(page, f.nom, f.photo) { place[0] }
        if (grande) f.photo?.let { p -> Visionneuse(Piece(p, "image/jpeg", "${f.nom}.jpg", 1, 1), place[0]?.takeIf { it.isAttached }?.boundsInRoot()) { grande = false } }
    }, ambiance(f.nom)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(top = 58.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(f.nom, f.photo, GRANDE, Modifier.onGloballyPositioned { place[0] = it; if (page != null) page.enVol = a.pile.depart(page) != null }.graphicsLayer { alpha = if (page != null && page.enVol && page.place != 0f) 0f else 1f }.touche(f.photo != null) { grande = true })
            Texte(f.nom, Modifier.padding(top = 16.dp, start = 24.dp, end = 24.dp), Style.titre.copy(fontSize = Style.titre.fontSize * .85f), align = TextAlign.Center)
            listOf(f.poste, f.entreprise).filter(String::isNotEmpty).joinToString(", ").let { if (it.isNotEmpty()) Texte(it, Modifier.padding(top = 2.dp), couleur = couleurs.doux, align = TextAlign.Center) }
            Row(Modifier.padding(vertical = 20.dp)) {
                Action(Icones.Appeler, "Appeler", numeros.isNotEmpty()) { avecNumero(Icones.Appeler, a::appeler) }
                Action(Icones.Bulle, "Message", numeros.isNotEmpty()) { avecNumero(Icones.Bulle) { a.ecrire(listOf(it)) } }
                if (f.mails.isNotEmpty()) Action(Icones.Mail, "E-mail", true) { a.lancer(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", f.mails[0].valeur, null))) }
            }
            if (!f.existe && num.isNotEmpty()) Carte { Choix(Icones.AjouterPersonne, "Ajouter aux contacts", couleur = couleurs.lien) { a.avec(*Activite.CONTACTS) { a.pile.ouvrir(Route.Edition(0, num)) } } }
            if (numeros.isNotEmpty()) Carte {
                Choix(Icones.Palette, "Couleur et fond", "Pour votre discussion") { avecNumero(Icones.Palette) { n -> a.avec(*Activite.SMS) { a.aHabiller = a.app.boite.filPour(listOf(n)).id; a.ecrire(listOf(n)) } } }
            }
            if (f.existe && f.nums.isNotEmpty()) Carte {
                f.nums.forEachIndexed { i, n ->
                    Donnee(if (i == 0) Icones.Appeler else null, joliNumero(n.valeur), etiquetteNumero(n), { a.appeler(n.valeur) }, copier(n.valeur)) {
                        if (estNumero(n.valeur)) Icone(Icones.Bulle, "Envoyer un message", Modifier.touche { a.ecrire(listOf(n.valeur)) }.padding(15.dp), couleurs.lien, 22.dp)
                    }
                }
            }
            if (f.mails.isNotEmpty()) Carte { f.mails.forEachIndexed { i, m -> Donnee(if (i == 0) Icones.Mail else null, m.valeur, etiquetteMail(m), { a.lancer(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", m.valeur, null))) }, copier(m.valeur)) } }
            if (f.adresses.isNotEmpty()) Carte { f.adresses.forEachIndexed { i, x -> Donnee(if (i == 0) Icones.Lieu else null, x.valeur, etiquetteAdresse(x), { a.lancer(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(x.valeur)))) }, copier(x.valeur)) } }
            if (f.anniversaire.isNotEmpty()) Carte { Donnee(Icones.Gateau, joliDate(f.anniversaire), "Anniversaire", {}, copier(f.anniversaire)) }
            if (f.note.isNotEmpty()) Carte { Donnee(Icones.Note, f.note, "Note", {}, copier(f.note)) }
            if (f.existe && f.modifiable) Carte { Choix(Icones.Poubelle, "Supprimer le contact", couleur = couleurs.rouge) { a.avec(*Activite.CONTACTS) { enlever = true } } }
            if (f.compte.isNotEmpty()) Texte("Enregistré dans ${f.compte}", Modifier.padding(top = 10.dp), Style.mini, couleurs.doux)
            if (f.existe && !f.modifiable) Texte("Ce contact vient d'une autre appli : il ne se modifie que là-bas.", Modifier.padding(16.dp), Style.petit, couleurs.doux, align = TextAlign.Center)
        }
    }
}

// ---- Modifier ou créer

@Composable
private fun Saisie(icone: ImageVector?, indice: String, valeur: String, options: KeyboardOptions = KeyboardOptions(KeyboardCapitalization.Words), lignes: Int = 1, bout: @Composable () -> Unit = {}, changer: (String) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(start = 16.dp).width(36.dp)) { if (icone != null) Icone(icone, null, couleur = couleurs.doux, taille = 21.dp) }
        Champ(valeur, changer, indice, Modifier.weight(1f).padding(end = 10.dp).padding(vertical = 16.dp), Style.nom, lignes, options)
        bout()
    }

@Composable
private fun Groupe(icone: ImageVector, nom: String, ajouter: String, l: List<Ligne>, type: Int, clavier: KeyboardOptions, etiquette: (Ligne) -> String, choisir: (Int) -> Unit, changer: (List<Ligne>) -> Unit) = Carte {
    l.forEachIndexed { i, x ->
        if (x.modifiable) Saisie(if (i == 0) icone else null, nom, x.valeur, clavier, bout = {
            Box(Modifier.touche { choisir(i) }.gel(couleurs.lien.copy(alpha = .13f)).padding(horizontal = 12.dp, vertical = 7.dp)) { Texte(etiquette(x), style = Style.petit, couleur = couleurs.lien, lignes = 1) }
            Icone(Icones.Croix, "Retirer", Modifier.touche { changer(l - x) }.padding(13.dp), couleurs.doux, 20.dp)
        }) { v -> changer(l.toMutableList().also { it[i] = x.copy(valeur = v) }) }
        else Donnee(if (i == 0) icone else null, x.valeur, "D'une autre appli", {}, {})
    }
    Choix(Icones.Plus, ajouter, couleur = couleurs.lien) { changer(l + Ligne(0, "", type)) }
}

@Composable
fun PageEdition(id: Long, num: String) {
    val a = LocalActivite.current
    val rep = a.app.repertoire
    var avant by remember { mutableStateOf(if (id == 0L) Fiche(nums = listOf(Ligne(0, num, Phone.TYPE_MOBILE))) else null) }
    var f by remember { mutableStateOf(avant ?: Fiche()) }
    var photo by remember { mutableStateOf<ByteArray?>(null) }
    var enCours by remember { mutableStateOf(false) }
    var quitter by remember { mutableStateOf(false) }
    var types by remember { mutableStateOf<Pair<Int, Int>?>(null) } // quel groupe (0 numéros, 1 e-mails, 2 adresses), quelle ligne
    val portee = rememberCoroutineScope()
    LaunchedEffect(Unit) { if (id > 0) withContext(Dispatchers.IO) { rep.fiche(id) }?.let { avant = it; f = it } }
    val choisir = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) portee.launch {
            runCatching { withContext(Dispatchers.IO) { Medias.portrait(a, uri) } }.onSuccess { photo = it }.onFailure { a.dire("Cette image n'est pas lisible.") }
        }
    }
    val change = avant != null && (f != avant || photo != null)
    BackHandler(change && !quitter) { quitter = true }

    fun enregistrer() {
        if (enCours) return
        enCours = true
        portee.launch {
            runCatching { withContext(Dispatchers.IO) { rep.enregistrer(f, photo) } }
                .onSuccess { neuf -> if (id == 0L) a.pile.remplacer(Route.Contact(neuf)) else a.pile.fermer() }
                .onFailure { enCours = false; a.dire(it.message ?: "Le contact n'a pas été enregistré.") }
        }
    }

    Ecran({ d ->
        Voile(40.dp)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            BoutonVerre(d, Icones.Croix, "Annuler") { if (change) quitter = true else a.pile.fermer() }
            Box(Modifier.weight(1f), Alignment.Center) { Box(Modifier.height(44.dp).verre(d).padding(horizontal = 20.dp), Alignment.Center) { Texte(if (id == 0L) "Nouveau contact" else "Modifier", style = Style.nom, graisse = FontWeight.SemiBold) } }
            BoutonVerre(d, Icones.Valider, "Enregistrer", couleur = Color.White, teinte = couleurs.accent.copy(alpha = .8f), clic = ::enregistrer)
        }
        Feuille(d, quitter, { quitter = false }) { Question("Abandonner les changements ?", "Ce que tu viens d'écrire ne sera pas enregistré.", "Abandonner", { quitter = false }, true) { a.pile.fermer() } }
        var garde by remember { mutableStateOf(0 to 0) }
        types?.let { garde = it }
        Feuille(d, types != null, { types = null }) {
            val (g, i) = garde
            for ((t, nom) in if (g == 0) TYPES_NUMERO else TYPES_LIEU) Choix(if (g == 0) Icones.Appeler else if (g == 1) Icones.Mail else Icones.Lieu, nom) {
                types = null
                fun avec(l: List<Ligne>) = l.toMutableList().also { x -> x.getOrNull(i)?.let { x[i] = it.copy(type = t, etiquette = "") } }
                f = when (g) { 0 -> f.copy(nums = avec(f.nums)); 1 -> f.copy(mails = avec(f.mails)); else -> f.copy(adresses = avec(f.adresses)) }
            }
        }
    }, ambiance(avant?.nom ?: "")) {
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).statusBarsPadding().padding(top = 72.dp, bottom = 40.dp).padding(WindowInsets.navigationBars.asPaddingValues()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.touche { choisir.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }.padding(bottom = 14.dp)) {
                val p = remember(photo) { photo?.takeIf { it.isNotEmpty() }?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
                if (p != null) Image(p, "Photo du contact", Modifier.size(116.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                else Avatar("${f.prenom} ${f.famille}".trim(), f.photo.takeIf { photo == null }, 116.dp)
                Box(Modifier.align(Alignment.BottomEnd).size(36.dp).gel(couleurs.accent), Alignment.Center) { Icone(Icones.Photo, "Changer la photo", couleur = Color.White, taille = 17.dp) }
            }
            if (photo?.isEmpty() != true && (photo != null || f.photo != null)) Texte("Retirer la photo", Modifier.touche { photo = ByteArray(0) }.padding(bottom = 14.dp), Style.petit, couleurs.rouge)
            Carte {
                Saisie(Icones.Personne, "Prénom", f.prenom) { f = f.copy(prenom = it) }
                Saisie(null, "Nom", f.famille) { f = f.copy(famille = it) }
                Saisie(Icones.Travail, "Entreprise", f.entreprise) { f = f.copy(entreprise = it) }
            }
            Groupe(Icones.Appeler, "Numéro", "Ajouter un numéro", f.nums, Phone.TYPE_MOBILE, KeyboardOptions(keyboardType = KeyboardType.Phone), ::etiquetteNumero, { types = 0 to it }) { f = f.copy(nums = it) }
            Groupe(Icones.Mail, "E-mail", "Ajouter un e-mail", f.mails, Email.TYPE_HOME, KeyboardOptions(keyboardType = KeyboardType.Email), ::etiquetteMail, { types = 1 to it }) { f = f.copy(mails = it) }
            Groupe(Icones.Lieu, "Adresse", "Ajouter une adresse", f.adresses, StructuredPostal.TYPE_HOME, KeyboardOptions(KeyboardCapitalization.Words), ::etiquetteAdresse, { types = 2 to it }) { f = f.copy(adresses = it) }
            Carte {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Choix(Icones.Gateau, if (f.anniversaire.isEmpty()) "Ajouter l'anniversaire" else joliDate(f.anniversaire), couleur = if (f.anniversaire.isEmpty()) couleurs.lien else couleurs.texte) {
                            val c = Calendar.getInstance()
                            val x = f.anniversaire.trimStart('-').split("-").mapNotNull { it.take(2).toIntOrNull() }
                            val an = f.anniversaire.take(4).toIntOrNull() ?: 2000
                            DatePickerDialog(a, { _, y, m, j -> f = f.copy(anniversaire = "%04d-%02d-%02d".format(y, m + 1, j)) }, if (an > 0) an else 2000, (x.getOrNull(x.size - 2) ?: (c.get(Calendar.MONTH) + 1)) - 1, x.lastOrNull() ?: c.get(Calendar.DAY_OF_MONTH)).show()
                        }
                    }
                    if (f.anniversaire.isNotEmpty()) Icone(Icones.Croix, "Retirer l'anniversaire", Modifier.touche { f = f.copy(anniversaire = "") }.padding(13.dp), couleurs.doux, 20.dp)
                }
                Saisie(Icones.Note, "Note", f.note, KeyboardOptions(KeyboardCapitalization.Sentences), 6) { f = f.copy(note = it) }
            }
        }
    }
}
