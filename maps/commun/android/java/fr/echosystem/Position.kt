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
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Où est le téléphone. Demandé à Android directement, sans passer par Google, et jamais enregistré. */
@SuppressLint("MissingPermission") // permise() est regardé avant chaque usage
object Position {
    val PERMISSION = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun permise(ctx: Context) = ctx.permis(Manifest.permission.ACCESS_COARSE_LOCATION)
    internal fun service(ctx: Context) = ctx.getSystemService(LocationManager::class.java)
    fun allumee(ctx: Context) = LocationManagerCompat.isLocationEnabled(service(ctx))

    internal fun sources(m: LocationManager) = listOfNotNull(if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else null, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in m.allProviders }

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

    internal fun derniere(ctx: Context) = service(ctx).let { m -> sources(m).mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }.filter { System.currentTimeMillis() - it.time < 600_000 }.maxByOrNull { it.time } }
}
