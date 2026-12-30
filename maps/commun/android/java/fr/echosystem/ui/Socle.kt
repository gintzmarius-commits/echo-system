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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.core.view.WindowCompat
import fr.echosystem.permis

/** Ce que toutes nos fenêtres ont en commun : le thème, la fluidité, les autorisations. */
abstract class Socle : ComponentActivity() {
    /** Avance quand une autorisation a pu changer. */
    var autorisations by mutableIntStateOf(0)
        protected set
    private var suite: (() -> Unit)? = null
    private val demande = registerForActivityResult(RequestMultiplePermissions()) { r ->
        reveiller()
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

    @Composable protected abstract fun Ecrans()
    /** Vrai quand le premier écran a de quoi s'afficher. */
    protected open fun pret() = true
    /** La fenêtre revient à l'écran, ou une autorisation vient d'être donnée. */
    protected open fun reveiller() = Unit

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
            Theme(nuit) { CompositionLocalProvider(LocalOverscrollFactory provides Rebonds) { Ecrans() } }
        }
        // L'écran de démarrage reste jusqu'à ce que la liste soit lue (300 ms au plus) : jamais de page vide.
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
        reveiller()
        autorisations++
    }

    /** Fait [f] si tout est autorisé, sinon demande d'abord. */
    fun avec(vararg p: String, f: () -> Unit) {
        if (permis(*p)) f() else { suite = f; demande.launch(arrayOf(*p)) }
    }

    fun copier(texte: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, texte))
        if (Build.VERSION.SDK_INT < 33) dire("Copié") // au-delà, Android le confirme lui-même
    }

    fun ouvrirFiche() = lancer(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    /** Ouvre une autre appli. Dit ce qui manque si aucune ne sait le faire. */
    fun lancer(i: Intent, sinon: String = "Aucune appli ne sait ouvrir ça.") {
        runCatching { startActivity(i) }.onFailure { dire(sinon) }
    }
}
