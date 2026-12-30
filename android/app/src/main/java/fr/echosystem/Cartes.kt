package fr.echosystem

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.net.Uri
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Echo-maps est une appli à part, libre et gratuite (dossier maps/). On ne lui parle que par les liens « geo: », comme à n'importe quelle carte. */
object Cartes {
    const val MAPS = "fr.echosystem.maps"
    private const val APK = "https://github.com/gintzmarius-commits/echo-system/releases/latest/download/Echo-maps.apk"

    fun installee(ctx: Context) = ctx.packageManager.getLaunchIntentForPackage(MAPS) != null

    /** Echo-maps, ou de quoi l'installer. */
    fun ouvrir(ctx: Context): Intent = (ctx.packageManager.getLaunchIntentForPackage(MAPS) ?: Intent(Intent.ACTION_VIEW, Uri.parse(APK))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Montre cet endroit dans Echo-maps, sinon dans l'appli de cartes du téléphone. */
    fun montrer(ctx: Context, geo: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(geo)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { if (installee(ctx)) setPackage(MAPS) }
}

/** Pour le PC : une position fraîche, sinon la dernière connue. À ne pas appeler depuis l'écran. */
@SuppressLint("MissingPermission") // permise() est regardé juste avant
fun Position.maintenant(ctx: Context): Location {
    check(permise(ctx)) { "Ouvre Echo-system sur ton téléphone et autorise la position." }
    check(allumee(ctx)) { "La localisation est éteinte sur ton téléphone." }
    derniere(ctx)?.takeIf { System.currentTimeMillis() - it.time < 20_000 }?.let { return it }
    val m = service(ctx)
    val fini = CountDownLatch(1)
    var ici: Location? = null
    val f = LocationListener { l ->
        ici = l
        if (System.currentTimeMillis() - l.time < 10_000) fini.countDown() // Android redonne d'abord la dernière connue : on a pu bouger depuis
    }
    for (s in sources(m)) runCatching { m.requestLocationUpdates(s, 0, 0f, f, Looper.getMainLooper()) }
    fini.await(9, TimeUnit.SECONDS)
    m.removeUpdates(f)
    return ici ?: derniere(ctx) ?: error("Ton téléphone n'arrive pas à se situer. Ouvre Echo-system dessus, puis réessaie.")
}
