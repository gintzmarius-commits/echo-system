package fr.echosystem

import android.app.NotificationChannel
import android.app.NotificationManager
import android.bluetooth.BluetoothDevice
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.util.Log

/**
 * Les bulles qu'Android fait surgir en haut de l'écran, remplacées par notre goutte de verre pour toutes les applis.
 * Leur notification reste où elle est, avec son son et ses boutons : on baisse seulement son canal d'un cran, comme dans les réglages d'Android.
 * Android ne le permet qu'à une appli associée à un appareil : ici, le PC. Chaque canal baissé est noté, pour pouvoir tout remettre.
 */
object Bulles {
    /** Un canal qui sert aux appels ou aux alarmes, ou que l'utilisateur a remis lui-même : on n'y touche plus. */
    private const val JAMAIS = -1

    private fun carnet(ctx: Context) = ctx.getSharedPreferences("bulles", Context.MODE_PRIVATE)
    private fun cle(pkg: String, u: UserHandle, canal: String) = "${u.hashCode()}|$pkg|$canal" // hashCode : le numéro de l'utilisateur Android

    @Suppress("DEPRECATION") // la suivante demande Android 13
    fun associe(ctx: Context) = runCatching { ctx.getSystemService(CompanionDeviceManager::class.java)?.associations }.getOrNull().orEmpty().isNotEmpty()

    fun voulues(ctx: Context) = !ctx.getSharedPreferences("echo", Context.MODE_PRIVATE).getBoolean("bulles d'Android", false)
    fun vouloir(ctx: Context, oui: Boolean) = ctx.getSharedPreferences("echo", Context.MODE_PRIVATE).edit().putBoolean("bulles d'Android", !oui).apply()

    fun actives(ctx: Context) = voulues(ctx) && Notifs.remplace(ctx) && associe(ctx)

    /** Android demande lui-même l'accord de l'utilisateur, dans sa propre fenêtre. */
    fun associer(ctx: Context, pc: BluetoothDevice, demander: (IntentSender) -> Unit, rate: () -> Unit) {
        val r = AssociationRequest.Builder().addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(pc.address).build()).setSingleDevice(true).build()
        runCatching {
            ctx.getSystemService(CompanionDeviceManager::class.java).associate(r, object : CompanionDeviceManager.Callback() {
                @Deprecated("Remplacée par onAssociationPending dans Android 13, qui l'appelle encore")
                override fun onDeviceFound(i: IntentSender) = demander(i)
                override fun onFailure(e: CharSequence?) { Log.w("Echo", "association : $e"); rate() }
            }, null)
        }.onFailure { Log.w("Echo", "association", it); rate() }
    }

    /** Empêche ce canal de faire surgir ses bulles. La notification qui vient d'arriver, Android l'a déjà montrée. */
    fun baisser(e: NotificationListenerService, pkg: String, u: UserHandle, c: NotificationChannel) {
        val k = cle(pkg, u, c.id)
        if (carnet(e).getInt(k, 0) == JAMAIS) return
        val avant = c.importance
        regler(e, pkg, u, c, NotificationManager.IMPORTANCE_DEFAULT).onSuccess { carnet(e).edit().putInt(k, avant).apply() }
    }

    /** Ce canal annonce des appels ou des alarmes, ou l'utilisateur veut sa bulle. Vrai si on l'avait baissé. */
    fun laisser(e: NotificationListenerService, pkg: String, u: UserHandle, c: NotificationChannel): Boolean {
        val k = cle(pkg, u, c.id)
        val avant = carnet(e).getInt(k, 0)
        if (avant == JAMAIS) return false
        carnet(e).edit().putInt(k, JAMAIS).apply()
        if (avant > c.importance) regler(e, pkg, u, c, avant)
        return avant > 0
    }

    fun baisse(ctx: Context, pkg: String, u: UserHandle, canal: String) = carnet(ctx).getInt(cle(pkg, u, canal), 0) > 0

    /** Remet tous les canaux comme on les a trouvés. */
    fun rendre(e: NotificationListenerService) {
        val baisses = carnet(e).all.filterValues { it is Int && it > 0 }
        if (baisses.isEmpty() || !associe(e)) return // sans l'association, Android refuserait : on garde la liste
        for ((k, avant) in baisses) {
            val (qui, pkg, canal) = k.split('|', limit = 3)
            val u = UserHandle.getUserHandleForUid(qui.toInt() * 100_000)
            runCatching { e.getNotificationChannels(pkg, u) }.getOrNull()?.firstOrNull { it.id == canal }
                ?.takeIf { it.importance == NotificationManager.IMPORTANCE_DEFAULT }?.let { regler(e, pkg, u, it, avant as Int) }
        }
        carnet(e).edit().apply { baisses.keys.forEach(::remove) }.apply()
    }

    private fun regler(e: NotificationListenerService, pkg: String, u: UserHandle, c: NotificationChannel, importance: Int) = runCatching {
        c.importance = importance
        e.updateNotificationChannel(pkg, u, c)
        Log.i("Echo", "bulles : $pkg ${c.id} passe à $importance")
    }.onFailure { Log.w("Echo", "bulles : $pkg ${c.id}", it) }
}
