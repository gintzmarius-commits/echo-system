package fr.echosystem

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Base64
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val PAGE = 50

class Contact(val nom: String, val photo: String?)

class Fil(val id: Long, val nums: List<String>, val nom: String, val photo: String?, var extrait: String, var date: Long, var nonlu: Boolean, val app: String = "", val rep: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("id", id).put("nums", JSONArray(nums)).put("nom", nom).put("photo", photo ?: "")
        .put("extrait", extrait).put("date", date).put("nonlus", if (nonlu) 1 else 0).put("app", app).put("rep", rep)
}

/**
 * Tous les messages du téléphone, pour le PC comme pour l'écran.
 * SMS et MMS : la base commune d'Android. RCS et autres messageries : ce qu'Ecoute.kt a noté (voir Notes.kt).
 */
class Boite(private val ctx: Context) {
    private val r = ctx.contentResolver
    val notes = Notes(ctx)
    private val contacts = ConcurrentHashMap<String, Contact>()
    private val auditeurs = CopyOnWriteArraySet<(String, Any?) -> Unit>()
    private val fond = Handler(HandlerThread("boite").apply { start() }.looper)
    private var observe = false
    private var dernierSms = 0L
    private var dernierMms = 0L

    fun ecouter(f: (String, Any?) -> Unit) { auditeurs += f }
    fun oublier(f: (String, Any?) -> Unit) { auditeurs -= f }
    fun annoncer(ev: String, p: Any? = null) = auditeurs.forEach { it(ev, p) }

    fun permis(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    val smsPermis get() = permis(Manifest.permission.READ_SMS) && permis(Manifest.permission.SEND_SMS)

    /** À appeler dès que les autorisations sont là. */
    @Synchronized fun surveiller() {
        if (observe || !smsPermis) return
        observe = true
        dernierSms = max(Sms.CONTENT_URI)
        dernierMms = max(Mms.CONTENT_URI)
        val nouveau = Runnable { nouveautes() }
        r.registerContentObserver(Uri.parse("content://mms-sms/"), true, object : ContentObserver(fond) {
            override fun onChange(selfChange: Boolean) { fond.removeCallbacks(nouveau); fond.postDelayed(nouveau, 300) }
        })
        if (permis(Manifest.permission.READ_CONTACTS)) r.registerContentObserver(Contacts.CONTENT_URI, true, object : ContentObserver(fond) {
            override fun onChange(selfChange: Boolean) { contacts.clear() }
        })
    }

    private fun max(uri: Uri): Long = lire(uri, arrayOf("_id"), null, null, "_id DESC") { it.getLong(0) }.firstOrNull() ?: 0

    private fun nouveautes() {
        lire(Sms.CONTENT_URI, arrayOf("_id", "thread_id", "address", "body", "type"), "_id > ?", arrayOf("$dernierSms"), "_id") {
            dernierSms = it.getLong(0)
            if (it.getInt(4) == Sms.MESSAGE_TYPE_INBOX) arrive(it.getLong(1), contact(it.getString(2) ?: "").nom, it.getString(3) ?: "")
        }
        lire(Mms.CONTENT_URI, arrayOf("_id", "thread_id", "m_type"), "_id > ? AND msg_box = 1 AND m_type = 132", arrayOf("$dernierMms"), "_id") {
            dernierMms = it.getLong(0)
            arrive(it.getLong(1), contact(expediteur(it.getLong(0))).nom, "Photo ou message multimédia")
        }
        annoncer("change")
    }

    fun arrive(fil: Long, nom: String, texte: String) =
        annoncer("recu", JSONObject().put("fil", fil).put("nom", nom).put("texte", texte))

    fun repondre(m: String, p: JSONObject): Any {
        if (!smsPermis) error("Ouvre Echo-system sur le téléphone et autorise les SMS.")
        return when (m) {
            "fils" -> JSONArray(fils().map(Fil::json))
            "messages" -> messages(p.getLong("fil"), p.optLong("avant"))
            "envoyer" -> envoyer(p.getString("a"), p.getString("texte"), p.optLong("fil"))
            "contacts" -> tousContacts()
            "image" -> image(p.getString("id")).let { (type, b) -> JSONObject().put("type", type).put("b", Base64.encodeToString(b, Base64.NO_WRAP)) }
            else -> error("Mets à jour Echo-system sur le téléphone.")
        }
    }

    private fun <T> lire(uri: Uri, cols: Array<String>?, ou: String?, args: Array<String>?, tri: String?, max: Int = Int.MAX_VALUE, f: (Cursor) -> T): List<T> {
        val l = mutableListOf<T>()
        r.query(uri, cols, ou, args, tri)?.use { while (l.size < max && it.moveToNext()) l += f(it) }
        return l
    }

    fun contact(num: String): Contact = contacts.getOrPut(num) {
        if (num.isBlank()) return@getOrPut Contact("Inconnu", null)
        val l = if (!permis(Manifest.permission.READ_CONTACTS)) emptyList() else runCatching {
            lire(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(num)), arrayOf(PhoneLookup.DISPLAY_NAME, PhoneLookup.CONTACT_ID, PhoneLookup.PHOTO_URI), null, null, null, 1) {
                Contact(it.getString(0) ?: num, if (it.isNull(2)) null else "c${it.getLong(1)}")
            }
        }.getOrDefault(emptyList())
        l.firstOrNull() ?: Contact(num, null)
    }

    private fun filsSms(): List<Fil> {
        val adresses = lire(Uri.parse("content://mms-sms/canonical-addresses"), null, null, null, null) {
            it.getLong(it.getColumnIndexOrThrow("_id")) to (it.getString(it.getColumnIndexOrThrow("address")) ?: "")
        }.toMap()
        // Non lu seulement si le dernier message l'est : répondre depuis le PC vaut lecture.
        val nonlus = HashMap<Long, Long>()
        lire(Sms.CONTENT_URI, arrayOf("thread_id", "date"), "read = 0 AND type = 1", null, null) { nonlus.merge(it.getLong(0), it.getLong(1), ::maxOf) }
        lire(Mms.CONTENT_URI, arrayOf("thread_id", "date"), "read = 0 AND msg_box = 1", null, null) { nonlus.merge(it.getLong(0), it.getLong(1) * 1000, ::maxOf) }
        return lire(Uri.parse("content://mms-sms/conversations?simple=true"), arrayOf("_id", "date", "recipient_ids", "snippet", "message_count"), null, null, "date DESC") { c ->
            val nums = (c.getString(2) ?: "").split(" ").mapNotNull { adresses[it.toLongOrNull()] }
            if (nums.isEmpty() || c.getInt(4) == 0) return@lire null
            val qui = nums.map(::contact)
            Fil(c.getLong(0), nums, qui.joinToString(", ") { it.nom }, qui.singleOrNull()?.photo, c.getString(3) ?: "", c.getLong(1), (nonlus[c.getLong(0)] ?: 0) >= c.getLong(1) - 1000)
        }.filterNotNull()
    }

    /** Les conversations RCS rejoignent celle des SMS quand c'est la même personne. */
    private fun rattacher(sms: List<Fil>, c: Conversation): Fil? =
        if (c.app.isNotEmpty() || c.groupe) null
        else sms.firstOrNull { it.nums.size == 1 && (c.num.isNotEmpty() && memeNumero(it.nums[0], c.num) || it.nom == c.nom) }

    fun fils(): List<Fil> {
        val sms = filsSms()
        val seuls = notes.conversations().mapNotNull { c ->
            val f = rattacher(sms, c)
            if (f == null) return@mapNotNull Fil(c.id, listOf(c.num.ifEmpty { c.nom }), c.nom, if (c.num.isEmpty()) null else contact(c.num).photo, c.texte, c.date, c.nonlu, c.app, true)
            if (c.date > f.date) { f.date = c.date; f.extrait = c.texte; f.nonlu = c.nonlu }
            null
        }
        return (sms + seuls).sortedByDescending { it.date }
    }

    private fun conversationsDe(fil: Long): List<Conversation> {
        val l = notes.conversations()
        if (fil < 0) return l.filter { it.id == fil }
        val sms = filsSms().filter { it.id == fil }
        return l.filter { rattacher(sms, it) != null }
    }

    /** L'identifiant sous lequel l'interface connaît cette conversation. */
    fun filDe(c: Conversation): Long = rattacher(filsSms(), c)?.id ?: c.id

    private fun messages(fil: Long, avant: Long): JSONObject {
        val l = mutableListOf<JSONObject>()
        val limite = if (avant > 0) avant else Long.MAX_VALUE
        fun ajouter(cle: String, sens: String, date: Long, texte: String, images: List<String> = emptyList(), autres: Int = 0, de: String = "") {
            l += JSONObject().put("cle", cle).put("sens", sens).put("date", date).put("texte", texte).put("images", JSONArray(images)).put("autres", autres).put("de", de)
        }
        if (fil > 0) {
            val groupe = filsSms().firstOrNull { it.id == fil }?.let { it.nums.size > 1 } ?: false
            lire(Sms.CONTENT_URI, arrayOf("_id", "date", "body", "type", "address"), "thread_id = ? AND date <= ? AND type != 3", arrayOf("$fil", "$limite"), "date DESC", PAGE) {
                val sens = sens(it.getInt(3))
                ajouter("s${it.getLong(0)}", sens, it.getLong(1), it.getString(2) ?: "", de = if (groupe && sens == "recu") contact(it.getString(4) ?: "").nom else "")
            }
            lire(Mms.CONTENT_URI, arrayOf("_id", "date", "msg_box"), "thread_id = ? AND date <= ? AND msg_box != 3 AND m_type IN (128, 132)", arrayOf("$fil", "${limite / 1000}"), "date DESC", PAGE) { m ->
                val id = m.getLong(0)
                val textes = mutableListOf<String>()
                val images = mutableListOf<String>()
                var autres = 0
                lire(Uri.parse("content://mms/part"), arrayOf("_id", "ct", "text"), "mid = ?", arrayOf("$id"), null) {
                    val type = it.getString(1) ?: ""
                    when {
                        type == "text/plain" -> textes += it.getString(2) ?: ""
                        type.startsWith("image/") -> images += "p${it.getLong(0)}"
                        type != "application/smil" -> autres++
                    }
                }
                val sens = sens(m.getInt(2))
                ajouter("m$id", sens, m.getLong(1) * 1000, textes.joinToString("\n"), images, autres, if (groupe && sens == "recu") contact(expediteur(id)).nom else "")
            }
        }
        for (c in conversationsDe(fil)) for (n in notes.messages(c, limite, PAGE))
            ajouter("r${n.id}", if (n.moi) "envoye" else "recu", n.date, n.texte, de = if (c.groupe && !n.moi) n.de else "")
        l.sortByDescending { it.getLong("date") }
        return JSONObject().put("liste", JSONArray(l.take(PAGE))).put("suite", l.size >= PAGE)
    }

    private fun sens(boite: Int) = when (boite) { 1 -> "recu"; 2 -> "envoye"; 5 -> "echec"; else -> "encours" }

    private fun expediteur(mms: Long): String =
        lire(Uri.parse("content://mms/$mms/addr"), arrayOf("address"), "type = 137", null, null, 1) { it.getString(0) ?: "" }.firstOrNull() ?: ""

    fun image(id: String): Pair<String, ByteArray> {
        val n = id.drop(1).toLong()
        return when (id[0]) {
            'c' -> {
                val uri = ContentUris.withAppendedId(Contacts.CONTENT_URI, n)
                "image/jpeg" to (Contacts.openContactPhotoInputStream(r, uri, true) ?: error("Pas de photo.")).use { it.readBytes() }
            }
            'p' -> {
                val uri = Uri.parse("content://mms/part/$n")
                val type = lire(uri, arrayOf("ct"), null, null, null, 1) { it.getString(0) }.first()
                type to (r.openInputStream(uri) ?: error("Photo illisible.")).use { it.readBytes() }
            }
            else -> error("Image inconnue.")
        }
    }

    private fun tousContacts(): JSONArray {
        if (!permis(Manifest.permission.READ_CONTACTS)) return JSONArray()
        val l = lire(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, Phone.DISPLAY_NAME) { (it.getString(0) ?: "") to (it.getString(1) ?: "") }
        return JSONArray(l.filter { it.second.isNotBlank() }.distinctBy { it.first to it.second.filter(Char::isDigit).takeLast(9) }
            .map { JSONObject().put("nom", it.first.ifEmpty { it.second }).put("num", it.second) })
    }

    private fun envoyer(num: String, texte: String, fil: Long): Boolean {
        val rcs = conversationsDe(fil).maxByOrNull { it.date }
        val dernierSmsDuFil = if (fil > 0) lire(Sms.CONTENT_URI, arrayOf("date"), "thread_id = ?", arrayOf("$fil"), "date DESC", 1) { it.getLong(0) }.firstOrNull() ?: 0 else 0
        // On répond par le chemin du dernier message : RCS si c'en est un, SMS sinon.
        if (rcs != null && rcs.date > dernierSmsDuFil && Ecoute.repondre(ctx, rcs, texte)) {
            notes.ajouter(rcs, "", texte, System.currentTimeMillis(), true)
            annoncer("change")
            return true
        }
        if (fil < 0 && rcs != null && rcs.num.isEmpty()) error("Réponds une fois depuis ${rcs.app.ifEmpty { "Google Messages" }} : la notification n'est plus disponible.")
        sms(rcs?.num?.ifEmpty { null }?.takeIf { fil < 0 } ?: num, texte)
        return true
    }

    private fun sms(num: String, texte: String) {
        val carte = SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it != SubscriptionManager.INVALID_SUBSCRIPTION_ID }
            ?: lire(Sms.CONTENT_URI, arrayOf("sub_id"), "sub_id >= 0", null, "date DESC", 1) { it.getInt(0) }.firstOrNull()
        @Suppress("DEPRECATION")
        val g = if (carte != null) SmsManager.getSmsManagerForSubscriptionId(carte) else SmsManager.getDefault()
        val morceaux = g.divideMessage(texte)
        val fin = CountDownLatch(morceaux.size)
        val erreur = AtomicInteger(0)
        val action = "fr.echosystem.ENVOYE.${numero.incrementAndGet()}"
        val rec = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (resultCode != android.app.Activity.RESULT_OK) erreur.set(resultCode)
                fin.countDown()
            }
        }
        ContextCompat.registerReceiver(ctx, rec, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val i = ArrayList(morceaux.indices.map {
                PendingIntent.getBroadcast(ctx, it, Intent(action).setPackage(ctx.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            })
            g.sendMultipartTextMessage(num, null, morceaux, i, null)
            if (!fin.await(60, TimeUnit.SECONDS)) error("Pas de réponse du réseau. Vérifie sur le téléphone avant de renvoyer.")
        } finally {
            ctx.unregisterReceiver(rec)
        }
        when (erreur.get()) {
            0 -> Unit
            SmsManager.RESULT_ERROR_NO_SERVICE -> error("Pas de réseau mobile.")
            SmsManager.RESULT_ERROR_RADIO_OFF -> error("Le téléphone est en mode avion.")
            else -> error("Le SMS n'est pas parti (code ${erreur.get()}).")
        }
    }

    private companion object { val numero = AtomicInteger() }
}

/** +33 6 12… et 06 12… sont le même numéro. */
fun memeNumero(a: String, b: String): Boolean {
    val x = a.filter(Char::isDigit)
    val y = b.filter(Char::isDigit)
    return if (x.length < 9 || y.length < 9) x.isNotEmpty() && x == y else x.takeLast(9) == y.takeLast(9)
}
