package fr.echosystem.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.core.view.WindowCompat
import com.google.zxing.BarcodeFormat
import fr.echosystem.Annonce
import fr.echosystem.Echo
import fr.echosystem.EchoActivity
import fr.echosystem.Fil
import fr.echosystem.Journal
import fr.echosystem.Piece
import fr.echosystem.permis

/** Les pages de Messages, Téléphone, Contacts, Echo-pay et Echo-maps. Accueil est propre à chaque appli. */
sealed interface Route {
    data object Accueil : Route
    data class Conversation(val fil: Fil, val texte: String = "", val ids: List<String> = emptyList()) : Route
    /** À qui écrire ? ids : des pièces déjà choisies, quand on partage depuis une autre appli. */
    data class Nouveau(val texte: String = "", val ids: List<String> = emptyList()) : Route
    /** Le contact, ou le numéro s'il n'est à personne. */
    data class Contact(val id: Long, val num: String = "") : Route
    data class Edition(val id: Long, val num: String = "") : Route
    /** Un PDF ou un texte reçu. */
    data class Document(val piece: Piece) : Route
    data class Carte(val id: Long) : Route
    data object Payer : Route
    /** Une carte neuve a son code, sauf si on le tape. */
    data class EditionCarte(val id: Long, val code: String = "", val forme: BarcodeFormat = BarcodeFormat.CODE_128) : Route
}

val LocalActivite = staticCompositionLocalOf<Activite> { error("hors d'une activité") }

abstract class Activite : ComponentActivity() {
    val app get() = application as Echo
    val pile = Pile<Route>(Route.Accueil)
    private val annonces = Annonces()
    /** La conversation dont on a demandé à changer la couleur ou le fond, depuis la fiche du contact. */
    var aHabiller: Long? by mutableStateOf(null)
    /** Avance quand une autorisation a pu changer. */
    var autorisations by mutableIntStateOf(0)
        protected set
    private var suite: (() -> Unit)? = null
    private val demande = registerForActivityResult(RequestMultiplePermissions()) { r ->
        app.demarrer()
        autorisations++
        val f = suite
        suite = null
        // une position approximative suffit pour se voir sur la carte
        if (r.values.all { it } || r[Manifest.permission.ACCESS_COARSE_LOCATION] == true) f?.invoke()
        else if (r.any { !it.value && !shouldShowRequestPermissionRationale(it.key) }) {
            // Android ne demandera plus : il faut passer par la fiche de l'appli
            dire("Autorise-le ici, dans « Autorisations ».")
            ouvrirFiche()
        }
    }

    // Android les accorde sans rien demander à qui a déjà le droit d'appeler : suivre et raccrocher un appel depuis le PC.
    private val ligne = registerForActivityResult(RequestMultiplePermissions()) { }

    @Composable protected abstract fun Accueil()
    /** Vrai quand le premier écran a de quoi s'afficher. */
    protected open fun pret() = true

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        fluide()
        setContent {
            val nuit = isSystemInDarkTheme()
            // Les trois boutons d'Android veulent un fond, la barre des gestes non.
            val boutons = WindowInsets.tappableElement.getBottom(LocalDensity.current) > 0
            if (Build.VERSION.SDK_INT >= 29) LaunchedEffect(boutons) { window.isNavigationBarContrastEnforced = boutons }
            LaunchedEffect(nuit) { WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = !nuit; isAppearanceLightNavigationBars = !nuit } }
            Theme(nuit) {
                CompositionLocalProvider(LocalActivite provides this, LocalOverscrollFactory provides Rebonds) {
                    val tout = rememberDecor()
                    Box(Modifier.fillMaxSize()) {
                        // Ce que la goutte d'une annonce laisse voir : la page entière, verre compris. Enregistré seulement tant qu'elle est là.
                        Box(if (annonces.ici != null) Modifier.fillMaxSize().decor(tout) else Modifier.fillMaxSize()) {
                            Pages(pile) { r ->
                                when (r) {
                                    Route.Accueil -> Accueil()
                                    is Route.Conversation -> PageConversation(r.fil, r.texte, r.ids)
                                    is Route.Nouveau -> PageNouveau(r.texte, r.ids)
                                    is Route.Contact -> PageContact(r.id, r.num)
                                    is Route.Edition -> PageEdition(r.id, r.num)
                                    is Route.Document -> PageDocument(r.piece)
                                    is Route.Carte -> PageCarte(r.id)
                                    Route.Payer -> PagePayer()
                                    is Route.EditionCarte -> PageEditionCarte(r.id, r.code, r.forme)
                                }
                            }
                        }
                        GoutteAnnonce(annonces, tout, WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), "annonce") { if (it.ouvrir != null) it.ouvrir.invoke() else if (it.fil == 0L) startActivity(Intent(this@Activite, EchoActivity::class.java)) else pile.ouvrir(Route.Conversation(app.boite.fil(it)), "annonce") }
                    }
                }
            }
        }
        // L'écran de démarrage reste jusqu'à ce que la liste soit lue (300 ms au plus) : jamais de page vide.
        if (b == null && permis(Manifest.permission.CALL_PHONE) && !permis(*LIGNE)) ligne.launch(LIGNE)
        val limite = System.currentTimeMillis() + 300
        window.decorView.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!pret() && System.currentTimeMillis() < limite) return false
                window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    /** Demande l'affichage le plus rapide de l'écran (90, 120 Hz…) : sans cela beaucoup de téléphones restent à 60. */
    private fun fluide() {
        val ecran = if (Build.VERSION.SDK_INT >= 30) display else @Suppress("DEPRECATION") windowManager.defaultDisplay
        val m = ecran?.mode ?: return
        val vite = ecran.supportedModes.filter { it.physicalWidth == m.physicalWidth && it.physicalHeight == m.physicalHeight }.maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = vite.modeId; preferredRefreshRate = vite.refreshRate }
        Fluidite.suivre(this, vite.refreshRate)
        if (Build.VERSION.SDK_INT >= 35) window.isFrameRatePowerSavingsBalanced = false
    }

    override fun onResume() {
        super.onResume()
        app.devant = this
        app.demarrer()
        autorisations++
    }

    override fun onPause() {
        super.onPause()
        if (app.devant === this) app.devant = null
    }

    /** Un message arrive pendant qu'on est là. Rien à montrer si sa conversation est déjà ouverte. */
    fun annoncer(a: Annonce) { if (!lit(a.fil)) annonces.montrer(a) }

    fun lit(fil: Long) = (pile.page as? Route.Conversation)?.fil?.id == fil

    /** Fait [f] si tout est autorisé, sinon demande d'abord. */
    fun avec(vararg p: String, f: () -> Unit) {
        if (permis(*p)) f() else { suite = f; demande.launch(arrayOf(*p)) }
    }

    fun copier(texte: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, texte))
        if (Build.VERSION.SDK_INT < 33) dire("Copié") // au-delà, Android le confirme lui-même
    }

    /** La page de Xiaomi pour les fenêtres par-dessus les autres applis et l'écran verrouillé. Ailleurs, la fiche de l'appli. */
    fun reglagesXiaomi() {
        val i = Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", packageName)
        runCatching { startActivity(i) }.onFailure { ouvrirFiche() }
    }

    fun ouvrirFiche() = lancer(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    /** Ouvre une autre appli. Dit ce qui manque si aucune ne sait le faire. */
    fun lancer(i: Intent, sinon: String = "Aucune appli ne sait ouvrir ça.") {
        runCatching { startActivity(i) }.onFailure { dire(sinon) }
    }

    fun appeler(num: String) = avec(Manifest.permission.CALL_PHONE) { runCatching { Journal.appeler(this, num) }.onFailure { dire(it.message ?: "L'appel n'est pas parti.") } }

    fun ecrire(nums: List<String>) = avec(*SMS) {
        val f = app.boite.filPour(nums)
        // on vient peut-être de cette conversation : on y retourne au lieu de l'ouvrir une deuxième fois
        if ((pile.dessous as? Route.Conversation)?.fil?.id == f.id) pile.fermer() else pile.ouvrir(Route.Conversation(f))
    }

    /** La fiche de cette personne, ou du numéro s'il n'est pas dans le répertoire. [vol] : la photo touchée, qui s'y envole. */
    fun fiche(num: String, vol: Any? = null) = pile.ouvrir(Route.Contact(app.repertoire.qui(num)?.id ?: 0, num), vol)

    companion object {
        val SMS = arrayOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS)
        val CONTACTS = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)
        val APPELS = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CALL_LOG)
        private val LIGNE = arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS)
        val NOTIFICATIONS = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
    }
}
