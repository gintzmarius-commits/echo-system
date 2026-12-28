@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") // CallAudioState et setAudioRoute : leurs remplaçants n'existent qu'à partir d'Android 14

package fr.echosystem

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Un appel tel que l'écran le montre. L'objet d'Android change sous nos pieds, celui-ci est une photo à un instant. */
class AppelEnCours(val appel: Call, val nomReseau: String, val num: String, val etat: Int, val debut: Long, val conference: Boolean, val fusionnable: Boolean, val pausable: Boolean) {
    val sonne get() = etat == Call.STATE_RINGING
    val actif get() = etat == Call.STATE_ACTIVE
    val pause get() = etat == Call.STATE_HOLDING
}

/** Les appels en cours quand Téléphone est l'appli d'appel par défaut. */
object Appels {
    val liste = MutableStateFlow<List<AppelEnCours>>(emptyList())
    val son = MutableStateFlow<CallAudioState?>(null)
    @Volatile var service: ServiceAppels? = null
    /** Notre écran d'appel est affiché : la notification n'a pas à passer par-dessus. */
    var ecranVisible = false
        private set
    fun devant(oui: Boolean) { ecranVisible = oui; service?.notifier() }

    fun repondre() { liste.value.firstOrNull { it.sonne }?.appel?.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY) }

    /** Refuse l'appel qui sonne, sinon raccroche l'appel actif. */
    fun raccrocher() {
        val l = liste.value
        val a = l.firstOrNull { it.sonne } ?: l.firstOrNull { !it.pause } ?: l.firstOrNull() ?: return
        if (a.sonne) a.appel.reject(false, null) else a.appel.disconnect()
    }

    fun micro(coupe: Boolean) { service?.setMuted(coupe) }
    fun sortie(route: Int) { service?.setAudioRoute(route) }
    fun hautParleur(oui: Boolean) = sortie(if (oui) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_WIRED_OR_EARPIECE)
    fun choisirCarte(a: AppelEnCours, h: PhoneAccountHandle) = a.appel.phoneAccountSelected(h, false)

    private val touches = Executors.newSingleThreadExecutor()
    /** Une touche du clavier pendant l'appel : « tapez 1 ». Trop brève, le serveur vocal ne l'entendrait pas. */
    fun touche(c: Char, a: Call? = liste.value.firstOrNull { it.actif }?.appel) {
        if (a != null) touches.execute { a.playDtmfTone(c); Thread.sleep(150); a.stopDtmfTone(); Thread.sleep(60) }
    }

    /** Pour le PC : les appels en cours, et si Téléphone a la main dessus. depuis : une durée, car les deux appareils n'ont pas la même heure. */
    fun json(ctx: Context): JSONObject {
        val rep = (ctx.applicationContext as Echo).repertoire
        return JSONObject().put("defaut", parDefaut(ctx)).put("muet", son.value?.isMuted == true).put("hautparleur", son.value?.route == CallAudioState.ROUTE_SPEAKER)
            .put("liste", JSONArray(liste.value.map { a ->
                JSONObject().put("etat", when { a.sonne -> "sonne"; a.actif -> "actif"; a.pause -> "pause"; else -> "appelle" }).put("nom", ServiceAppels.nomAppel(ctx, a)).put("num", a.num)
                    .put("photo", rep.qui(a.num)?.photo ?: "").put("depuis", if (a.debut > 0) System.currentTimeMillis() - a.debut else 0)
            }))
    }

    fun parDefaut(ctx: Context) = ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage == ctx.packageName
}

class ServiceAppels : InCallService() {
    private val appels = ArrayList<Call>()
    private val nm get() = getSystemService(NotificationManager::class.java)
    private var montre = ""

    private val suivi = object : Call.Callback() {
        override fun onStateChanged(c: Call, etat: Int) = publier()
        override fun onDetailsChanged(c: Call, d: Call.Details) = publier()
        override fun onConferenceableCallsChanged(c: Call, l: MutableList<Call>) = publier()
        override fun onParentChanged(c: Call, parent: Call?) = publier()
        override fun onChildrenChanged(c: Call, enfants: MutableList<Call>) = publier()
    }

    override fun onCreate() {
        super.onCreate()
        nm.createNotificationChannel(NotificationChannel("sonne", "Appels entrants", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) }) // Android fait déjà sonner
        nm.createNotificationChannel(NotificationChannel("appel", "Appel en cours", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onCallAdded(c: Call) {
        Appels.service = this
        appels += c
        c.registerCallback(suivi)
        publier()
        // Un appel entrant s'annonce par la notification plein écran. Si elle est interdite, l'écran s'ouvre directement : un appel ne se rate pas.
        val muette = !nm.areNotificationsEnabled() || Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()
        if (c.state != Call.STATE_RINGING || muette) startActivity(AppelActivity.ouvrir(this))
    }

    override fun onCallRemoved(c: Call) {
        c.unregisterCallback(suivi)
        appels -= c
        publier()
        if (appels.isEmpty()) Appels.service = null
    }

    override fun onCallAudioStateChanged(s: CallAudioState) { Appels.son.value = s }

    override fun onDestroy() {
        Appels.service = null
        Appels.liste.value = emptyList()
        nm.cancel(NOTIF)
        super.onDestroy()
    }

    private fun publier() {
        Appels.liste.value = appels.filter { it.parent == null && it.state != Call.STATE_DISCONNECTED }.map { c ->
            val d = c.details
            AppelEnCours(c, d.callerDisplayName ?: "", d.handle?.takeIf { d.handlePresentation == TelecomManager.PRESENTATION_ALLOWED }?.schemeSpecificPart ?: "", c.state, d.connectTimeMillis,
                d.hasProperty(Call.Details.PROPERTY_CONFERENCE), c.conferenceableCalls.isNotEmpty() || d.can(Call.Details.CAPABILITY_MERGE_CONFERENCE), d.can(Call.Details.CAPABILITY_HOLD))
        }
        notifier()
    }

    fun notifier() {
        val a = Appels.liste.value.let { l -> l.firstOrNull { it.sonne } ?: l.firstOrNull() }
        if (a == null) { nm.cancel(NOTIF); montre = ""; return }
        val nom = nomAppel(this, a)
        val bruyant = a.sonne && !Appels.ecranVisible
        val cle = "$nom|${a.sonne}|${a.debut}|$bruyant"
        if (cle == montre) return
        montre = cle
        val ouvrir = PendingIntent.getActivity(this, 0, AppelActivity.ouvrir(this), PendingIntent.FLAG_IMMUTABLE)
        val fin = PendingIntent.getBroadcast(this, 0, Intent(this, ActionAppel::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, if (bruyant) "sonne" else "appel").setSmallIcon(R.drawable.ic_petit_appel).setOngoing(true)
            .setCategory(Notification.CATEGORY_CALL).setContentIntent(ouvrir).setColor(0xFF12A150.toInt())
        if (a.sonne) {
            val oui = PendingIntent.getActivity(this, 1, AppelActivity.ouvrir(this).setAction("repondre"), PendingIntent.FLAG_IMMUTABLE)
            n.setPriority(NotificationCompat.PRIORITY_MAX).setFullScreenIntent(ouvrir, true)
                .setStyle(NotificationCompat.CallStyle.forIncomingCall(Person.Builder().setName(nom).setImportant(true).build(), fin, oui))
        } else {
            n.setContentTitle(nom).setContentText("Appel en cours").addAction(0, "Raccrocher", fin)
            if (a.debut > 0) n.setWhen(a.debut).setUsesChronometer(true).setShowWhen(true)
        }
        nm.notify(NOTIF, n.build())
    }

    companion object {
        private const val NOTIF = 2
        fun nomAppel(ctx: Context, a: AppelEnCours): String {
            if (a.conference) return "Conférence"
            val rep = (ctx.applicationContext as Echo).repertoire
            return if (a.num.isEmpty()) a.nomReseau.ifEmpty { "Numéro masqué" } else rep.qui(a.num)?.nom ?: a.nomReseau.ifEmpty { joliNumero(a.num) }
        }
    }
}

/** Le bouton « Refuser » ou « Raccrocher » de la notification. */
class ActionAppel : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Appels.raccrocher()
}
