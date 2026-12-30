package fr.echosystem

import android.annotation.SuppressLint
import android.app.SearchManager
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.app.role.RoleManager
import android.bluetooth.BluetoothAdapter
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import fr.echosystem.ui.AccueilContacts
import fr.echosystem.ui.AccueilEcho
import fr.echosystem.ui.AccueilFichiers
import fr.echosystem.ui.AccueilGalerie
import fr.echosystem.ui.AccueilMessages
import fr.echosystem.ui.AccueilNavigateur
import fr.echosystem.ui.AccueilPay
import fr.echosystem.ui.AccueilTelephone
import fr.echosystem.ui.Activite
import fr.echosystem.ui.BarreDescendue
import fr.echosystem.ui.EcranAppel
import fr.echosystem.ui.Route
import fr.echosystem.ui.Socle
import fr.echosystem.ui.dire
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class MessagesActivity : Activite() {
    @Composable override fun Accueil() = AccueilMessages()
    override fun pret() = app.boite.fils.value != null || !permis(*SMS)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (b == null) recevoir(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        recevoir(i)
    }

    /** Écrire à ce numéro, ouvrir une conversation, ou envoyer ce qu'une autre appli partage. */
    private fun recevoir(i: Intent) {
        when (i.action) {
            Echo.CONVERSATION -> app.boite.fils.value?.firstOrNull { it.id == i.getLongExtra("fil", 0) }?.let { f -> if ((pile.page as? Route.Conversation)?.fil?.id != f.id) pile.depuisLeDebut(Route.Conversation(f)) }
            Intent.ACTION_SENDTO -> {
                val num = i.data?.schemeSpecificPart?.substringBefore('?') ?: ""
                val texte = i.getStringExtra("sms_body") ?: ""
                avec(*SMS) { pile.depuisLeDebut(if (num.isBlank()) Route.Nouveau(texte) else Route.Conversation(app.boite.filPour(num.split(',', ';').map(String::trim).filter(String::isNotEmpty)), texte)) }
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val l = if (i.action == Intent.ACTION_SEND) listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)) else IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
                // seulement ce qu'une autre appli prête : jamais un chemin de fichier, ni nos propres fichiers
                val ids = l.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }.map(Uri::toString)
                pile.depuisLeDebut(Route.Nouveau(i.getStringExtra(Intent.EXTRA_TEXT) ?: "", ids))
            }
        }
    }
}

class ContactsActivity : Activite() {
    @Composable override fun Accueil() = AccueilContacts()
    override fun pret() = app.repertoire.liste.value != null || !permis(*CONTACTS)
}

class PayActivity : Activite() {
    @Composable override fun Accueil() = AccueilPay()
}

/** Des fichiers pris dans un dossier, à poser dans un autre. [garder] : les copier. */
class Tenus(val ou: String, val chemins: List<String>, val garder: Boolean)

class FichiersActivity : Activite() {
    /** Avance quand on a changé quelque chose : les pages relisent leur dossier. */
    var version by mutableIntStateOf(0)
    var tenus by mutableStateOf<Tenus?>(null)
    val reglages by lazy { getSharedPreferences("fichiers", MODE_PRIVATE) }

    @Composable override fun Accueil() = AccueilFichiers()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (b == null) recevoir(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        recevoir(i)
    }

    /** Montre le dossier où un fichier vient d'arriver. */
    private fun recevoir(i: Intent) {
        val f = i.takeIf { it.action == MONTRER }?.getStringExtra("chemin")?.let(::File)?.parentFile ?: return
        version++
        pile.depuisLeDebut(Route.Dossier("tel", f.path, if (f.name == "Download") "Téléchargements" else f.name))
    }

    /** Depuis Android 11, c'est une page des réglages ; avant, une simple question. */
    fun autoriser() { Fichiers.DEMANDE?.let { avec(*it) {} } ?: lancer(Fichiers.reglages(this)) }

    companion object {
        const val MONTRER = "fr.echosystem.MONTRER"
        fun telechargements(c: Context): Intent = Intent(c, FichiersActivity::class.java).setAction(MONTRER).putExtra("chemin", File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), ".").path).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

class GalerieActivity : Activite() {
    /** Les photos de chaque appareil, « tel » et « pc », de la plus récente à la plus ancienne. */
    val photos = mutableStateMapOf<String, List<Element>>()
    /** Une photo qu'une autre appli demande à voir. */
    var vue by mutableStateOf<Piece?>(null)
    private var suite: () -> Unit = {}
    private val jeter = registerForActivityResult(StartIntentSenderForResult()) { if (it.resultCode == RESULT_OK) suite() }

    @Composable override fun Accueil() = AccueilGalerie()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (b == null) recevoir(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        recevoir(i)
    }

    private fun recevoir(i: Intent) {
        val u = i.data?.takeIf { i.action == Intent.ACTION_VIEW && it.scheme == "content" } ?: return
        vue = Piece("$u", i.type ?: contentResolver.getType(u) ?: "image/jpeg")
    }

    /** Sans l'accès à tous les fichiers, c'est Android qui demande confirmation et qui met à sa corbeille. */
    @RequiresApi(30)
    fun jeter(l: List<Uri>, fait: () -> Unit) {
        suite = fait
        jeter.launch(IntentSenderRequest.Builder(MediaStore.createTrashRequest(contentResolver, l, true).intentSender).build())
    }
}

class NavigateurActivity : Activite() {
    val toile by lazy { Toile(this) }
    var toutFermer by mutableStateOf(false)
    /** Le favori tenu du doigt, sur l'accueil. */
    var aRetirer by mutableStateOf<PageWeb?>(null)
    var parDefaut by mutableStateOf(true)
        private set
    private var fichiers: ValueCallback<Array<Uri>>? = null
    private val choix = registerForActivityResult(StartActivityForResult()) { r ->
        val d = r.data?.takeIf { r.resultCode == RESULT_OK }
        val l = d?.clipData?.let { c -> List(c.itemCount) { c.getItemAt(it).uri } } ?: listOfNotNull(d?.data)
        // seulement ce qu'une autre appli prête : une page ne doit pas recevoir nos propres fichiers
        fichiers?.onReceiveValue(l.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }.toTypedArray().takeIf { it.isNotEmpty() })
        fichiers = null
    }
    private val role = registerForActivityResult(StartActivityForResult()) { voirDefaut() }

    @Composable override fun Accueil() = AccueilNavigateur()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (b == null) recevoir(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        recevoir(i)
    }

    /** Un lien touché dans une autre appli, ou un texte à chercher. */
    private fun recevoir(i: Intent) {
        val u = when (i.action) {
            Intent.ACTION_VIEW -> i.dataString?.takeIf(::pageSure)
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra(SearchManager.QUERY)?.takeIf(String::isNotBlank)?.let(toile.carnet::aller)
            else -> null
        } ?: return
        while (pile.entrees.size > 1) pile.entrees.removeAt(pile.entrees.lastIndex)
        toile.nouveau(u).externe = referrer?.host != packageName
    }

    override fun onResume() { super.onResume(); toile.reprise(); voirDefaut() }
    override fun onPause() { super.onPause(); toile.pause() }
    override fun onTrimMemory(n: Int) { super.onTrimMemory(n); if (n >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) toile.alleger() }
    override fun onDestroy() { super.onDestroy(); if (isFinishing) toile.detruire() }

    fun enLigne() = getSystemService(ConnectivityManager::class.java).activeNetwork != null

    private fun voirDefaut() { parDefaut = packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://exemple.fr")), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName }
    fun devenirDefaut() {
        if (Build.VERSION.SDK_INT >= 29) role.launch(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_BROWSER))
        else lancer(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
    }

    fun partager(url: String, titre: String) = lancer(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url).putExtra(Intent.EXTRA_SUBJECT, titre), null))

    /** Continuer cette page sur le PC. */
    fun envoyer(p: PageWeb) {
        check(EchoService.connecte) { "Ton PC n'est pas relié pour l'instant." }
        app.boite.annoncer("nav", app.carnet.json().put("ouvrir", p.json()))
    }

    /** Une page demande des fichiers : on les prend dans Fichiers ou dans une autre appli. */
    fun choisirFichiers(r: ValueCallback<Array<Uri>>, p: WebChromeClient.FileChooserParams): Boolean {
        fichiers?.onReceiveValue(null)
        fichiers = r
        return runCatching { choix.launch(p.createIntent().putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)) }.onFailure { fichiers = null; dire("Aucune appli ne sait choisir un fichier.") }.isSuccess
    }
}

/** La barre de l'écran d'accueil, qu'on vient de toucher. Une fenêtre transparente : l'écran d'accueil reste derrière. */
class RechercheActivity : Socle() {
    val app get() = application as Echo
    val id by lazy { intent.getIntExtra(BarreAccueil.ID, 0) }
    /** Là où était le widget. */
    lateinit var place: Rect
        private set
    var papier: Bitmap? = null
        private set
    @Volatile private var lu = false
    private val reglages by lazy { getPreferences(MODE_PRIVATE) }
    /** La hauteur du clavier la dernière fois. */
    var clavier: Int
        get() = reglages.getInt("clavier", BarreAccueil.ecran(this).y * 37 / 100)
        set(n) = reglages.edit().putInt("clavier", n).apply()

    @Composable override fun Ecrans() {
        var la by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { // l'heure garde la couleur qu'elle a sur l'écran d'accueil
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars =
                Build.VERSION.SDK_INT >= 31 && WallpaperManager.getInstance(this@RechercheActivity).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.run { colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0 } == true
        }
        LaunchedEffect(Unit) { papier = withContext(Dispatchers.IO) { BarreAccueil.papier(this@RechercheActivity) }; la = true; withFrameNanos { }; lu = true }
        if (la) BarreDescendue(this)
    }
    override fun pret() = lu

    override fun onCreate(b: Bundle?) {
        place = intent.sourceBounds ?: BarreAccueil.place(this, intent.getIntExtra(BarreAccueil.ID, 0))
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 34) for (sens in intArrayOf(OVERRIDE_TRANSITION_OPEN, OVERRIDE_TRANSITION_CLOSE)) overrideActivityTransition(sens, 0, 0)
        else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    fun chercher(q: String) {
        startActivity(Carnet.ouvrir(this, app.carnet.aller(q)))
        BarreAccueil.rendre(this, id) { finish() }
    }

    /** Le widget reprend sa place, puis cette fenêtre s'efface sans que rien ne bouge. */
    fun finir() = BarreAccueil.rendre(this, id) {
        finish()
        if (Build.VERSION.SDK_INT < 34) @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    /** 1 : Android demande si on peut voir les photos. 2 : on est dans ses réglages, pour les fichiers. */
    private var etape = 0
    private var parti = false
    /** Le droit de voir le fond d'écran, pour que le verre le montre. */
    fun voirLeFond() {
        etape = 1
        avec(*Fichiers.PHOTOS) { if (Build.VERSION.SDK_INT >= 33 && !Environment.isExternalStorageManager()) { etape = 2; lancer(Fichiers.reglages(this)) } }
    }
    override fun onResume() {
        super.onResume()
        if (etape == 1 || etape == 2 && parti) { etape = 0; BarreAccueil.repeindre(this); finir() }
    }
    override fun onStop() {
        super.onStop()
        if (etape == 2) { parti = true; BarreAccueil.rendre(this, id) { } } else if (!isFinishing) finir()
    }
}

class TelephoneActivity : Activite() {
    var onglet by mutableIntStateOf(0)
    var numero by mutableStateOf("")
    val reglages by lazy { getSharedPreferences("telephone", MODE_PRIVATE) }
    /** Android 15 refuse ce rôle aux applis installées hors du Play Store, tant qu'on ne l'a pas débloqué dans leur fiche. */
    var refuse by mutableStateOf(false)
    private val role = registerForActivityResult(StartActivityForResult()) { app.journal.ouvrir(); refuse = Build.VERSION.SDK_INT >= 35 && !Appels.parDefaut(this) }

    @Composable override fun Accueil() = AccueilTelephone()
    override fun pret() = app.journal.liste.value != null || !permis(*APPELS)

    override fun onCreate(b: Bundle?) {
        app.journal.ouvrir()
        super.onCreate(b)
        if (b == null) recevoir(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        recevoir(i)
    }

    /** Un numéro à composer, venu d'une autre appli. Il s'affiche, il n'est jamais appelé tout seul. */
    private fun recevoir(i: Intent) {
        if (i.action != Intent.ACTION_DIAL && i.action != Intent.ACTION_VIEW) return
        while (pile.entrees.size > 1) pile.entrees.removeAt(pile.entrees.lastIndex)
        i.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart?.let { numero = it }
        onglet = if (i.action == Intent.ACTION_DIAL || i.data?.scheme == "tel") 2 else 0 // sinon, c'est la notification des appels manqués
    }

    fun devenirDefaut() {
        val i = if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_DIALER)
        else Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, packageName)
        role.launch(i)
    }

    companion object {
        fun clavier(c: Context) = Intent(c, TelephoneActivity::class.java).setAction(Intent.ACTION_DIAL)
    }
}

class EchoActivity : Activite() {
    /** Ce qui manque pour relier le PC en Bluetooth. */
    var bluetooth by mutableStateOf(Bluetooth.Etat.ABSENT)
        private set
    private val accord = registerForActivityResult(StartIntentSenderForResult()) { if (it.resultCode == RESULT_OK) Ecoute.relire() }
    private val allumer = registerForActivityResult(StartActivityForResult()) { if (it.resultCode == RESULT_OK) relierBluetooth() }

    @Composable override fun Accueil() {
        var pc by remember { mutableStateOf(Reglages.pc(this)?.nom) }
        var connecte by remember { mutableStateOf(EchoService.connecte) }
        var parBluetooth by remember { mutableStateOf(EchoService.parBluetooth) }
        DisposableEffect(Unit) {
            val f = { ev: String, _: Any? -> if (ev == "telephone") runOnUiThread { pc = Reglages.pc(this@EchoActivity)?.nom; connecte = EchoService.connecte; parBluetooth = EchoService.parBluetooth; bluetooth = Bluetooth.etat(this@EchoActivity) } }
            app.boite.ecouter(f)
            onDispose { app.boite.oublier(f) }
        }
        AccueilEcho(pc, connecte, parBluetooth)
    }

    override fun onResume() {
        super.onResume()
        bluetooth = Bluetooth.etat(this)
    }

    /** L'autorisation, puis l'allumage, puis l'appairage : ce qui manque, dans l'ordre. Android montre lui-même le code à comparer. */
    @SuppressLint("MissingPermission")
    fun relierBluetooth() {
        when (Bluetooth.etat(this)) {
            Bluetooth.Etat.INTERDIT -> avec(*Bluetooth.PERMISSION) { relierBluetooth() }
            Bluetooth.Etat.ETEINT -> allumer.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            Bluetooth.Etat.A_APPAIRER -> if (Bluetooth.pc(this)?.createBond() == true) dire("Accepte le même code sur ton PC") else lancer(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            else -> Unit
        }
    }

    /** La goutte de verre à la place des bulles de toutes les applis, ou les bulles d'Android comme avant. */
    fun bulles(verre: Boolean) {
        Bulles.vouloir(this, verre)
        val pc = Bluetooth.pc(this)
        if (verre && pc != null && !Bulles.associe(this)) Bulles.associer(this, pc, { accord.launch(IntentSenderRequest.Builder(it).build()) }) { dire("Android n'a pas trouvé ton PC. Allume son Bluetooth, puis réessaie.") }
        else Ecoute.relire()
        autorisations++
    }
}

/** L'appel en cours, par-dessus l'écran verrouillé s'il le faut. */
class AppelActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT).let { enableEdgeToEdge(it, it) }
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        if (intent.action == "repondre") Appels.repondre(this)
        setContent { EcranAppel(this) }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.action == "repondre") Appels.repondre(this)
    }

    override fun onStart() { super.onStart(); Appels.devant(true) }
    override fun onStop() { super.onStop(); Appels.devant(false) }

    companion object {
        fun ouvrir(c: Context): Intent = Intent(c, AppelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    }
}
