package fr.echosystem.ui

import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.google.zxing.BarcodeFormat
import com.google.zxing.common.BitMatrix
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import fr.echosystem.Carte
import fr.echosystem.Codes
import fr.echosystem.Medias
import fr.echosystem.ui.Carte as Bloc
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val WALLET = "com.google.android.apps.walletnfcrel"
private val COIN = RoundedCornerShape(28.dp)
/** Ce qui dépasse de chaque carte dans la pile : son nom et sa note. */
private val BANDE = 86.dp
private val LARGE = 440.dp

/** L'accueil d'Echo-pay : les cartes empilées comme dans un portefeuille. Payer revient à Google Wallet, seul relié aux banques. */
@Composable
fun AccueilPay() {
    val a = LocalActivite.current
    val cartes by a.app.portefeuille.cartes.collectAsState()
    var ajouter by remember { mutableStateOf(false) }
    var absent by remember { mutableStateOf(false) }
    var cherche by remember { mutableStateOf(false) }
    val portee = rememberCoroutineScope()
    fun nouvelle(code: String, forme: BarcodeFormat) = a.pile.ouvrir(Route.EditionCarte(0, code, forme))
    val scanner = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let { nouvelle(it, BarcodeFormat.valueOf(r.formatName)) } }
    val fichier = rememberLauncherForActivityResult(OpenDocument()) { u ->
        if (u != null) portee.launch {
            cherche = true
            runCatching { withContext(Dispatchers.IO) { Medias.code(a, "$u") } }
                .onSuccess { if (it == null) a.dire("Aucun code trouvé. Recadre l'image autour du code, ou tape son numéro.") else nouvelle(it.text, it.barcodeFormat) }
                .onFailure { a.dire("Ce fichier n'est pas lisible.") }
            cherche = false
        }
    }
    Ecran({ d ->
        Voile()
        if (cherche) Box(Modifier.align(Alignment.Center).arrivee(y = 420.dp).height(54.dp).verre(d, teinte = couleurs.verreChamp).padding(horizontal = 24.dp), Alignment.Center) { Texte("Recherche du code…", style = Style.nom) }
        val g = rememberGoutte()
        Row(Modifier.align(Alignment.BottomCenter).arrivee(y = 90.dp).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.weight(1f).fluide(g) { val i = a.packageManager.getLaunchIntentForPackage(WALLET); if (i != null) a.lancer(i) else absent = true }.height(54.dp)
                    .verre(d, teinte = couleurs.accent.copy(alpha = .84f), flou = 0.dp, ombre = 5.dp, goutte = g),
                Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
            ) {
                Icone(Icones.SansContact, null, couleur = Color.White, taille = 22.dp)
                Texte("Payer", style = Style.nom, couleur = Color.White, graisse = FontWeight.SemiBold)
            }
            BoutonVerre(d, Icones.Plus, "Ajouter une carte", taille = 54.dp) { ajouter = true }
        }
        Feuille(d, ajouter, { ajouter = false }) {
            Choix(Icones.Scanner, "Scanner la carte ou le billet") {
                ajouter = false
                scanner.launch(ScanOptions().setDesiredBarcodeFormats(Codes.FORMES.map { it.name }).setPrompt("Vise le code-barres ou le QR code").setBeepEnabled(false).setOrientationLocked(true).addExtra("CHARACTER_SET", Codes.OCTETS))
            }
            Choix(Icones.Image, "Choisir une image ou un PDF", "Une capture d'écran convient aussi") { ajouter = false; fichier.launch(arrayOf("image/*", "application/pdf")) }
            Choix(Icones.Clavier, "Taper le numéro") { ajouter = false; nouvelle("", BarcodeFormat.CODE_128) }
        }
        Feuille(d, absent, { absent = false }) {
            Question("Google Wallet n'est pas installé", "C'est lui qui garde ta carte bancaire et qui paie en magasin. Echo-pay ne la voit jamais.", "L'installer", { absent = false }) {
                a.lancer(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$WALLET")), "Ouvre le Play Store et cherche Google Wallet.")
            }
        }
    }) {
        LazyColumn(Modifier.fillMaxSize(), rememberListe(), margesPage(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            item(contentType = 0) { Texte("Echo-pay", Modifier.fillMaxWidth().padding(start = 24.dp, top = 22.dp, bottom = 14.dp), Style.titre) }
            itemsIndexed(cartes, { _, c -> c.id }, { _, _ -> 1 }) { i, c ->
                VueCarte(c, (if (i < cartes.lastIndex) Modifier.height(BANDE).wrapContentHeight(Alignment.Top, true) else Modifier)
                    .padding(horizontal = 16.dp).touche(enfonce = .97f) { a.pile.ouvrir(Route.Carte(c.id), "k${c.id}") }.envolable("k${c.id}"))
            }
        }
        if (cartes.isEmpty()) Invitation(Icones.Carte, "Tes cartes, ici", "Cartes de fidélité, abonnements, billets : ajoute-les, puis montre leur code à la caisse ou à l'entrée.", "Ajouter une carte") { ajouter = true }
    }
}

/** La carte elle-même. Elle a la même taille dans la pile et dans sa page : de l'une à l'autre, elle ne fait que glisser. */
@Composable
private fun VueCarte(c: Carte, modifier: Modifier = Modifier) = Row(
    modifier.widthIn(max = LARGE).fillMaxWidth().aspectRatio(1.7f).shadow(7.dp, COIN).gel(TEINTES[c.couleur].second, COIN).drawBehind {
        drawCircle(Color.White.copy(alpha = .1f), size.width * .46f, Offset(size.width * .94f, size.height * 1.02f))
        drawCircle(Color.White.copy(alpha = .08f), size.width * .34f, Offset(size.width * .1f, size.height * 1.16f))
    }.padding(22.dp, 18.dp),
) {
    Column(Modifier.weight(1f)) {
        Texte(c.nom, style = Style.page, couleur = Color.White, lignes = 1)
        if (c.note.isNotEmpty()) Texte(c.note, Modifier.padding(top = 1.dp), Style.petit, Color.White.copy(alpha = .88f), 1)
    }
    Icone(if (Codes.barres(c.forme)) Icones.Barres else Icones.QR, null, Modifier.padding(start = 12.dp, top = 2.dp), Color.White.copy(alpha = .8f), 24.dp)
}

/** Le code, noir sur blanc même la nuit : les lecteurs de caisse n'aiment pas l'inverse. */
@Composable
private fun VueCode(c: Carte, modifier: Modifier = Modifier) {
    val a = LocalActivite.current
    val m = remember(c.code, c.forme) { runCatching { Codes.dessiner(c.code, c.forme) }.getOrNull() }
    Column(modifier.widthIn(max = LARGE).fillMaxWidth().shadow(4.dp, COIN).background(Color.White, COIN).padding(horizontal = 8.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (m != null) Spacer(
            Modifier.fillMaxWidth().height(if (Codes.barres(c.forme)) 132.dp else if (c.forme == BarcodeFormat.PDF_417) 150.dp else 268.dp)
                .semantics { contentDescription = "Code de ${c.nom}" }.drawWithCache { val p = trace(m, size, Codes.barres(c.forme)); onDrawBehind { drawPath(p, Color.Black) } },
        )
        val numero = Codes.numero(c)
        if (numero != null) Texte(numero, Modifier.touche { a.copier(numero) }.padding(top = 14.dp, start = 12.dp, end = 12.dp), Style.nom, Color(0xFF12151B))
    }
}

/** Chaque carré du code tombe sur un nombre entier de points de l'écran, sinon ses bords seraient flous. Une marge blanche reste sur les côtés, le lecteur en a besoin. */
private fun trace(m: BitMatrix, t: Size, barres: Boolean): Path {
    val place = if (barres) t.width / (m.width + 20) else minOf(t.width / (m.width + 8), t.height / m.height)
    val pas = if (place >= 1f) floor(place) else place
    val x0 = floor((t.width - m.width * pas) / 2)
    val haut = if (barres) t.height else pas
    val y0 = if (barres) 0f else floor((t.height - m.height * pas) / 2)
    return Path().apply {
        for (y in 0 until if (barres) 1 else m.height) {
            var x = 0
            while (x < m.width) {
                val de = x
                while (x < m.width && m[x, y]) x++
                if (x > de) addRect(Rect(x0 + de * pas, y0 + y * haut, x0 + x * pas, y0 + (y + 1) * haut)) else x++
            }
        }
    }
}

/** Une carte et son code, écran au plus clair et qui ne s'éteint pas : prête à passer à la caisse. */
@Composable
fun PageCarte(id: Long) {
    val a = LocalActivite.current
    val cartes by a.app.portefeuille.cartes.collectAsState()
    val garde = remember { arrayOfNulls<Carte>(1) } // supprimée, elle s'affiche encore le temps que la page parte
    val c = (cartes.firstOrNull { it.id == id } ?: garde[0] ?: return).also { garde[0] = it }
    val portee = rememberCoroutineScope()
    var enlever by remember { mutableStateOf(false) }
    val page = LocalEntree.current
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(Unit) {
        fun lumiere(v: Float) { a.window.attributes = a.window.attributes.apply { screenBrightness = v } }
        lumiere(1f)
        a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { lumiere(-1f); a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    fun depart() = page?.let { a.pile.depart(it) }
    Ecran({ d ->
        Voile(40.dp)
        // Sortie de la pile, elle glisse jusqu'à sa place, et y retourne.
        if (page?.vol != null) VueCarte(c, Modifier.align(Alignment.TopCenter).graphicsLayer {
            val v = page.place
            val la = place[0]?.takeIf { it.isAttached }?.let { page.coin?.localBoundingBoxOf(it, false) }
            val de = depart()
            if (!page.enVol || v == 0f || la == null || de == null) { alpha = 0f; return@graphicsLayer }
            translationX = -page.largeur * v
            translationY = la.top + (de.top - la.top) * v
        }.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp)) {
            BoutonVerre(d, Icones.Retour, "Retour") { a.pile.fermer() }
            Spacer(Modifier.weight(1f))
            BoutonVerre(d, Icones.Crayon, "Modifier") { a.pile.ouvrir(Route.EditionCarte(id)) }
        }
        Feuille(d, enlever, { enlever = false }) {
            Question("Supprimer ${c.nom} ?", "Echo-pay n'en garde aucune copie.", "Supprimer", { enlever = false }, true) {
                portee.launch { runCatching { withContext(Dispatchers.IO) { a.app.portefeuille.supprimer(id) } }.onSuccess { a.pile.fermer() }.onFailure { a.dire("La carte n'a pas été supprimée.") } }
            }
        }
    }, TEINTES[c.couleur].second) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(top = 76.dp, bottom = 24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            Box(Modifier.zIndex(1f).padding(horizontal = 16.dp).onGloballyPositioned { place[0] = it; page?.enVol = depart() != null }) {
                VueCarte(c, Modifier.graphicsLayer { alpha = if (page != null && page.place != 0f && depart() != null) 0f else 1f })
            }
            VueCode(c, Modifier.padding(horizontal = 16.dp).arrivee(y = (-210).dp)) // il sort de derrière la carte
            Bloc { Choix(Icones.Poubelle, "Supprimer la carte", couleur = couleurs.rouge) { enlever = true } }
        }
    }
}

/** Nommer une carte qu'on vient de scanner, taper son numéro, ou la modifier. */
@Composable
fun PageEditionCarte(id: Long, code: String, forme: BarcodeFormat) {
    val a = LocalActivite.current
    val portefeuille = a.app.portefeuille
    val avant = remember { portefeuille.cartes.value.firstOrNull { it.id == id } ?: Carte(0, "", "", code, forme, portefeuille.cartes.value.size % TEINTES.size) }
    var c by remember { mutableStateOf(avant) }
    val main = avant.code.isEmpty()
    var qr by remember { mutableStateOf(false) }
    var quitter by remember { mutableStateOf(false) }
    var enCours by remember { mutableStateOf(false) }
    val portee = rememberCoroutineScope()
    val finie = if (!main) c else c.code.trim().let { c.copy(code = it, forme = if (qr) BarcodeFormat.QR_CODE else Codes.forme(it)) }
    BackHandler(c != avant && !quitter) { quitter = true }

    fun enregistrer() {
        if (enCours) return
        when {
            finie.nom.isBlank() -> return a.dire("Donne un nom à cette carte.")
            finie.code.isEmpty() -> return a.dire("Tape le numéro écrit sous le code-barres.")
            main && Codes.bancaire(finie.code) -> return a.dire("On dirait une carte bancaire : Echo-pay n'en garde jamais. Ajoute-la dans Google Wallet, avec le bouton « Payer ».")
            runCatching { Codes.dessiner(finie.code, finie.forme) }.isFailure -> return a.dire("Ce numéro est trop long pour un code.")
        }
        enCours = true
        portee.launch {
            runCatching { withContext(Dispatchers.IO) { portefeuille.enregistrer(finie.copy(nom = finie.nom.trim(), note = finie.note.trim())) } }
                .onSuccess { neuve -> if (id == 0L) a.pile.remplacer(Route.Carte(neuve)) else a.pile.fermer() }
                .onFailure { enCours = false; a.dire("La carte n'a pas été enregistrée.") }
        }
    }

    Ecran({ d ->
        Voile(40.dp)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            BoutonVerre(d, Icones.Croix, "Annuler") { if (c != avant) quitter = true else a.pile.fermer() }
            Box(Modifier.weight(1f), Alignment.Center) { Box(Modifier.height(44.dp).verre(d).padding(horizontal = 20.dp), Alignment.Center) { Texte(if (id == 0L) "Nouvelle carte" else "Modifier", style = Style.nom, graisse = FontWeight.SemiBold) } }
            BoutonVerre(d, Icones.Valider, "Enregistrer", couleur = Color.White, teinte = couleurs.accent.copy(alpha = .8f), clic = ::enregistrer)
        }
        Feuille(d, quitter, { quitter = false }) { Question("Abandonner les changements ?", "Cette carte ne sera pas enregistrée.", "Abandonner", { quitter = false }, true) { a.pile.fermer() } }
    }, TEINTES[c.couleur].second) {
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(top = 76.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            VueCarte(finie.copy(nom = c.nom.ifBlank { "Nom de la carte" }), Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp))
            Bloc {
                Saisie(Icones.Carte, "Nom", c.nom) { c = c.copy(nom = it) }
                Saisie(Icones.Note, "Note : date, place…", c.note) { c = c.copy(note = it) }
            }
            if (main) Bloc {
                Saisie(Icones.Clavier, "Numéro sous le code-barres", c.code, KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii)) { c = c.copy(code = it) }
                Choix(if (qr) Icones.QR else Icones.Barres, if (qr) "En QR code" else "En code-barres", "Touche pour changer") { qr = !qr }
            }
            Bloc { Box(Modifier.padding(vertical = 6.dp)) { ChoixCouleur(c.couleur) { c = c.copy(couleur = it) } } }
            if (finie.code.isNotEmpty()) VueCode(finie, Modifier.padding(16.dp, 10.dp))
        }
    }
}
