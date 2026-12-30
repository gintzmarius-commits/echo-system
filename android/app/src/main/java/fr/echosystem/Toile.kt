package fr.echosystem

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Base64
import android.view.View
import android.view.ViewGroup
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
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import fr.echosystem.ui.dire
import fr.echosystem.ui.poids
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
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
    /** Celle de son fond, que la barre de verre recouvre. */
    var fond by mutableStateOf(Color.White)
    /** Ce qu'on en voyait la dernière fois. */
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
    /** Une vidéo en plein écran, et de quoi en sortir. */
    var plein: Pair<View, () -> Unit>? by mutableStateOf(null)
    /** La page défile : [dy] en pixels, et si elle est tout en haut. */
    var defile: (dy: Int, haut: Boolean) -> Unit = { _, _ -> }
    private val main = Handler(Looper.getMainLooper())
    private val dossierIcones = File(a.cacheDir, "sites").apply { mkdirs() }

    init {
        carnet.onglets.forEach { onglets += Onglet(it.url, it.titre).apply { icone = icone(it.url) } }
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
            photographier(ici)
            ici.vue?.onPause()
            ici = o
        }
        o.vu = System.nanoTime()
        reveiller(o)
        o.vue?.onResume()
        // shortcut: cinq pages vivantes, à régler sur la mémoire du téléphone si quelqu'un en garde plus de cinq sous la main.
        onglets.filter { it.vue != null && it !== ici }.sortedByDescending { it.vu }.drop(4).forEach(::endormir)
        garder()
    }

    /** Donne sa page à un onglet qui n'en a pas. */
    fun reveiller(o: Onglet) {
        if (o.url.isEmpty()) return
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
            o.vue!!.postVisualStateCallback(0, object : WebView.VisualStateCallback() { override fun onComplete(n: Long) { main.postDelayed({ o.attend = false }, 32) } })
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
        dossierIcones.listFiles()?.forEach(File::delete)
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

    /** Une image de ce qu'on voit, pour la grille des onglets. */
    fun photographier(o: Onglet = ici) {
        val v = o.vue ?: return
        if (v.width == 0 || o.attend || o.faute.isNotEmpty()) return
        val k = .5f
        runCatching {
            val b = createBitmap((v.width * k).toInt(), (v.height * k).toInt(), Bitmap.Config.RGB_565)
            Canvas(b).run { drawColor(android.graphics.Color.WHITE); scale(k, k); translate(-v.scrollX.toFloat(), -v.scrollY.toFloat()); v.draw(this) }
            o.image = b.asImageBitmap()
        }
    }

    fun garder() {
        val l = onglets.filter { it.url.isNotEmpty() }
        carnet.ouverts(l.map { PageWeb(it.url, it.titre) })
        a.getPreferences(0).edit().putInt("ici", l.indexOf(ici)).apply()
    }

    fun pause() { ici.vue?.onPause(); CookieManager.getInstance().flush(); garder(); carnet.ecrire() }
    fun reprise() { ici.vue?.onResume(); if (ici.vue == null) reveiller(ici) }
    fun detruire() { garder(); carnet.ecrire(); onglets.forEach { o -> o.vue?.destroy(); o.vue = null } }

    // ---- La page

    /** Chrome sans la marque des pages montrées dans une appli : certains sites leur servent une version au rabais. On dit qui on est. */
    private fun agent(bureau: Boolean): String {
        val s = WebSettings.getDefaultUserAgent(a).replace("; wv", "").replace("Version/4.0 ", "") + " EchoSystem/" + BuildConfig.VERSION_NAME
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
        }
        overScrollMode = View.OVER_SCROLL_NEVER
        // les barres d'Android et le clavier sont déjà comptés par la mise en page
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, _ -> WindowInsetsCompat.CONSUMED }
        setOnScrollChangeListener { _, _, y, _, avant -> if (o === ici) defile(y - avant, y <= 0) }
        setOnLongClickListener { tenir(this) }
        setDownloadListener { url, _, disposition, type, taille -> telecharger(url, disposition, type, taille) }
        webViewClient = Client(o)
        webChromeClient = Chrome(o)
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
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, nom)
                    .addRequestHeader("User-Agent", agent(ici.bureau))
                CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }
                ici.url.takeIf { it.startsWith("https:") && hoteDe(it) == hoteDe(url) }?.let { r.addRequestHeader("Referer", it) }
                runCatching { a.getSystemService(DownloadManager::class.java).enqueue(r) }.onSuccess { a.dire("Il arrive dans Fichiers, dans les téléchargements.") }.onFailure { a.dire("Le téléchargement n'a pas démarré.") }
            }
            if (Build.VERSION.SDK_INT < 29) a.avec(Manifest.permission.WRITE_EXTERNAL_STORAGE) { faire() } else faire()
        }
    }

    // ---- Les icônes des sites

    fun icone(url: String): Bitmap? = hoteDe(url).takeIf { it.isNotEmpty() }?.let { h -> File(dossierIcones, nomIcone(h)).takeIf(File::exists)?.let { BitmapFactory.decodeFile(it.path) } }
    private fun nomIcone(h: String) = h.filter { it.isLetterOrDigit() || it == '.' || it == '-' }.take(100) + ".png"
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

        override fun onPageStarted(v: WebView, url: String, b: Bitmap?) {
            if (hoteDe(url) != hoteDe(o.url)) o.icone = icone(url)
            if (pageSure(url)) o.url = url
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
        /** La couleur que la page annonce, sinon celle de son fond. Rien n'est changé dans la page. */
        const val TEINTE = "(()=>{const c=document.createElement('canvas').getContext('2d'),f=v=>{if(!v)return'';c.fillStyle='#010203';c.fillStyle=v;return c.fillStyle=='#010203'?'':c.fillStyle},m=[...document.querySelectorAll('meta[name=theme-color]')].find(m=>!m.media||matchMedia(m.media).matches),b=e=>e&&getComputedStyle(e).backgroundColor;d=[f(b(document.body)),f(b(document.documentElement))].find(v=>v&&v[0]=='#')||'#ffffff',h=f(m&&m.content);return[h&&h[0]=='#'?h:d,d]})()"
    }
}

/** readNBytes n'existe qu'à partir d'Android 13. */
private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val s = ByteArrayOutputStream()
    val t = ByteArray(16_384)
    while (s.size() < max) { val n = read(t); if (n < 0) break; s.write(t, 0, n) }
    return s.toByteArray()
}
