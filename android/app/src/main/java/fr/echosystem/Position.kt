package fr.echosystem

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.location.LocationManagerCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Où est le téléphone. Demandé à Android directement, sans passer par Google, et jamais enregistré. */
@SuppressLint("MissingPermission") // permise() est regardé avant chaque usage
object Position {
    val PERMISSION = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun permise(ctx: Context) = ctx.permis(Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun service(ctx: Context) = ctx.getSystemService(LocationManager::class.java)
    fun allumee(ctx: Context) = LocationManagerCompat.isLocationEnabled(service(ctx))

    private fun sources(m: LocationManager) = listOfNotNull(if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else null, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in m.allProviders }

    /** La position, à chaque changement. Une mesure plus vague que la précédente ne compte que si celle-ci date. */
    fun suivre(ctx: Context): Flow<Location> = callbackFlow {
        val m = service(ctx)
        var avant: Location? = null
        val f = object : LocationListener {
            override fun onLocationChanged(l: Location) {
                val a = avant
                if (a != null && l.accuracy > a.accuracy * 1.6f && l.time - a.time < 6000) return
                avant = l
                trySend(l)
            }
            // sans elles, Android 8 à 10 plantent quand on coupe la localisation
            override fun onProviderDisabled(p: String) = Unit
            override fun onProviderEnabled(p: String) = Unit
            @Deprecated("Plus appelée depuis Android 10") override fun onStatusChanged(p: String?, s: Int, b: Bundle?) = Unit
        }
        derniere(ctx)?.let(f::onLocationChanged)
        for (s in sources(m)) runCatching { m.requestLocationUpdates(s, 1000, 0f, f, Looper.getMainLooper()) } // le GPS veut la position précise
        awaitClose { m.removeUpdates(f) }
    }

    private fun derniere(ctx: Context) = service(ctx).let { m -> sources(m).mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }.filter { System.currentTimeMillis() - it.time < 600_000 }.maxByOrNull { it.time } }

    /** Pour le PC : une position fraîche, sinon la dernière connue. À ne pas appeler depuis l'écran. */
    fun maintenant(ctx: Context): Location {
        check(permise(ctx)) { "Ouvre Echo-maps sur ton téléphone et autorise la position." }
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
        return ici ?: derniere(ctx) ?: error("Ton téléphone n'arrive pas à se situer. Ouvre Echo-maps dessus, puis réessaie.")
    }
}
