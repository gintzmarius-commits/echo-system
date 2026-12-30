package fr.echosystem

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.print.PrintManager
import android.util.Base64
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import fr.echosystem.ui.dire
import fr.echosystem.ui.poids
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONTokener

/** Un onglet. Sa page vit dans une [vue] d'Android ; un onglet qu'on n'a pas regardé depuis longtemps la rend, et la refait quand on y revient. */
@Stable
class Onglet(url: String, titre: String = "") {
    val id = suivant++
    /** Vide : l'accueil. */
    var url by mutableStateOf(url)
    var titre by mutableStateOf(titre)
    var icone: Bitmap? by mutableStateOf(null)
    /** La couleur du haut de la page : elle déborde derrière l'heure et la batterie. */
    var couleur: Color? by mutableStateOf(null)
    /** Celle de son fond. */
    var fond by mutableStateOf(Color.White)
    /** La page a posé quelque chose tout en bas, un menu ou un bandeau de cookies : sa couleur. Elle s'arrête alors au-dessus de la barre, pour que rien n'y soit caché. */
    var pied: Color? by mutableStateOf(null)
    /** Ce qu'on en voyait la dernière fois : tout l'écran, sans la barre. */
    var image: ImageBitmap? by mutableStateOf(null)
    var avance by mutableFloatStateOf(1f)
    var recule by mutableStateOf(false)
    var avancer by mutableStateOf(false)
    var faute by mutableStateOf("")
    var vue: WebView? by mutableStateOf(null)
    /** Vrai tant que sa page n'a rien dessiné depuis qu'elle est revenue devant : on montre [image] en attendant. */
    var attend by mutableStateOf(false)
    var bureau = false
    /** Ouvert par un autre onglet ou par une autre appli : le fermer y ramène. */
    var parent: Onglet? = null
    var externe = false
    /** De combien le doigt a levé sa carte. */
    var leve by mutableFloatStateOf(0f)
    internal var etat: Bundle? = null
    internal var vu = 0L
    val nom get() = titre.ifBlank { hoteDe(url).ifEmpty { "Nouvel onglet" } }

    private companion object { var suivant = 1L }
}

/** Ce qu'une page demande, et à quoi il faut répondre. */
sealed interface Demande {
    /** alert, confirm et prompt. [reponse] : null si on refuse. [champ] : ce qu'il y a déjà dans la case, null s'il n'y en a pas. */
    class Dire(val hote: String, val texte: String, val choix: Boolean, val champ: String?, val reponse: (String?) -> Unit) : Demande
    class Droit(val hote: String, val quoi: String, val reponse: (Boolean) -> Unit) : Demande
    class Telecharger(val nom: String, val detail: String, val oui: () -> Unit) : Demande
    /** Un appui long. */
    class Lien(val url: String, val image: String?) : Demande
}

/** Les onglets de Navigateur et leurs pages. Le moteur est celui d'Android, tenu à jour par le Play Store : le même que Chrome. */
@Stable
class Toile(private val a: NavigateurActivity) {
    val carnet = a.app.carnet
    val onglets = mutableStateListOf<Onglet>()
    var ici: Onglet by mutableStateOf(Onglet(""))
        private set
    var demande: Demande? by mutableStateOf(null)
    /** Les sites où on laisse tout passer. */
    var libres by mutableStateOf(a.getPreferences(0).getStringSet("libres", null)?.toSet() ?: emptySet())
        private set
    private val regies by lazy { a.assets.open("regies.txt").bufferedReader().useLines { l -> l.filter { !it.startsWith("#") }.toHashSet() } }
    /** Le moteur se prépare à côté : l'appli s'ouvre sans attendre. */
    private var pret = false
    /** Une vidéo en plein écran, et de quoi en sortir. */
    var plein: Pair<View, () -> Unit>? by mutableStateOf(null)
    /** La page défile : [dy] en pixels, et si elle est tout en haut ou tout en bas. */
    var defile: (dy: Int, haut: Boolean, bas: Boolean) -> Unit = { _, _, _ -> }
    private val main = Handler(Looper.getMainLooper())
    private val dossierIcones = File(a.cacheDir, "sites").apply { mkdirs() }
    private val dossierImages = File(a.cacheDir, "pages").apply { mkdirs() }

    init {
        Arrivages.suivre(a.applicationContext)
        carnet.onglets.forEach { onglets += Onglet(it.url, it.titre).apply { icone = icone(it.url) } }
        val suite = { if (!pret) { pret = true; if (!a.isDestroyed) reveiller(ici) } }
        atelier.execute { regies }
        WebViewCompat.startUpWebView(a.applicationContext, WebViewStartUpConfig.Builder(atelier).setShouldRunUiThreadStartUpTasks(false).build(), object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
            override fun onResult(r: WebViewStartUpResult) = suite()
            override fun onError(e: WebViewStartupException) = suite()
        })
        val devant = a.getPreferences(0).getInt("ici", -1)
        if (onglets.isEmpty()) onglets += ici else ici = onglets.getOrElse(devant) { onglets.last() }
    }

    // ---- Les onglets

    fun nouveau(url: String = "", devant: Boolean = true, parent: Onglet? = null): Onglet {
        if (url.isEmpty() && parent == null) onglets.firstOrNull { it.url.isEmpty() && it.vue == null }?.let { choisir(it); return it } // un seul accueil suffit
        val o = Onglet(url).apply { this.parent = parent; icone = icone(url) }
        onglets.add(if (parent != null) onglets.indexOf(parent) + 1 else onglets.size, o)
        // l'accueil vide qu'on quitte ne sert plus
        val vide = ici.takeIf { devant && it.url.isEmpty() && it.vue == null && url.isNotEmpty() }
        if (devant) choisir(o)
        if (vide != null) onglets.remove(vide)
        garder()
        return o
    }

    fun choisir(o: Onglet) {
        if (o !== ici) {
            photographier()
            ici.vue?.onPause()
            ici = o
        }
        o.vu = System.nanoTime()
        reveiller(o)
        o.vue?.onResume()
        onglets.filter { it.vue != null && it !== ici }.sortedByDescending { it.vu }.drop(2).forEach(::endormir)
        onglets.filter { it.image != null && it !== ici }.sortedByDescending { it.vu }.drop(8).forEach { it.image = null } // celles-là sont aussi sur le disque
        garder()
    }

    /** Le téléphone manque de mémoire : seule la page qu'on regarde reste. */
    fun alleger() = onglets.filter { it.vue != null && it !== ici }.forEach(::endormir)

    /** Donne sa page à un onglet qui n'en a pas. */
    fun reveiller(o: Onglet) {
        if (o.url.isEmpty() || !pret) return
        val v = o.vue
        if (v == null) {
            val w = creer(o)
            o.vue = w
            o.attend = o.image != null
            val e = o.etat
            o.etat = null
            if (e == null || w.restoreState(e) == null) w.loadUrl(o.url)
        } else o.attend = o.image != null
        if (o.attend) {
            o.vue!!.postVisualStateCallback(0, object : WebView.VisualStateCallback() { override fun onComplete(n: Long) { main.postDelayed({ o.attend = false }, 48) } })
            main.postDelayed({ o.attend = false }, 1500)
        }
    }

    private fun endormir(o: Onglet) {
        val v = o.vue ?: return
        o.etat = Bundle().also { v.saveState(it) }
        o.vue = null
        (v.parent as? ViewGroup)?.removeView(v)
        v.destroy()
    }

    /** Ferme un onglet. Renvoie faux s'il n'y a plus rien à montrer : on retourne à l'appli d'avant. */
    fun fermer(o: Onglet): Boolean {
        val i = onglets.indexOf(o)
        if (i < 0) return true
        onglets.removeAt(i)
        val reste = !(o.externe && o === ici)
        if (onglets.isEmpty()) onglets += Onglet("")
        if (o === ici) { val p = o.parent?.takeIf { it in onglets } ?: onglets[minOf(i, onglets.lastIndex)]; ici = p; choisir(p) }
        o.vue?.let { v -> o.vue = null; (v.parent as? ViewGroup)?.removeView(v); v.destroy() }
        garder()
        return reste
    }

    fun toutFermer() { while (onglets.any { it.url.isNotEmpty() || it.vue != null }) fermer(onglets.first { it.url.isNotEmpty() || it.vue != null }) }

    /** Les cookies, les fichiers et la mémoire que les sites ont laissés ici. */
    fun toutOublier() {
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        onglets.forEach { it.vue?.clearCache(true); it.etat = null }
        listOf(dossierIcones, dossierImages).forEach { d -> d.listFiles()?.forEach(File::delete) }
    }

    /** Ce qu'on a tapé, ou une adresse. */
    fun aller(texte: String, o: Onglet = ici) {
        val u = carnet.aller(texte)
        o.faute = ""
        val neuf = o.url.isEmpty()
        o.url = u
        if (neuf) o.titre = ""
        val v = o.vue
        if (v == null) reveiller(o) else v.loadUrl(u)
        garder()
    }

    fun recharger() { ici.faute = ""; ici.vue?.let { if (ici.avance < 1f) it.stopLoading() else if (it.url == null) it.loadUrl(ici.url) else it.reload() } }

    /** La page précédente ; sinon on referme ce qu'un autre onglet ou une autre appli a ouvert. Renvoie faux s'il n'y a nulle part où revenir. */
    fun reculer(): Boolean {
        val o = ici
        when {
            o.vue?.canGoBack() == true -> { o.faute = ""; o.vue!!.goBack() }
            parentOuvert(o) -> fermer(o)
            o.externe -> { fermer(o); a.moveTaskToBack(true) }
            else -> return false
        }
        return true
    }
    private fun parentOuvert(o: Onglet) = o.parent?.let { it in onglets } == true
    fun peutReculer(o: Onglet = ici) = o.recule || o.externe || parentOuvert(o)

    fun bureau() {
        val o = ici
        o.bureau = !o.bureau
        o.vue?.run { settings.userAgentString = agent(o.bureau); settings.loadWithOverviewMode = true; reload() }
    }

    /** La taille des lettres dans toutes les pages, en pour cent. */
    var lettres by mutableIntStateOf(a.getPreferences(0).getInt("lettres", 100))
        private set
    fun ecrireEn(n: Int) {
        lettres = n.coerceIn(50, 250)
        a.getPreferences(0).edit().putInt("lettres", lettres).apply()
        onglets.forEach { it.vue?.settings?.textZoom = lettres }
    }

    /** Android montre lui-même la page telle qu'elle sortira de l'imprimante, ou en PDF. */
    fun imprimer() { val v = ici.vue ?: return; a.getSystemService(PrintManager::class.java).print(ici.nom, v.createPrintDocumentAdapter(ici.nom), null) }

    // ---- Les pubs et les traqueurs

    fun libre(url: String) = hoteDe(url) in libres
    /** Laisse passer, ou arrête de nouveau, les régies sur ce site. */
    fun liberer(url: String, oui: Boolean) {
        libres = if (oui) libres + hoteDe(url) else libres - hoteDe(url)
        a.getPreferences(0).edit().putStringSet("libres", libres).apply()
        recharger()
    }
    private fun regie(hote: String): Boolean {
        var h = hote
        while ('.' in h) { if (h in regies) return true; h = h.substringAfter('.') }
        return false
    }

    // ---- Les images des pages, pour le carrousel

    /**
     * Copie ce que l'écran montre de la page, sans la redessiner : c'est la carte graphique qui le fait, en quelques millisecondes.
     * [ou] : là où elle est dans la fenêtre. [coins] : ses coins arrondis, 0 si elle prend tout l'écran ; la barre en cache alors le bas, qu'on remplit de sa couleur.
     */
    fun photographier(ou: Rect? = null, coins: Float = 0f) {
        val o = ici
        val v = o.vue ?: return
        val f = a.window.decorView
        if (ou == null && cartes || !v.isShown || f.width == 0 || o.attend || o.faute.isNotEmpty() || o.avance < .5f || a.isFinishing) return
        val r = ou ?: Rect(0, 0, f.width, f.height - cachee)
        if (r.isEmpty || !r.intersect(0, 0, f.width, f.height)) return
        val l = minOf(720, f.width)
        val h = l * f.height / f.width
        val b = createBitmap(l, minOf(h, l * r.height() / r.width()))
        val url = o.url
        val fond = (o.pied ?: o.fond).toArgb()
        val haut = (o.couleur ?: o.fond).toArgb()
        runCatching {
            PixelCopy.request(a.window, r, b, { ok ->
                if (ok == PixelCopy.SUCCESS) atelier.execute {
                    val image = createBitmap(l, h, Bitmap.Config.RGB_565)
                    Canvas(image).run {
                        drawColor(fond)
                        if (coins > 0) { save(); clipRect(0, 0, l, h / 2); drawColor(haut); restore(); clipPath(Path().apply { addRoundRect(0f, 0f, l.toFloat(), b.height.toFloat(), coins * l, coins * l, Path.Direction.CW) }) }
                        drawBitmap(b, 0f, 0f, null)
                    }
                    b.recycle()
                    main.post { if (o.url == url) o.image = image.asImageBitmap() }
                    fichierImage(url).runCatching { outputStream().use { image.compress(@Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP, 75, it) } }
                }
            }, main)
        }
    }
    /** Ce que la barre cache en bas de l'écran, en pixels. */
    var cachee = 0
    /** Les pages sont rangées en cartes : l'écran entier n'est plus l'image de celle-ci. */
    var cartes = false
    private fun fichierImage(url: String) = File(dossierImages, "${url.hashCode()}.webp")
    /** L'image gardée d'un onglet qu'on n'a pas regardé depuis longtemps. */
    fun retrouver(o: Onglet) { if (o.image == null && o.url.isNotEmpty()) atelier.execute { BitmapFactory.decodeFile(fichierImage(o.url).path)?.asImageBitmap()?.let { i -> main.post { if (o.image == null) o.image = i } } } }

    fun garder() {
        val l = onglets.filter { it.url.isNotEmpty() }
        carnet.ouverts(l.map { PageWeb(it.url, it.titre) })
        a.getPreferences(0).edit().putInt("ici", l.indexOf(ici)).apply()
    }

    fun pause() {
        ici.vue?.run { onPause(); if (!a.getSystemService(AudioManager::class.java).isMusicActive) pauseTimers() } // une page qu'on ne voit pas ne travaille pas, sauf si elle joue de la musique
        CookieManager.getInstance().flush()
        garder()
        atelier.execute {
            carnet.ecrire()
            val utiles = carnet.onglets.mapTo(HashSet()) { fichierImage(it.url).name }
            dossierImages.listFiles()?.filter { it.name !in utiles }?.forEach(File::delete)
        }
    }
    fun reprise() { ici.vue?.run { resumeTimers(); onResume() }; if (ici.vue == null) reveiller(ici) }
    fun detruire() { garder(); carnet.ecrire(); onglets.forEach { o -> o.vue?.destroy(); o.vue = null } }

    // ---- La page

    /** Chrome sans la marque des pages montrées dans une appli : certains sites leur servent une version au rabais, ou une vérification de plus. */
    private fun agent(bureau: Boolean): String {
        val s = WebSettings.getDefaultUserAgent(a).replace("; wv", "").replace("Version/4.0 ", "")
        return if (bureau) s.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile ", " ") else s
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun creer(o: Onglet) = WebView(a).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.run {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(true)
            userAgentString = agent(o.bureau)
            textZoom = lettres
            // la page précédente revient telle qu'elle était, sans rien recharger ; mais TalkBack lirait encore celle qu'on vient de quitter
            if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE) && !a.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled) WebSettingsCompat.setBackForwardCacheEnabled(this, true)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) WebViewCompat.addDocumentStartJavaScript(this, GOOGLE_SANS_BARRE, setOf("https://*.google.com", "https://*.google.fr") + if (BuildConfig.ESSAI) setOf("http://10.0.2.2:8099") else emptySet())
        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true) // cachée, elle rend sa mémoire la première
        overScrollMode = View.OVER_SCROLL_NEVER
        // les barres d'Android et le clavier sont déjà comptés par la mise en page
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, _ -> WindowInsetsCompat.CONSUMED }
        setOnScrollChangeListener { v, _, y, _, avant -> if (o === ici) { defile(y - avant, y <= 0, y + v.height >= (contentHeight * echelle(this)).toInt() - 2); regarderBas(o, 220) } }
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_UP) regarderBas(o, 450); false } // un bandeau qu'on vient de fermer
        setOnLongClickListener { tenir(this) }
        setDownloadListener { url, _, disposition, type, taille ->
            telecharger(url, disposition, type, taille)
            if (copyBackForwardList().size == 0) main.post { fermer(o) } // l'onglet n'était là que pour ce fichier
        }
        webViewClient = Client(o)
        webChromeClient = Chrome(o)
    }

    @Suppress("DEPRECATION") private fun echelle(v: WebView) = v.scale

    private var regard: Runnable? = null
    /** Regarde, une fois la page immobile, si elle a posé quelque chose tout en bas de l'écran. */
    private fun regarderBas(o: Onglet, dans: Long) {
        regard?.let(main::removeCallbacks)
        regard = Runnable {
            if (o === ici) o.vue?.evaluateJavascript(BAS + "(${if (o.pied != null) cachee / a.resources.displayMetrics.density else 0f})") { r -> o.pied = runCatching { Color(android.graphics.Color.parseColor(r.trim('"'))) }.getOrNull() }
        }.also { main.postDelayed(it, dans) }
    }

    private fun tenir(v: WebView): Boolean {
        val h = v.hitTestResult
        val image = h.extra?.takeIf { (h.type == WebView.HitTestResult.IMAGE_TYPE || h.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) && pageSure(it) }
        when (h.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> demande = Demande.Lien(h.extra ?: return false, null)
            WebView.HitTestResult.IMAGE_TYPE -> demande = Demande.Lien("", image ?: return false)
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> v.requestFocusNodeHref(Handler(Looper.getMainLooper()) { m -> demande = Demande.Lien(m.data.getString("url") ?: "", image); true }.obtainMessage())
            else -> return false
        }
        return true
    }

    fun telecharger(url: String, disposition: String? = null, type: String? = null, taille: Long = 0) {
        if (!pageSure(url)) { a.dire(if (url.startsWith("blob:")) "Ce site fabrique son fichier dans la page : ouvre-le sur ton PC pour le garder." else "Ce lien ne se télécharge pas."); return }
        val nom = URLUtil.guessFileName(url, disposition, type).replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").takeLast(120)
        demande = Demande.Telecharger(nom, listOfNotNull(poids(taille).takeIf { taille > 0 }, hoteDe(url)).joinToString(" · ")) {
            val faire = {
                val r = DownloadManager.Request(Uri.parse(url)).setTitle(nom).setMimeType(type)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, nom)
                    .addRequestHeader("User-Agent", agent(ici.bureau))
                CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }
                ici.url.takeIf { it.startsWith("https:") && hoteDe(it) == hoteDe(url) }?.let { r.addRequestHeader("Referer", it) }
                runCatching { Arrivages.lancer(a, r) }.onFailure { a.dire("Le téléchargement n'a pas démarré.") }
            }
            if (Build.VERSION.SDK_INT < 29) a.avec(Manifest.permission.WRITE_EXTERNAL_STORAGE) { faire() } else faire()
        }
    }

    // ---- Les icônes des sites

    fun icone(url: String): Bitmap? = iconeSite(a, url)
    /** Range l'icône d'un site, sauf si celle qu'on a est plus grande. */
    private fun ranger(o: Onglet, url: String, b: Bitmap) {
        if (hoteDe(o.url) != hoteDe(url)) return
        if ((o.icone?.width ?: 0) <= b.width) o.icone = b
        val f = File(dossierIcones, nomIcone(hoteDe(url).ifEmpty { return }))
        thread {
            val avant = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }
            if (avant.outWidth > b.width) return@thread
            runCatching { f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }
    /** L'icône telle qu'un favori la garde, et telle que le PC la montre. */
    fun enTexte(b: Bitmap?): String {
        if (b == null) return ""
        val s = ByteArrayOutputStream()
        (if (b.width > 96) b.scale(96, 96) else b).compress(Bitmap.CompressFormat.PNG, 100, s)
        return "data:image/png;base64," + Base64.encodeToString(s.toByteArray(), Base64.NO_WRAP)
    }

    // ---- Ce que dit le moteur

    private inner class Client(private val o: Onglet) : WebViewClient() {
        private fun suivre(v: WebView) { o.recule = v.canGoBack(); o.avancer = v.canGoForward() }
        @Volatile private var laisser = libre(o.url)

        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
            if (!r.isForMainFrame && !laisser && regie(r.url.host?.lowercase() ?: "")) WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) else null

        override fun onPageStarted(v: WebView, url: String, b: Bitmap?) {
            if (hoteDe(url) != hoteDe(o.url)) o.icone = icone(url)
            if (pageSure(url)) o.url = url
            laisser = libre(url)
            o.faute = ""
            o.avance = .1f
            suivre(v)
        }
        override fun onPageCommitVisible(v: WebView, url: String) = teinter(v)
        override fun onPageFinished(v: WebView, url: String) {
            o.avance = 1f
            suivre(v)
            teinter(v)
            garder()
            if (o === ici) { regarderBas(o, 300); main.postDelayed({ if (o === ici) regarderBas(o, 0) }, 2500) } // les bandeaux arrivent souvent après
        }
        override fun doUpdateVisitedHistory(v: WebView, url: String, encore: Boolean) {
            if (pageSure(url)) o.url = url
            suivre(v)
            // le titre arrive un peu après l'adresse
            if (!encore) main.postDelayed({ if (o.url == url && o.faute.isEmpty()) { carnet.visiter(url, o.titre); garder() } }, 900)
        }
        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
            if (!r.isForMainFrame) return
            o.faute = when (e.errorCode) { ERROR_HOST_LOOKUP -> if (a.enLigne()) "adresse" else "reseau"; ERROR_CONNECT, ERROR_TIMEOUT, ERROR_IO -> if (a.enLigne()) "reponse" else "reseau"; ERROR_FAILED_SSL_HANDSHAKE -> "securite"; ERROR_UNSUPPORTED_SCHEME -> ""; else -> "reponse" }
        }
        // jamais d'exception proposée : quelqu'un peut se faire passer pour ce site
        override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: SslError) { h.cancel(); if (e.url == v.url || hoteDe(e.url) == hoteDe(o.url)) o.faute = "securite" }

        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            val u = r.url
            if (u.scheme == "http" || u.scheme == "https" || u.scheme == "about" || u.scheme == "data" || u.scheme == "blob") return false
            if (r.isForMainFrame && (r.hasGesture() || r.isRedirect)) ailleurs("$u", v)
            return true
        }

        /** Le moteur de cette page s'est arrêté, souvent faute de mémoire : on la refera. */
        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
            onglets.filter { it.vue === v }.forEach { it.vue = null; if (it === ici) it.faute = "arret" }
            (v.parent as? ViewGroup)?.removeView(v)
            v.destroy()
            return true
        }

        private fun teinter(v: WebView) = v.evaluateJavascript(TEINTE) { r ->
            val (haut, fond) = runCatching { (JSONTokener(r).nextValue() as JSONArray).textes().map { Color(android.graphics.Color.parseColor(it)) } }.getOrNull()?.takeIf { it.size == 2 } ?: return@evaluateJavascript
            o.couleur = haut
            o.fond = fond
            v.setBackgroundColor(fond.toArgb())
        }
    }

    /** Un lien vers une autre appli : appeler, écrire, une carte, le Play Store… Jamais vers une appli qui n'attend pas de liens du web. */
    private fun ailleurs(url: String, v: WebView) {
        val i = runCatching { if (url.startsWith("intent:")) Intent.parseUri(url, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(url)) }.getOrNull() ?: return
        val secours = i.getStringExtra("browser_fallback_url")
        i.addCategory(Intent.CATEGORY_BROWSABLE)
        i.component = null
        i.selector = null
        i.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        i.replaceExtras(null as Bundle?)
        runCatching { a.startActivity(i) }.onFailure { if (secours != null && pageSure(secours)) v.loadUrl(secours) else a.dire("Aucune appli ne sait ouvrir ce lien.") }
    }

    private inner class Chrome(private val o: Onglet) : WebChromeClient() {
        override fun onProgressChanged(v: WebView, n: Int) { o.avance = n / 100f }
        override fun onReceivedTitle(v: WebView, t: String?) { if (!t.isNullOrBlank() && !t.startsWith("http")) { o.titre = t; garder() } }
        override fun onReceivedIcon(v: WebView, b: Bitmap?) { if (b != null) ranger(o, v.url ?: "", b) }
        /** La grande icône, celle que les sites prévoient pour l'écran d'accueil. */
        override fun onReceivedTouchIconUrl(v: WebView, u: String, precomposee: Boolean) {
            val page = v.url ?: return
            if (!u.startsWith("https://") || (icone(page)?.width ?: 0) >= 96) return
            thread {
                runCatching {
                    val c = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 8000 }
                    val b = c.inputStream.use { it.readNBytesCompat(600_000) }
                    val i = BitmapFactory.decodeByteArray(b, 0, b.size) ?: return@runCatching
                    main.post { ranger(o, page, if (i.width > 180) i.scale(180, 180) else i) }
                }
            }
        }

        override fun onJsAlert(v: WebView, u: String, t: String, r: JsResult) = dire(u, t, false, null) { r.confirm() }
        override fun onJsConfirm(v: WebView, u: String, t: String, r: JsResult) = dire(u, t, true, null) { if (it != null) r.confirm() else r.cancel() }
        override fun onJsPrompt(v: WebView, u: String, t: String, d: String?, r: JsPromptResult) = dire(u, t, true, d ?: "") { if (it != null) r.confirm(it) else r.cancel() }
        override fun onJsBeforeUnload(v: WebView, u: String, t: String, r: JsResult) = dire(u, "Quitter cette page ? Ce que tu y as écrit sera perdu.", true, null) { if (it != null) r.confirm() else r.cancel() }
        private fun dire(u: String, t: String, choix: Boolean, champ: String?, f: (String?) -> Unit): Boolean {
            // une page qu'on ne regarde pas n'a pas à poser de question
            if (o !== ici || demande != null) f(null) else demande = Demande.Dire(hoteDe(u), t.take(2000), choix, champ, f)
            return true
        }

        override fun onPermissionRequest(r: PermissionRequest) {
            val veut = r.resources.mapNotNull { when (it) { PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Triple(it, "ta caméra", Manifest.permission.CAMERA); PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Triple(it, "ton micro", Manifest.permission.RECORD_AUDIO); else -> null } }
            val protege = r.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID } // les vidéos protégées : rien à demander
            if (veut.isEmpty()) { if (protege.isEmpty()) r.deny() else r.grant(protege.toTypedArray()); return }
            if (o !== ici) return r.deny()
            demande = Demande.Droit(hoteDe("${r.origin}"), veut.joinToString(" et ") { it.second }) { oui ->
                if (oui) a.avec(*veut.map { it.third }.toTypedArray()) { r.grant(veut.map { it.first }.toTypedArray()) } else r.deny()
            }
        }
        override fun onGeolocationPermissionsShowPrompt(origine: String, r: GeolocationPermissions.Callback) {
            if (o !== ici) return r.invoke(origine, false, false)
            demande = Demande.Droit(hoteDe(origine), "ta position") { oui -> if (oui) a.avec(*Position.PERMISSION) { r.invoke(origine, true, false) } else r.invoke(origine, false, false) }
        }

        override fun onShowFileChooser(v: WebView, r: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean = a.choisirFichiers(r, p)

        override fun onCreateWindow(v: WebView, dialogue: Boolean, geste: Boolean, m: Message): Boolean {
            if (!geste) return false // une fenêtre que personne n'a demandée
            val n = nouveau(parent = o)
            val w = creer(n)
            n.vue = w
            (m.obj as WebView.WebViewTransport).webView = w
            m.sendToTarget()
            return true
        }
        override fun onCloseWindow(v: WebView) { if (o.parent != null) fermer(o) }

        override fun onShowCustomView(v: View, r: CustomViewCallback) { plein = v to { r.onCustomViewHidden() } }
        override fun onHideCustomView() { plein = null }
        override fun getDefaultVideoPoster(): Bitmap = createBitmap(1, 1)
    }

    private companion object {
        /** Les images et les listes, un travail après l'autre, loin de ce qui s'affiche. */
        val atelier: ExecutorService = Executors.newSingleThreadExecutor()
        /** Notre barre fait déjà ce travail. Sur ses pages de résultats, celle de Google disparaît avant même d'être dessinée. */
        const val GOOGLE_SANS_BARRE = "if(top===self&&location.pathname==='/search'){const s=new CSSStyleSheet();s.replaceSync('form[role=search],header:has(form[role=search]),body *:has(>*>#searchform){display:none!important}');document.adoptedStyleSheets=[...document.adoptedStyleSheets,s]}"
        /**
         * Ce que la page a posé tout en bas et qui n'en bouge pas : sa couleur, ou rien. Ou bien elle tient tout entière sur l'écran, avec un bouton que la barre
         * cacherait. [d] : ce qu'on lui a déjà retiré en bas ; sans lui, elle demanderait la place puis la rendrait sans fin.
         */
        const val BAS = "(d=>{const s=document.scrollingElement;if(s&&s.scrollHeight<=innerHeight+d+1&&(d||[.1,.3,.5,.7,.9].some(x=>[12,40,66].some(y=>document.elementFromPoint(innerWidth*x,innerHeight-y)?.closest('a,button,input,select,textarea,[role=button]'))))){const c=document.createElement('canvas').getContext('2d');c.fillStyle='#ffffff';for(const e of[document.documentElement,document.body]){const b=getComputedStyle(e).backgroundColor;if(!/, 0\\)$/.test(b))c.fillStyle=b}return c.fillStyle}for(const x of[.5,.12,.88])for(let e=document.elementFromPoint(innerWidth*x,innerHeight-6);e&&e!==document.body&&e!==document.documentElement;e=e.parentElement){const p=getComputedStyle(e).position;if(p!=='fixed'&&p!=='sticky')continue;for(let f=document.elementFromPoint(innerWidth*x,innerHeight-2);f;f=f.parentElement){const c=document.createElement('canvas').getContext('2d');c.fillStyle='#010203';c.fillStyle=getComputedStyle(f).backgroundColor;if(c.fillStyle[0]==='#'&&c.fillStyle!=='#010203')return c.fillStyle}return'#ffffff'}return''})"
        /** La couleur que la page annonce, sinon celle de son fond. Rien n'est changé dans la page. */
        const val TEINTE = "(()=>{const c=document.createElement('canvas').getContext('2d'),f=v=>{if(!v)return'';c.fillStyle='#010203';c.fillStyle=v;return c.fillStyle=='#010203'?'':c.fillStyle},m=[...document.querySelectorAll('meta[name=theme-color]')].find(m=>!m.media||matchMedia(m.media).matches),b=e=>e&&getComputedStyle(e).backgroundColor;d=[f(b(document.body)),f(b(document.documentElement))].find(v=>v&&v[0]=='#')||'#ffffff',h=f(m&&m.content);return[h&&h[0]=='#'?h:d,d]})()"
    }
}

private fun nomIcone(h: String) = h.filter { it.isLetterOrDigit() || it == '.' || it == '-' }.take(100) + ".png"
/** L'icône d'un site qu'on a déjà ouvert. */
fun iconeSite(c: Context, url: String): Bitmap? = hoteDe(url).takeIf { it.isNotEmpty() }?.let { h -> File(File(c.cacheDir, "sites"), nomIcone(h)).takeIf(File::exists)?.let { BitmapFactory.decodeFile(it.path) } }

/** readNBytes n'existe qu'à partir d'Android 13. */
private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val s = ByteArrayOutputStream()
    val t = ByteArray(16_384)
    while (s.size() < max) { val n = read(t); if (n < 0) break; s.write(t, 0, n) }
    return s.toByteArray()
}
