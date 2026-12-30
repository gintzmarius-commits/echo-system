package fr.echosystem

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.provider.CallLog.Calls
import android.telecom.TelecomManager
import kotlinx.coroutines.flow.MutableStateFlow

/** Les appels passés, reçus et manqués. */
class Journal(private val ctx: Context) {
    private val fond = Handler(HandlerThread("journal").apply { start() }.looper)
    private var observe = false
    val liste = MutableStateFlow<List<Appel>?>(null)

    fun ouvrir() { fond.post { charger() } }
    /** Pour le PC : la liste, lue maintenant si elle ne l'a jamais été. */
    fun lire(): List<Appel> { if (liste.value == null) charger(); return liste.value ?: error("Ouvre Téléphone sur ton smartphone et autorise le journal d'appels.") }

    @Synchronized private fun charger() {
        if (!ctx.permis(Manifest.permission.READ_CALL_LOG)) return
        if (!observe) {
            observe = true
            ctx.contentResolver.registerContentObserver(Calls.CONTENT_URI, true, object : ContentObserver(fond) {
                override fun onChange(selfChange: Boolean) = charger()
            })
        }
        val l = ArrayList<Appel>()
        ctx.contentResolver.query(Calls.CONTENT_URI.buildUpon().appendQueryParameter(Calls.LIMIT_PARAM_KEY, "600").build(),
            arrayOf(Calls._ID, Calls.NUMBER, Calls.TYPE, Calls.DATE, Calls.DURATION, Calls.NUMBER_PRESENTATION), null, null, Calls.DEFAULT_SORT_ORDER)?.use {
            while (it.moveToNext()) {
                val a = Appel(it.getLong(0), if (it.getInt(5) == Calls.PRESENTATION_ALLOWED) it.getString(1) ?: "" else "", it.getInt(2), it.getLong(3), it.getLong(4), 1)
                val d = l.lastOrNull()
                if (d != null && cleNumero(d.num) == cleNumero(a.num) && (d.type == Calls.MISSED_TYPE) == (a.type == Calls.MISSED_TYPE)) l[l.size - 1] = d.copy(nombre = d.nombre + 1)
                else l += a
            }
        }
        liste.value = l
    }

    companion object {
        /** Lance l'appel. Android demande lui-même la carte SIM s'il y en a deux. */
        @SuppressLint("MissingPermission")
        fun appeler(ctx: Context, num: String) {
            check(ctx.permis(Manifest.permission.CALL_PHONE)) { "Ouvre Téléphone sur ton smartphone et autorise les appels." }
            ctx.getSystemService(TelecomManager::class.java).placeCall(if (num == "messagerie") Uri.fromParts("voicemail", "", null) else numeroUri(num), Bundle())
        }
    }
}
