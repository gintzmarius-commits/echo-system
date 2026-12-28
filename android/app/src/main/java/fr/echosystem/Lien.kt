package fr.echosystem

import android.content.Context
import android.os.Build
import android.util.Base64
import android.util.Log
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val PORT = 47800

/** Une clé par sens, nonce = compteur. Même protocole que pc/lien.go. */
class Chiffreur(private val cle: ByteArray) {
    private var n = 0L
    private fun passer(mode: Int, b: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, SecretKeySpec(cle, "AES"), GCMParameterSpec(128, ByteBuffer.allocate(12).putLong(4, n++).array()))
            doFinal(b)
        }
    fun chiffrer(b: ByteArray) = passer(Cipher.ENCRYPT_MODE, b)
    fun dechiffrer(b: ByteArray) = passer(Cipher.DECRYPT_MODE, b)
}

private fun hmac(cle: ByteArray, vararg b: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(cle, "HmacSHA256")); b.forEach(::update); doFinal() }

/** HKDF-SHA256. Renvoie les clés téléphone->PC puis PC->téléphone. */
fun deriver(cle: ByteArray, nTel: ByteArray, nPC: ByteArray): Pair<Chiffreur, Chiffreur> {
    val prk = hmac(nTel + nPC, cle)
    val info = "echo-system v1".toByteArray()
    val a = hmac(prk, info, byteArrayOf(1))
    return Chiffreur(a) to Chiffreur(hmac(prk, a, info, byteArrayOf(2)))
}

/** Le PC relié, tel que lu dans le QR code. */
class Association(val id: String, val cle: ByteArray, val adresses: List<String>, val nom: String, val bt: String = "") {
    fun json() = JSONObject().put("b", bt).put("i", id).put("k", Base64.encodeToString(cle, Base64.NO_WRAP)).put("a", JSONArray(adresses)).put("n", nom)

    companion object {
        fun lire(json: String): Association = JSONObject(json).run {
            val cle = Base64.decode(getString("k"), Base64.DEFAULT)
            require(cle.size == 32)
            val a = getJSONArray("a")
            Association(getString("i"), cle, List(a.length()) { a.getString(it) }, optString("n", "PC"), optString("b"))
        }

        /** null si ce n'est pas un code d'Echo-system. */
        fun depuisQR(texte: String): Association? = runCatching {
            require(texte.startsWith("ECHO1:"))
            lire(String(Base64.decode(texte.substring(6), Base64.URL_SAFE)))
        }.getOrNull()
    }
}

/** Garde une liaison avec le PC ouverte, en Bluetooth ou en Wi-Fi, et répond à ses questions. */
class Lien(private val ctx: Context, private val boite: Boite, private val bluetooth: Boolean, private val change: () -> Unit) {
    @Volatile var connecte = false
        private set
    @Volatile private var actif = false
    @Volatile private var ws: WebSocket? = null
    private var envoi: Chiffreur? = null
    private val verrou = Object()
    private val taches = Executors.newCachedThreadPool()
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(30, TimeUnit.SECONDS).build()

    fun demarrer() {
        if (actif) return
        actif = true
        Thread({ boucle() }, if (bluetooth) "lien-bt" else "lien").start()
    }

    fun arreter() {
        actif = false
        ws?.cancel()
        reveiller()
    }

    /** Le réseau vient de changer : on réessaie sans attendre. */
    fun reveiller() = synchronized(verrou) { verrou.notifyAll() }

    fun envoyer(ev: String, p: Any?) = ecrire(JSONObject().put("ev", ev).put("p", p ?: JSONObject.NULL))

    private fun ecrire(o: JSONObject) {
        synchronized(this) {
            val c = envoi ?: return
            ws?.send(c.chiffrer(o.toString().toByteArray()).toByteString())
        }
    }

    private fun boucle() {
        var attente = 1000L
        while (actif) {
            val pc = Reglages.pc(ctx) ?: return
            val reussi = if (bluetooth) Bluetooth.prises(ctx)?.let { p ->
                // Le Bluetooth sait dire lui-même qu'il est coupé : pas de ping, qu'une photo en route ferait attendre.
                essayer(pc, "bluetooth", http.newBuilder().socketFactory(p).dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getLoopbackAddress()) }).proxy(Proxy.NO_PROXY).pingInterval(0, TimeUnit.SECONDS).build())
            } == true
            else (listOfNotNull(Reglages.adresse(ctx)) + pc.adresses).distinct().any { essayer(pc, it) } ||
                chercher(pc.id)?.let { essayer(pc, it) } == true
            if (!actif) return
            attente = if (reussi) 1000L else minOf(attente * 2, if (bluetooth) 180_000L else 60_000L) // chercher un PC absent en Bluetooth coûte plus cher
            synchronized(verrou) { verrou.wait(attente) }
        }
    }

    /** Se connecte et reste jusqu'à la coupure. Renvoie true si la liaison a marché. */
    private fun essayer(pc: Association, hote: String, client: OkHttpClient = http): Boolean {
        val fin = CountDownLatch(1)
        var reussi = false
        val nTel = ByteArray(16).also { SecureRandom().nextBytes(it) }
        var recu: Chiffreur? = null
        val s = client.newWebSocket(Request.Builder().url("ws://$hote:$PORT/lien").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(JSONObject().put("id", pc.id).put("n", Base64.encodeToString(nTel, Base64.NO_WRAP)).toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) = protege(webSocket) {
                check(recu == null)
                val (e, r) = deriver(pc.cle, nTel, Base64.decode(JSONObject(text).getString("n"), Base64.DEFAULT))
                recu = r
                synchronized(this@Lien) { envoi = e; ws = webSocket }
                envoyer("bonjour", JSONObject().put("nom", nomTelephone()))
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = protege(webSocket) {
                val o = JSONObject(String(recu!!.dechiffrer(bytes.toByteArray())))
                if (!reussi) { // premier message déchiffré : c'est bien notre PC
                    check(o.getString("ev") == "bonjour")
                    reussi = true
                    connecte = true
                    if (!bluetooth) Reglages.adresse(ctx, hote)
                    o.optJSONObject("p")?.optString("bt")?.ifEmpty { null }?.let { Reglages.bt(ctx, it) }
                    change()
                } else if (o.has("m")) taches.execute {
                    val r = JSONObject().put("id", o.getLong("id"))
                    runCatching { boite.repondre(o.getString("m"), o.optJSONObject("p") ?: JSONObject(), bluetooth) }
                        .onSuccess { r.put("r", it) }
                        .onFailure { r.put("e", it.message ?: "Erreur sur le téléphone.") }
                    ecrire(r)
                }
            }

            private fun protege(w: WebSocket, f: () -> Unit) {
                runCatching(f).onFailure { Log.w("Echo", "liaison refusée", it); w.cancel() }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = fin.countDown()
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = fin.countDown()
        })
        ws = s
        // sans réponse valable en 8 s, ce n'est pas la bonne machine ; le Bluetooth met parfois plus de temps à la joindre
        if (!fin.await(if (bluetooth) 20 else 8, TimeUnit.SECONDS) && !reussi) s.cancel()
        fin.await()
        synchronized(this) { envoi = null; ws = null }
        if (connecte) { connecte = false; change() }
        return reussi
    }

    /** L'adresse du PC a changé : on demande sur le réseau qui connaît notre identifiant. */
    private fun chercher(id: String): String? = runCatching {
        DatagramSocket().use { s ->
            s.broadcast = true
            s.soTimeout = 1500
            val b = "ECHO?$id".toByteArray()
            val cibles = NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast } + InetAddress.getByName("255.255.255.255")
            cibles.forEach { runCatching { s.send(DatagramPacket(b, b.size, it, PORT)) } }
            val r = DatagramPacket(ByteArray(64), 64)
            s.receive(r)
            r.address.hostAddress.takeIf { String(r.data, 0, r.length) == "ECHO!$id" }
        }
    }.getOrNull()

    private fun nomTelephone() =
        android.provider.Settings.Global.getString(ctx.contentResolver, "device_name") ?: Build.MODEL
}
