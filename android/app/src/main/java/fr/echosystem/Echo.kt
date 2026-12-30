package fr.echosystem

import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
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
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import fr.echosystem.ui.Activite
import fr.echosystem.ui.Fluidite
import fr.echosystem.ui.Survol
import fr.echosystem.ui.dire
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
    fun relier(c: Context, a: Association?) = p(c).edit().putString("pc", a?.json()?.toString()).remove("adresse").remove("bt").apply()
    fun adresse(c: Context): String? = p(c).getString("adresse", null)
    /** L'adresse Bluetooth du PC : celle du QR code, puis celle qu'il redonne à chaque connexion. */
    fun bt(c: Context): String? = p(c).getString("bt", null) ?: pc(c)?.bt?.ifEmpty { null }
    fun bt(c: Context, a: String) = p(c).edit().putString("bt", a).apply()
    fun adresse(c: Context, a: String) = p(c).edit().putString("adresse", a).apply()
}

class Echo : Application() {
    val repertoire by lazy { Repertoire(this) }
    val boite by lazy { Boite(this, repertoire) }
    val journal by lazy { Journal(this) }
    val portefeuille by lazy { Portefeuille(this) }
    val carnet: Carnet by lazy { Carnet(File(filesDir, "navigateur.json"), ::partagerCarnet) }
    private val facteur by lazy { Executors.newSingleThreadScheduledExecutor() }
    private var depart: ScheduledFuture<*>? = null
    private var favorisDits: List<PageWeb>? = null
    /** Celle de nos pages que l'utilisateur regarde. */
    var devant: Activite? = null

    override fun onCreate() {
        super.onCreate()
        Fluidite.allege = !BuildConfig.ESSAI
        boite.montrer = { a ->
            if (a.fil != 0L && Ecoute.remplace(this) && devant?.lit(a.fil) != true) Notifs.montrer(this, a, Ecoute.outils(a.fil))
            Handler(Looper.getMainLooper()).post { annoncer(a) }
        }
        demarrer()
        BarreAccueil.suivre(this)
    }

    /** Une page qui s'ouvre change plusieurs fois d'adresse et de titre : le PC reçoit le résultat, une seule fois, et les favoris seulement s'ils ont changé. */
    private fun partagerCarnet() {
        depart?.cancel(false)
        depart = facteur.schedule({
            val f = carnet.favoris.value
            boite.annoncer("nav", carnet.json(f !== favorisDits))
            favorisDits = f
        }, 600, TimeUnit.MILLISECONDS)
    }

    /** Une goutte de verre tombe du haut de l'écran : dans notre appli, ou par-dessus les autres si l'utilisateur l'a permis. */
    private fun annoncer(a: Annonce) {
        if (getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) return // Ne pas déranger
        devant?.let { return it.annoncer(a) }
        if (a.fil == 0L && !Settings.canDrawOverlays(this)) return dire("${a.nom} : ${a.texte.replaceFirstChar(Char::lowercase)}")
        if (!Settings.canDrawOverlays(this)) return
        if (!getSystemService(PowerManager::class.java).isInteractive || getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        Survol.montrer(this, a) { it.ouvrir?.invoke() ?: startActivity(if (it.fil == 0L) Intent(this, EchoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else Notifs.ouvrir(this, it.fil)) }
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

    /** Une page que le PC envoie. Elle s'ouvre si on est déjà dans Navigateur, sinon une goutte de verre la propose. */
    fun pageDuPC(p: PageWeb) = Handler(Looper.getMainLooper()).post {
        val ici = devant as? NavigateurActivity
        ici?.toile?.nouveau(p.url)
        boite.montrer(Annonce(0, p.nom, "Page envoyée de ton PC", null, image = packageManager.getActivityIcon(ComponentName(this, NavigateurActivity::class.java)).toBitmap(144, 144)) { if (ici == null) startActivity(Carnet.ouvrir(this, p.url)) })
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
    // Le Bluetooth d'abord. Le Wi-Fi reste ouvert à côté : il prend le relais, et porte les photos plus vite.
    private lateinit var bt: Lien
    private lateinit var wifi: Lien
    private val lien get() = if (bt.connecte) bt else wifi
    private val app get() = application as Echo
    private val envoi: (String, Any?) -> Unit = { ev, p -> if (ev == "recu" || ev == "change" || ev == "nav") lien.envoyer(ev, p) else if (ev == "demande") (if (wifi.connecte) wifi else lien).envoyer(ev, p) }
    private val casque by lazy { Casque(this) { ev, p -> lien.envoyer(ev, p) } }
    private val portee = CoroutineScope(Dispatchers.IO)
    private val reseau = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) = wifi.reveiller()
    }
    private val radio = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { bt.reveiller(); casque.relier(); app.boite.annoncer("telephone") }
    }
    private val ligne = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = Appels.annonce(c, i)
    }

    override fun onCreate() {
        super.onCreate()
        val change = {
            connecte = lien.connecte
            parBluetooth = bt.connecte
            getSystemService(NotificationManager::class.java).notify(1, notification())
            app.boite.annoncer("telephone")
            if (connecte && (Appels.liste.value.isNotEmpty() || Appels.lointain.value != null)) lien.envoyer("appels", Appels.json(this)) // l'appel a pu arriver avant la liaison
            if (connecte) lien.envoyer("nav", app.carnet.json().put("premier", true)) else app.carnet.lointains.value = emptyList()
            if (connecte) casque.parler(true) else { Casque.vus.value = Casque.Vus(); SurPC.couper() }
        }
        bt = Lien(this, app.boite, true, change)
        wifi = Lien(this, app.boite, false, change)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("lien", "Liaison avec le PC", NotificationManager.IMPORTANCE_LOW))
        app.boite.ecouter(envoi)
        portee.launch { combine(Appels.liste, Appels.son, Appels.lointain, Appels.surPC) { _, _, _, _ -> Appels.json(this@EchoService) }.collect { lien.envoyer("appels", it) } }
        ContextCompat.registerReceiver(this, ligne, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        // Exporté : ces annonces viennent du service Bluetooth d'Android, que lui seul peut émettre.
        ContextCompat.registerReceiver(this, radio, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED); addAction(BluetoothDevice.ACTION_ACL_CONNECTED) }, ContextCompat.RECEIVER_EXPORTED)
        portee.launch { app.journal.liste.filterNotNull().drop(1).collect { lien.envoyer("journal", null) } }
        casque.ouvrir()
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(reseau)
    }

    /** Android ne dit où est le téléphone à une appli en arrière-plan que si son service l'a annoncé pendant qu'elle était à l'écran. Le PC peut alors le demander. */
    private var situe = false

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        fun annoncer(position: Int) = ServiceCompat.startForeground(this, 1, notification(), position or if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0)
        val peut = Build.VERSION.SDK_INT >= 29 && app.devant != null && Position.permise(this)
        // refaire l'annonce depuis l'arrière-plan nous retirerait la position
        if (peut && !situe) situe = runCatching { annoncer(ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) }.onFailure { Log.w("Echo", "position refusée au service", it) }.isSuccess
        if (!situe) annoncer(0)
        bt.demarrer()
        wifi.demarrer()
        return START_STICKY
    }

    private fun notification() = NotificationCompat.Builder(this, "lien")
        .setSmallIcon(R.drawable.ic_petit)
        .setContentTitle((Reglages.pc(this)?.nom ?: "PC").let { if (lien.connecte) "Relié à $it" + (if (bt.connecte) " en Bluetooth" else "") else "En attente de $it" })
        .setContentText(if (lien.connecte) "Ce PC a accès à tes messages, contacts et appels." else "La liaison revient toute seule quand il est à côté.")
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, EchoActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .setOngoing(true).setShowWhen(false).build()

    override fun onDestroy() {
        portee.cancel()
        casque.fermer()
        bt.arreter()
        wifi.arreter()
        connecte = false
        parBluetooth = false
        app.boite.oublier(envoi)
        unregisterReceiver(ligne)
        unregisterReceiver(radio)
        Appels.lointain.value = null
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(reseau)
        super.onDestroy()
    }

    override fun onBind(i: Intent?): IBinder? = null

    companion object {
        @Volatile var connecte = false
            private set
        @Volatile var parBluetooth = false
            private set
    }
}
