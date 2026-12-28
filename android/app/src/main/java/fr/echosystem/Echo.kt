package fr.echosystem

import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import fr.echosystem.ui.Activite
import fr.echosystem.ui.Survol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

object Reglages {
    private fun p(c: Context) = c.getSharedPreferences("echo", Context.MODE_PRIVATE)
    // shortcut: un seul PC relié à la fois, passer à une liste quand le Mac arrive.
    fun pc(c: Context): Association? = p(c).getString("pc", null)?.let { runCatching { Association.lire(it) }.getOrNull() }
    fun relier(c: Context, a: Association?) = p(c).edit().putString("pc", a?.json()?.toString()).remove("adresse").apply()
    fun adresse(c: Context): String? = p(c).getString("adresse", null)
    fun adresse(c: Context, a: String) = p(c).edit().putString("adresse", a).apply()
}

class Echo : Application() {
    val repertoire by lazy { Repertoire(this) }
    val boite by lazy { Boite(this, repertoire) }
    val journal by lazy { Journal(this) }
    val portefeuille by lazy { Portefeuille(this) }
    /** Celle de nos pages que l'utilisateur regarde. */
    var devant: Activite? = null

    override fun onCreate() {
        super.onCreate()
        boite.montrer = { a -> Handler(Looper.getMainLooper()).post { annoncer(a) } }
        demarrer()
    }

    /** Une goutte de verre tombe du haut de l'écran : dans notre appli, ou par-dessus les autres si l'utilisateur l'a permis. */
    private fun annoncer(a: Annonce) {
        if (getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) return // Ne pas déranger
        devant?.let { return it.annoncer(a) }
        if (a.app.isNotEmpty() || !Settings.canDrawOverlays(this)) return
        if (!getSystemService(PowerManager::class.java).isInteractive || getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        Survol.montrer(this, a) { startActivity(Intent(this, MessagesActivity::class.java).setAction(CONVERSATION).putExtra("fil", it.fil).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Lance ce qui peut l'être avec les autorisations du moment. Sans effet si c'est déjà fait. */
    fun demarrer() {
        boite.ouvrir()
        if (Reglages.pc(this) == null || !boite.smsPermis) return
        runCatching { ContextCompat.startForegroundService(this, Intent(this, EchoService::class.java)) }
            .onFailure { Log.w("Echo", "service refusé pour l'instant", it) }
    }

    fun relier(a: Association?) {
        stopService(Intent(this, EchoService::class.java))
        Reglages.relier(this, a)
        demarrer()
        boite.annoncer("telephone")
    }

    companion object {
        /** Ouvre dans Messages la conversation dont l'identifiant est dans « fil ». */
        const val CONVERSATION = "fr.echosystem.CONVERSATION"
    }
}

class Demarrage : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = (c.applicationContext as Echo).demarrer()
}

/** Garde la liaison avec le PC ouverte. Sa notification rappelle qu'un PC peut lire les messages. */
class EchoService : Service() {
    private lateinit var lien: Lien
    private val app get() = application as Echo
    private val envoi: (String, Any?) -> Unit = { ev, p -> if (ev == "recu" || ev == "change") lien.envoyer(ev, p) }
    private val portee = CoroutineScope(Dispatchers.IO)
    private val reseau = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) = lien.reveiller()
    }
    private val ligne = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = Appels.annonce(c, i)
    }

    override fun onCreate() {
        super.onCreate()
        lien = Lien(this, app.boite) {
            connecte = lien.connecte
            getSystemService(NotificationManager::class.java).notify(1, notification())
            app.boite.annoncer("telephone")
            if (connecte && (Appels.liste.value.isNotEmpty() || Appels.lointain.value != null)) lien.envoyer("appels", Appels.json(this)) // l'appel a pu arriver avant la liaison
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("lien", "Liaison avec le PC", NotificationManager.IMPORTANCE_LOW))
        app.boite.ecouter(envoi)
        portee.launch { combine(Appels.liste, Appels.son, Appels.lointain, Appels.surPC) { _, _, _, _ -> Appels.json(this@EchoService) }.collect { lien.envoyer("appels", it) } }
        ContextCompat.registerReceiver(this, ligne, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        portee.launch { app.journal.liste.filterNotNull().drop(1).collect { lien.envoyer("journal", null) } }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(reseau)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        ServiceCompat.startForeground(this, 1, notification(), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0)
        lien.demarrer()
        return START_STICKY
    }

    private fun notification() = NotificationCompat.Builder(this, "lien")
        .setSmallIcon(R.drawable.ic_petit)
        .setContentTitle((Reglages.pc(this)?.nom ?: "PC").let { if (lien.connecte) "Relié à $it" else "En attente de $it" })
        .setContentText(if (lien.connecte) "Ce PC a accès à tes messages, contacts et appels." else "La liaison revient toute seule sur le même Wi-Fi.")
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, EchoActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .setOngoing(true).setShowWhen(false).build()

    override fun onDestroy() {
        portee.cancel()
        lien.arreter()
        connecte = false
        app.boite.oublier(envoi)
        unregisterReceiver(ligne)
        Appels.lointain.value = null
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(reseau)
        super.onDestroy()
    }

    override fun onBind(i: Intent?): IBinder? = null

    companion object {
        @Volatile var connecte = false
            private set
    }
}
