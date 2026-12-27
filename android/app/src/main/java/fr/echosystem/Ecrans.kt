package fr.echosystem

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONObject
import java.util.concurrent.Executors

private const val SITE = "https://appassets.androidplatform.net/"

/** Une page de l'interface commune, affichée plein écran. window.EchoPont remplace le serveur du PC. */
abstract class Ecran(private val page: String) : ComponentActivity() {
    protected val app get() = application as Echo
    protected lateinit var web: WebView
    private val taches = Executors.newFixedThreadPool(3)
    private val ecoute: (String, Any?) -> Unit = { ev, p -> evenement(ev, p) }

    fun evenement(ev: String, p: Any?) {
        val o = JSONObject().put("ev", ev).put("p", p ?: JSONObject.NULL)
        runOnUiThread { web.evaluateJavascript("window.EchoEvenement?.($o)", null) }
    }

    /** Répond à l'interface. Appelé hors du fil principal. */
    protected open fun appel(chemin: String, corps: String): Any =
        if (chemin.startsWith("tel/")) app.boite.repondre(chemin.substring(4), JSONObject(corps)) else true

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val nuit = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = !nuit; isAppearanceLightNavigationBars = !nuit }
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false

        val fichiers = WebViewAssetLoader.Builder().addPathHandler("/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web = WebView(this)
        web.setBackgroundColor(getColor(R.color.fond))
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.settings.textZoom = 100
        web.addJavascriptInterface(Pont(), "EchoPont")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, q: WebResourceRequest): WebResourceResponse? {
                val chemin = q.url.path ?: ""
                if (chemin.startsWith("/api/image/")) return runCatching {
                    val (type, o) = app.boite.image(q.url.lastPathSegment!!)
                    WebResourceResponse(type, null, o.inputStream())
                }.getOrElse { WebResourceResponse("text/plain", "utf-8", 404, "Introuvable", null, null) }
                return fichiers.shouldInterceptRequest(q.url)
            }
            // rien d'autre que nos pages dans cette fenêtre : EchoPont donne accès aux messages
            override fun shouldOverrideUrlLoading(v: WebView, q: WebResourceRequest) = !q.url.toString().startsWith(SITE)
            override fun onPageFinished(v: WebView, url: String) = ViewCompat.requestApplyInsets(v)
        }
        setContentView(web)
        ViewCompat.setOnApplyWindowInsetsListener(web) { v, i ->
            val barres = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val clavier = i.getInsets(WindowInsetsCompat.Type.ime()).bottom
            (v.layoutParams as android.view.ViewGroup.MarginLayoutParams).let { if (it.bottomMargin != clavier) { it.bottomMargin = clavier; v.requestLayout() } }
            val d = resources.displayMetrics.density
            web.evaluateJavascript("document.documentElement.style.cssText += ';--haut:${barres.top / d}px;--bas:${if (clavier > 0) 0f else barres.bottom / d}px'", null)
            WindowInsetsCompat.CONSUMED
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = web.evaluateJavascript("window.EchoRetour?.() === true") { if (it != "true") moveTaskToBack(true) }
        })
        app.boite.ecouter(ecoute)
        web.loadUrl(SITE + page)
    }

    override fun onDestroy() {
        app.boite.oublier(ecoute)
        taches.shutdown()
        web.destroy()
        super.onDestroy()
    }

    private inner class Pont {
        @JavascriptInterface fun appeler(no: Int, chemin: String, corps: String) = taches.execute {
            val r = runCatching { appel(chemin, corps) }
            val v = r.getOrElse { JSONObject().put("erreur", it.message ?: "Erreur") }
            runOnUiThread { web.evaluateJavascript("window.EchoReponse($no, ${r.isSuccess}, $v)", null) }
        }
    }
}

class MessagesActivity : Ecran("messages.html") {
    override fun appel(chemin: String, corps: String): Any = when (chemin) {
        "etat" -> JSONObject().put("relie", true).put("connecte", true).put("nom", "")
        else -> super.appel(chemin, corps)
    }

    override fun onResume() {
        super.onResume()
        // sans autorisation, la page Echo-system explique quoi faire
        if (!app.boite.smsPermis) { startActivity(Intent(this, EchoActivity::class.java)); finish() } else app.demarrer()
    }
}

class EchoActivity : Ecran("telephone.html") {
    private val demander = registerForActivityResult(RequestMultiplePermissions()) { r ->
        refus = r[Manifest.permission.READ_SMS] == false
        app.demarrer()
        rafraichir()
    }
    private val scanner = registerForActivityResult(ScanContract()) { r ->
        val texte = r.contents ?: return@registerForActivityResult
        propose = Association.depuisQR(texte)
        // L'utilisateur confirme toujours : un QR piégé donnerait accès à tous ses SMS.
        evenement("scan", propose?.nom)
    }
    @Volatile private var propose: Association? = null
    @Volatile private var refus = false

    override fun onResume() {
        super.onResume()
        app.demarrer()
        rafraichir()
    }

    private fun rafraichir() = evenement("telephone", null)

    override fun appel(chemin: String, corps: String): Any {
        when (chemin) {
            "etat" -> return JSONObject()
                .put("sms", app.boite.smsPermis)
                .put("refus", refus)
                .put("rcs", NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName))
                .put("fond", getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
                .put("xiaomi", Build.MANUFACTURER.equals("xiaomi", true))
                .put("pc", Reglages.pc(this)?.nom ?: "")
                .put("connecte", EchoService.connecte)
            "sms" -> runOnUiThread { demander.launch(PERMISSIONS) }
            "fiche" -> ouvrir(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
            "rcs" -> ouvrir(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, false)
            "fond" -> ouvrir(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true)
            "messages" -> runOnUiThread { startActivity(Intent(this, MessagesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "scanner" -> runOnUiThread {
                scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Vise le code affiché par Echo-system sur le PC").setBeepEnabled(false).setOrientationLocked(true))
            }
            "relier" -> runOnUiThread { propose?.let(app::relier); propose = null }
            "oublier" -> runOnUiThread { app.relier(null) }
        }
        return true
    }

    private fun ouvrir(action: String, nous: Boolean) = runOnUiThread {
        runCatching { startActivity(Intent(action).apply { if (nous) data = Uri.parse("package:$packageName") }) }
    }

    private companion object {
        val PERMISSIONS = listOfNotNull(
            Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS,
            Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= 33 },
        ).toTypedArray()
    }
}
