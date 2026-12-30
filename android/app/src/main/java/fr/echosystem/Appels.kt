@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") // CallAudioState et setAudioRoute : leurs remplaçants n'existent qu'à partir d'Android 14

package fr.echosystem

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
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

/** Un appel vu de loin, quand une autre appli d'appel est choisie : Android dit seulement qu'il sonne ou qu'il est en ligne. */
class AppelLointain(val num: String, val sonne: Boolean, val debut: Long)

/** Les appels en cours : en détail quand Téléphone est l'appli d'appel par défaut, de loin sinon. */
object Appels {
    val liste = MutableStateFlow<List<AppelEnCours>>(emptyList())
    val son = MutableStateFlow<CallAudioState?>(null)
    @Volatile var service: ServiceAppels? = null
    /** Notre écran d'appel est affiché : la notification n'a pas à passer par-dessus. */
    var ecranVisible = false
        private set
    fun devant(oui: Boolean) { ecranVisible = oui; service?.notifier() }

    /** L'appel a été lancé ou pris sur le PC : il se montre là-bas, et le téléphone reste discret. */
    val surPC = MutableStateFlow(false)
    val lointain = MutableStateFlow<AppelLointain?>(null)
    private var demande = -DELAI
    private var numDemande = ""

    /** Le PC demande d'appeler ce numéro. */
    fun depuisPC(num: String) { numDemande = num; demande = SystemClock.elapsedRealtime() }
    /** Un premier appel commence : est-ce celui que le PC vient de demander ? */
    fun commence(sonne: Boolean) { surPC.value = !sonne && SystemClock.elapsedRealtime() - demande < DELAI; demande = -DELAI }

    @SuppressLint("MissingPermission")
    fun repondre(ctx: Context, pc: Boolean = false) {
        surPC.value = pc
        val a = liste.value.firstOrNull { it.sonne }
        if (a != null) a.appel.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY)
        else if (lointain.value != null) { exiger(ctx); ctx.getSystemService(TelecomManager::class.java).acceptRingingCall() }
    }

    /** Refuse l'appel qui sonne, sinon raccroche l'appel actif. */
    @SuppressLint("MissingPermission")
    fun raccrocher(ctx: Context) {
        val l = liste.value
        val a = l.firstOrNull { it.sonne } ?: l.firstOrNull { !it.pause } ?: l.firstOrNull()
        if (a != null) { if (a.sonne) a.appel.reject(false, null) else a.appel.disconnect() }
        else if (lointain.value != null) { exiger(ctx); if (Build.VERSION.SDK_INT >= 28) ctx.getSystemService(TelecomManager::class.java).endCall() else error("Raccroche sur le téléphone.") }
    }

    private fun exiger(ctx: Context) = check(ctx.permis(Manifest.permission.ANSWER_PHONE_CALLS)) { "Ouvre Téléphone sur ton smartphone et autorise les appels." }

    /** Ce qu'Android annonce à toutes les applis. Avec Téléphone par défaut, ServiceAppels en sait plus : on l'ignore. */
    fun annonce(ctx: Context, i: Intent) {
        val etat = i.getStringExtra(TelephonyManager.EXTRA_STATE)
        val num = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) ?: ""
        val avant = lointain.value
        lointain.value = when {
            parDefaut(ctx) || etat == null || etat == TelephonyManager.EXTRA_STATE_IDLE -> null
            avant == null -> {
                commence(etat == TelephonyManager.EXTRA_STATE_RINGING)
                AppelLointain(if (surPC.value) numDemande else num, etat == TelephonyManager.EXTRA_STATE_RINGING, System.currentTimeMillis())
            }
            etat == TelephonyManager.EXTRA_STATE_RINGING -> AppelLointain(num.ifEmpty { avant.num }, true, avant.debut) // Android l'annonce deux fois, d'abord sans le numéro
            else -> if (avant.sonne) AppelLointain(avant.num, false, System.currentTimeMillis()) else avant
        }
    }

    fun micro(coupe: Boolean) { service?.setMuted(coupe) }
    /** L'utilisateur choisit où sort le son. S'il choisit le PC, l'appel y passe tout entier. */
    fun sortie(route: Int) {
        val s = service ?: return
        surPC.value = Build.VERSION.SDK_INT >= 28 && route == CallAudioState.ROUTE_BLUETOOTH && s.pc(son.value) != null
        choisi = true
        s.setAudioRoute(route)
    }

    /** L'appel mené sur le PC revient sur le téléphone. */
    fun reprendre() {
        surPC.value = false
        choisi = false
        val s = service ?: return
        s.diriger(son.value)
        s.startActivity(AppelActivity.ouvrir(s))
    }
    /** L'utilisateur a choisi une sortie pour cet appel : on n'y touche plus. */
    var choisi = false
    fun hautParleur(oui: Boolean) { choisi = true; service?.setAudioRoute(if (oui) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_WIRED_OR_EARPIECE) }
    fun choisirCarte(a: AppelEnCours, h: PhoneAccountHandle) = a.appel.phoneAccountSelected(h, false)

    private val touches = Executors.newSingleThreadExecutor()
    /** Une touche du clavier pendant l'appel : « tapez 1 ». Trop brève, le serveur vocal ne l'entendrait pas. */
    fun touche(c: Char, a: Call? = liste.value.firstOrNull { it.actif }?.appel) {
        if (a != null) touches.execute { a.playDtmfTone(c); Thread.sleep(150); a.stopDtmfTone(); Thread.sleep(60) }
    }

    private const val DELAI = 20_000L // le temps qu'Android lance l'appel demandé

    /** Pour le PC : les appels en cours, si Téléphone a la main dessus, et si c'est le PC qui les mène. depuis : une durée, car les deux appareils n'ont pas la même heure. */
    fun json(ctx: Context): JSONObject {
        val rep = (ctx.applicationContext as Echo).repertoire
        val loin = lointain.value?.takeIf { liste.value.isEmpty() }
        return JSONObject().put("defaut", parDefaut(ctx)).put("pc", surPC.value).put("muet", son.value?.isMuted == true).put("hautparleur", son.value?.route == CallAudioState.ROUTE_SPEAKER)
            .put("liste", JSONArray(if (loin != null) listOf(rep.qui(loin.num).let { q ->
                JSONObject().put("etat", if (loin.sonne) "sonne" else "ligne").put("nom", q?.nom ?: joliNumero(loin.num).ifEmpty { "Numéro masqué" }).put("num", loin.num).put("photo", q?.photo ?: "").put("depuis", System.currentTimeMillis() - loin.debut)
            }) else liste.value.map { a ->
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
        if (appels.size == 1) { Appels.commence(c.state == Call.STATE_RINGING); Appels.choisi = false }
        c.registerCallback(suivi)
        publier()
        // Un appel entrant s'annonce par la notification plein écran. Si elle est interdite, l'écran s'ouvre directement : un appel ne se rate pas.
        val muette = !nm.areNotificationsEnabled() || Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()
        // Un appel lancé du PC n'ouvre rien ici, sauf s'il faut choisir la carte SIM.
        if (c.state == Call.STATE_SELECT_PHONE_ACCOUNT || (c.state != Call.STATE_RINGING || muette) && !Appels.surPC.value) startActivity(AppelActivity.ouvrir(this))
    }

    override fun onCallRemoved(c: Call) {
        c.unregisterCallback(suivi)
        appels -= c
        publier()
        if (appels.isEmpty()) Appels.service = null
    }

    override fun onCallAudioStateChanged(s: CallAudioState) { Appels.son.value = s; diriger(s) }

    /** Le PC, s'il est relié en mains libres. */
    @RequiresApi(28)
    fun pc(s: CallAudioState?): BluetoothDevice? = s?.supportedBluetoothDevices?.firstOrNull { it.address.replace(":", "") == Reglages.bt(this) }

    /**
     * Un appel mené sur le PC sort sur le PC, un appel mené ici reste ici : Android, lui, enverrait tout au dernier kit mains libres relié.
     * On ne regarde que les appels décrochés, et on laisse faire celui qui a choisi.
     */
    fun diriger(s: CallAudioState?) {
        if (Build.VERSION.SDK_INT < 28 || s == null || Appels.choisi || Appels.liste.value.none { !it.sonne }) return
        val pc = pc(s) ?: return
        val dessus = s.route == CallAudioState.ROUTE_BLUETOOTH && s.activeBluetoothDevice == pc
        if (Appels.surPC.value && !dessus) requestBluetoothAudio(pc)
        else if (!Appels.surPC.value && dessus) s.supportedBluetoothDevices.firstOrNull { it != pc }?.let(::requestBluetoothAudio) ?: setAudioRoute(CallAudioState.ROUTE_WIRED_OR_EARPIECE) // dans les écouteurs s'ils sont là
    }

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
        diriger(Appels.son.value)
        notifier()
    }

    fun notifier() {
        val a = Appels.liste.value.let { l -> l.firstOrNull { it.sonne } ?: l.firstOrNull() }
        if (a == null) { nm.cancel(NOTIF); montre = ""; return }
        val nom = nomAppel(this, a)
        val bruyant = a.sonne && !Appels.ecranVisible
        val cle = "$nom|${a.sonne}|${a.debut}|$bruyant|${Appels.surPC.value}"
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
            n.setContentTitle(nom).setContentText(if (Appels.surPC.value) "Appel en cours sur le PC" else "Appel en cours").addAction(0, "Raccrocher", fin)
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
    override fun onReceive(c: Context, i: Intent) = Appels.raccrocher(c)
}
