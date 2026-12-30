package fr.echosystem

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Les casques Bluetooth, côté téléphone : dit au PC lesquels sont connectés ici et si de la musique joue, et les lâche ou les prend quand il le demande.
 * C'est le PC qui décide (pc/casque.go).
 */
@SuppressLint("MissingPermission") // permis() est regardé avant chaque usage
class Casque(private val ctx: Context, private val dire: (String, Any) -> Unit) {
    /**
     * Un casque que l'un des deux appareils connaît. [ajoute] : il est dans l'écosystème. [fixe] : l'appareil dans la bulle duquel on l'a glissé, ou rien s'il suit le son.
     * [ou] : « pc », « tel », « deux », ou rien s'il n'est pas connecté. [passe] : il est en route vers là. [muet] : le PC joue déjà dans un autre et n'arrive pas à le servir aussi. [manque] : l'appareil avec lequel il faut encore l'appairer.
     */
    data class Vue(val adresse: String, val nom: String, val ajoute: Boolean, val fixe: String, val ou: String, val passe: Boolean, val muet: Boolean, val manque: String)

    /** [refus] : pourquoi la dernière demande n'a pas marché. */
    data class Vus(val liste: List<Vue> = emptyList(), val refus: String = "", val quand: Long = SystemClock.elapsedRealtime())

    private val fond = Handler(HandlerThread("casque").apply { start() }.looper)
    private val audio = ctx.getSystemService(AudioManager::class.java)
    @Volatile private var musique: BluetoothA2dp? = null
    @Volatile private var appels: BluetoothHeadset? = null
    private var joue = false
    private var dit = ""
    private var enPause = emptyList<MediaController>()
    @Volatile private var cede: BluetoothDevice? = null // le PC est en train de les prendre

    private val lectures = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(l: MutableList<AudioPlaybackConfiguration>) {
            val oui = l.any { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA }
            fond.removeCallbacks(demarre)
            if (oui != joue) Log.i("Echo", "casque : ${if (oui) "une lecture commence" else "plus de lecture"}")
            // Un bruit d'interface ne dure pas : on n'appelle musique que ce qui tient une demi-seconde.
            if (oui && !joue) fond.postDelayed(demarre, 500) else if (!oui && joue) { joue = false; parler() }
        }
    }
    private val demarre = Runnable { joue = true; parler() }
    private val connexions = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { fond.post(::parler) }
    }
    private val sorties = object : AudioDeviceCallback() { // le son passe d'un casque à un autre
        override fun onAudioDevicesAdded(l: Array<out AudioDeviceInfo>) { parler() }
        override fun onAudioDevicesRemoved(l: Array<out AudioDeviceInfo>) { parler() }
    }
    private val profils = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(p: Int, x: BluetoothProfile) { if (x is BluetoothA2dp) musique = x else if (x is BluetoothHeadset) appels = x; fond.post(::parler) }
        override fun onServiceDisconnected(p: Int) { if (p == BluetoothProfile.A2DP) musique = null else appels = null }
    }

    fun ouvrir() {
        audio.registerAudioPlaybackCallback(lectures, fond)
        audio.registerAudioDeviceCallback(sorties, fond)
        // Exporté : ces annonces viennent du service Bluetooth d'Android, que lui seul peut émettre.
        ContextCompat.registerReceiver(ctx, connexions, IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED) }, ContextCompat.RECEIVER_EXPORTED)
        relier()
        ici = this
    }

    /** Le Bluetooth vient d'être autorisé ou rallumé. */
    fun relier() {
        val radio = Bluetooth.radio(ctx) ?: return
        if (!ctx.permis(*Bluetooth.PERMISSION)) return
        if (musique == null) radio.getProfileProxy(ctx, profils, BluetoothProfile.A2DP)
        if (appels == null) radio.getProfileProxy(ctx, profils, BluetoothProfile.HEADSET)
        fond.post(::parler)
    }

    fun fermer() {
        ici = null
        vus.value = Vus()
        audio.unregisterAudioPlaybackCallback(lectures)
        audio.unregisterAudioDeviceCallback(sorties)
        ctx.unregisterReceiver(connexions)
        Bluetooth.radio(ctx)?.let { r -> musique?.let { r.closeProfileProxy(BluetoothProfile.A2DP, it) }; appels?.let { r.closeProfileProxy(BluetoothProfile.HEADSET, it) } }
        fond.looper.quitSafely()
    }

    /** Dit l'état au PC s'il a changé, ou s'il vient d'arriver. */
    fun parler(encore: Boolean) { fond.post { if (encore) dit = ""; parler() } }

    private fun parler() {
        if (!ctx.permis(*Bluetooth.PERMISSION)) return
        val pc = Reglages.bt(ctx)
        val connus = Bluetooth.radio(ctx)?.bondedDevices.orEmpty().filter { it.cle != pc && (it.uuids?.contains(SON) == true || it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO) }
        val o = JSONObject().put("ici", JSONArray(connectes().map { it.cle })).put("joue", joue)
            .put("noms", JSONObject().apply { connus.forEach { put(it.cle, it.name ?: "Écouteurs") } })
        if ("$o" != dit) { dit = "$o"; dire("casque", o) }
    }

    /** Les casques connectés ici, d'abord celui d'où sort le son : Android n'en montre qu'un seul parmi ses sorties. */
    private fun connectes(): List<BluetoothDevice> {
        val l = runCatching { musique?.connectedDevices }.getOrNull().orEmpty().filter { it.cle != Reglages.bt(ctx) }
        if (l.size < 2 || Build.VERSION.SDK_INT < 28) return l
        val sortie = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }.map { it.address }
        return l.sortedBy { it.address !in sortie }
    }

    /** L'utilisateur a touché ou glissé un casque. Les demandes sont dans pc/casque.go (demanderCasque). */
    fun demander(adresse: String, faire: String) = dire("casque-demande", JSONObject().put("adresse", adresse).put("faire", faire))

    /** Exécute un ordre du PC, et attend qu'il ait pris effet. Une erreur veut dire non, false qu'il n'a pas marché. */
    @Synchronized fun faire(quoi: String, adresse: String): Boolean {
        when (quoi) {
            "pause" -> enPause = pause().ifEmpty { enPause } // si plus rien ne joue, on garde ce qui attend déjà de reprendre
            "reprendre" -> reprendre()
            // Un casque qui tient deux connexions ne lâche que la musique : il sonne encore pour les appels du téléphone.
            // Écarter, c'est lâcher sans toucher à la musique : il vient de se connecter ici alors qu'on le garde sur le PC.
            "lacher", "lacher-musique", "ecarter", "ecarter-musique" -> {
                check(audio.mode == AudioManager.MODE_NORMAL) { "Tes écouteurs servent à un appel en cours." }
                val d = appareil(adresse)
                if (quoi.startsWith("lacher") && connectes().firstOrNull() == d) pause() // sinon la musique sort ailleurs, elle peut continuer
                noter("flux ${if (musique?.isA2dpPlaying(d) == true) "encore ouvert" else "fermé"}", SystemClock.elapsedRealtime())
                if (!quoi.endsWith("-musique")) appels?.let { basculer(it, "disconnect", d) } // d'abord les appels : le dernier profil qui part emporte la liaison
                musique?.let { basculer(it, "disconnect", d) }
                return attendre(5000) { d !in connectes() }.also { parler(false); ceder(d) } // Android peut annoncer la coupure avec plusieurs secondes de retard
            }
            "prendre" -> {
                val d = appareil(adresse)
                val m = musique ?: return false
                cede = null
                val debut = SystemClock.elapsedRealtime()
                // Android relie de lui-même la partie appels quelques secondes après la musique.
                repeat(3) {
                    if (d !in connectes()) basculer(m, "connect", d)
                    if (attendre(5000) { d in connectes() }) {
                        Thread.sleep(300) // le temps qu'Android y envoie le son
                        reprendre()
                        noter("connectés", debut)
                        parler(false)
                        return true
                    }
                }
                noter("pas venus", debut)
                return false
            }
            else -> error("Mets à jour Echo-system sur le téléphone.")
        }
        return true
    }

    /**
     * Le temps que le PC les prenne, ils ne doivent pas revenir ici d'eux-mêmes. Le PC ne peut les joindre qu'une fois la liaison radio coupée :
     * Android la garde quelques secondes, ou plus si une autre appli s'en sert.
     */
    private fun ceder(d: BluetoothDevice) {
        cede = d
        val debut = SystemClock.elapsedRealtime()
        thread {
            var ouverte = true
            while (cede == d && SystemClock.elapsedRealtime() - debut < 25_000) {
                if (d in connectes()) { noter("revenus ici d'eux-mêmes", debut); musique?.let { basculer(it, "disconnect", d) }; Thread.sleep(1000) }
                val o = relie(d)
                if (o != ouverte) { ouverte = o; noter(if (o) "liaison rouverte" else "liaison coupée", debut) }
                Thread.sleep(200)
            }
            if (ouverte) noter("liaison toujours ouverte, appels ${appels?.getConnectionState(d)}", debut)
        }
    }

    private fun relie(d: BluetoothDevice) = runCatching { BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as Boolean }.onFailure { Log.w("Echo", "casque : liaison", it) }.getOrDefault(false)

    private fun noter(quoi: String, debut: Long) = "écouteurs, %.1f s : %s".format((SystemClock.elapsedRealtime() - debut) / 1000f, quoi).let { Log.i("Echo", it); dire("note", it) }

    private fun appareil(adresse: String): BluetoothDevice =
        Bluetooth.radio(ctx)?.bondedDevices.orEmpty().firstOrNull { it.cle == adresse } ?: error("Ces écouteurs ne sont pas appairés avec le téléphone.")

    /** Android réserve ces deux fonctions à sa page de réglages, mais les laisse aux applis qui ont le droit de se connecter aux appareils proches. */
    private fun basculer(p: BluetoothProfile, fonction: String, d: BluetoothDevice) {
        runCatching { p.javaClass.getMethod(fonction, BluetoothDevice::class.java).invoke(p, d) }
            .onSuccess { Log.i("Echo", "casque : ${p.javaClass.simpleName}.$fonction $it") }.onFailure { Log.w("Echo", "casque : ${p.javaClass.simpleName}.$fonction", it.cause ?: it) }
    }

    private fun attendre(ms: Int, f: () -> Boolean): Boolean {
        repeat(ms / 100) { if (f()) return true; Thread.sleep(100) }
        return f()
    }

    /** Les lecteurs en cours, mis en pause. Il faut l'accès aux notifications, le même que pour les RCS ; sans lui, la musique continue. */
    private fun pause(): List<MediaController> {
        val l = runCatching { ctx.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(ctx, Ecoute::class.java)) }
            .onFailure { Log.w("Echo", "casque : pause impossible", it) }.getOrDefault(emptyList()).filter { it.joue }
        // Un lecteur occupé perd parfois l'ordre : on le répète.
        repeat(3) { l.filter { it.joue }.forEach { it.transportControls.pause() }; if (attendre(500) { l.none { it.joue } }) return l }
        Log.w("Echo", "casque : ${l.filter { it.joue }.map { it.packageName }} ne se met pas en pause")
        return l
    }

    private val MediaController.joue get() = playbackState?.state == PlaybackState.STATE_PLAYING

    private fun reprendre() { enPause.forEach { it.transportControls.play() }; enPause = emptyList() }

    private val BluetoothDevice.cle get() = address.replace(":", "")

    companion object {
        @Volatile var ici: Casque? = null
            private set
        val vus = MutableStateFlow(Vus())
        private val SON = ParcelUuid.fromString("0000110b-0000-1000-8000-00805f9b34fb") // sait recevoir de la musique
    }
}
