package fr.echosystem.ui

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/**
 * Ce que le téléphone arrive vraiment à afficher, mesuré par Android à chaque image. Si la carte graphique ne suit pas le rythme de l'écran,
 * le verre s'allège d'un cran, et ce téléphone s'en souvient.
 */
object Fluidite : Window.OnFrameMetricsAvailableListener {
    /** 2 : tout. 1 : le milieu du verre est adouci à moindres frais. 0 : plus d'adoucissement. La courbure, elle, reste toujours. */
    var niveau by mutableIntStateOf(2)
        internal set
    /** Images par seconde pendant les animations, et part de celles qui arrivent trop tard. 0 tant qu'on n'a rien mesuré. */
    var rythme by mutableIntStateOf(0)
        private set
    var retard by mutableFloatStateOf(0f)
        private set
    /** Ce que l'écran sait faire. */
    var maximum by mutableIntStateOf(60)
        private set

    /** Faux pendant les essais automatiques : l'émulateur n'a pas de carte graphique, il finirait toujours à 0. */
    var allege = true

    private val fil by lazy { Handler(HandlerThread("fluidite").apply { start() }.looper) }
    private var reglages: SharedPreferences? = null
    private var cle = ""
    private const val LOT = 90
    private val ecarts = LongArray(LOT)
    private var n = 0
    private var tardives = 0
    private var lourdes = 0
    private var avant = 0L

    fun suivre(a: Activity, plusVite: Float) {
        maximum = plusVite.roundToInt()
        if (reglages == null) {
            // une nouvelle version a sa chance de faire mieux : on repart du verre complet
            cle = "niveau ${a.packageManager.getPackageInfo(a.packageName, 0).lastUpdateTime}"
            reglages = a.applicationContext.getSharedPreferences("fluidite", Context.MODE_PRIVATE).also { niveau = it.getInt(cle, 2) }
        }
        a.window.addOnFrameMetricsAvailableListener(this, fil)
    }

    override fun onFrameMetricsAvailable(w: Window, m: FrameMetrics, perdues: Int) {
        val t = m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
        val ecart = t - avant
        avant = t
        // seulement les images qui se suivent : une animation ou un défilement, pas un écran immobile
        if (ecart !in 1..60_000_000 || m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return
        val total = m.getMetric(FrameMetrics.TOTAL_DURATION)
        val limite = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.DEADLINE) else 1_000_000_000L / maximum
        val appli = m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) + m.getMetric(FrameMetrics.ANIMATION_DURATION) + m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) + m.getMetric(FrameMetrics.DRAW_DURATION)
        ecarts[n++] = ecart
        if (total > limite) { tardives++; if (appli < limite / 2) lourdes++ } // en retard à cause du dessin, pas du calcul de l'appli
        if (n < LOT) return
        ecarts.sort()
        rythme = (1e9 / ecarts[LOT / 2]).roundToInt()
        retard = tardives / LOT.toFloat()
        if (lourdes > LOT / 6 && niveau > 0 && allege) { niveau--; reglages?.edit()?.clear()?.putInt(cle, niveau)?.apply() }
        n = 0
        tardives = 0
        lourdes = 0
    }
}
