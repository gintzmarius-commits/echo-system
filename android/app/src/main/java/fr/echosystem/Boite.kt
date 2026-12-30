package fr.echosystem

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.Telephony
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

private const val PAGE = 50

/**
 * Tous les messages du téléphone, pour le PC comme pour l'écran.
 * SMS et MMS : la base commune d'Android. RCS et autres messageries : ce qu'Ecoute.kt a noté (voir Notes.kt).
 */
class Boite(private val ctx: Context, val repertoire: Repertoire) {
    private val r = ctx.contentResolver
    val notes = Notes(ctx)
    private val auditeurs = CopyOnWriteArraySet<(String, Any?) -> Unit>()
    private val fond = Handler(HandlerThread("boite").apply { start() }.looper)
    private val envois = Executors.newCachedThreadPool()
    private val lus = ctx.getSharedPreferences("lus", Context.MODE_PRIVATE)
    private val memoire = File(ctx.filesDir, "fils.json")
    private var observe = false
    private var dernierSms = 0L
    private var dernierMms = 0L

    /** Les conversations, de la plus récente à la plus ancienne. null tant que rien n'est lu. */
    val fils = MutableStateFlow<List<Fil>?>(null)
    /** Avance à chaque changement : l'écran relit la conversation ouverte. */
    val version = MutableStateFlow(0)
    private val pages = ConcurrentHashMap<Long, Page>()

    /** Un message écrit ici et pas encore rangé par Android : il s'affiche tout de suite. */
    private class Attente(val fil: Long, val nums: List<String>, @Volatile var message: Message)
    private val attentes = CopyOnWriteArrayList<Attente>()
    /** Le message rangé par Android garde la clé de son attente : à l'écran, c'est le même. */
    private val alias = ConcurrentHashMap<String, String>()
    private val extraits = ConcurrentHashMap<String, String>()
    /** Dans quelle conversation chaque discussion RCS s'affiche. */
    @Volatile private var places = emptyMap<String, Long>()

    /** Ce qu'on fait d'un message qui arrive, pendant que l'utilisateur regarde son téléphone. */
    @Volatile var montrer: (Annonce) -> Unit = {}
    private val dites = HashMap<String, Pair<Long, Long>>() // quand, et dans quelle discussion

    /** L'allure choisie pour chaque conversation. Celles du PC sont à part : ce qu'on change sur un appareil ne change pas l'autre. */
    val apparences = MutableStateFlow(emptyMap<Long, Apparence>())
    private val apparencesPC = MutableStateFlow(emptyMap<Long, Apparence>())
    private val allures = ctx.getSharedPreferences("apparences", Context.MODE_PRIVATE)

    /** Jusqu'à quand chaque discussion a été supprimée, sur le téléphone (tel) et sur le PC (pc). Elle revient si un autre message arrive. */
    private val effaces = ctx.getSharedPreferences("effaces", Context.MODE_PRIVATE)
    private fun coupure(fil: Long, pc: Boolean) = effaces.getLong((if (pc) "pc" else "tel") + fil, 0)
    /** Jusqu'à quand elle est supprimée partout. */
    fun effaceJusque(fil: Long) = minOf(coupure(fil, true), coupure(fil, false))
    /** Toutes les conversations, même supprimées ici : le PC en montre peut-être encore. */
    @Volatile private var tous = emptyList<Fil>()

    fun ecouter(f: (String, Any?) -> Unit) { auditeurs += f }
    fun oublier(f: (String, Any?) -> Unit) { auditeurs -= f }
    fun annoncer(ev: String, p: Any? = null) = auditeurs.forEach { it(ev, p) }

    val smsPermis get() = ctx.permis(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS)

    init {
        repertoire.quandChange = { actualiser() }
        if (!allures.contains("separees")) allures.edit().apply { allures.all.forEach { (k, v) -> putString("pc$k", "$v") }; putBoolean("separees", true) }.apply()
        apparences.value = lireAllures("")
        apparencesPC.value = lireAllures("pc")
    }

    private fun lireAllures(devant: String) = allures.all.entries.mapNotNull { (k, v) ->
        k.takeIf { it.startsWith(devant) }?.drop(devant.length)?.toLongOrNull()?.let { it to Apparence("$v".substringBefore('|').toIntOrNull() ?: 0, "$v".substringAfter('|')) }
    }.toMap()

    /** Change l'allure d'une conversation. [image] : une photo à mettre en fond. */
    fun habiller(fil: Long, a: Apparence, image: ByteArray? = null, pc: Boolean = false) {
        val b = if (image == null) a else a.copy(fond = "photo:" + Medias.rangerFond(ctx, image))
        val ici = if (pc) apparencesPC else apparences
        val vieille = ici.value[fil]?.photo
        allures.edit().putString((if (pc) "pc" else "") + fil, "${b.couleur}|${b.fond}").apply()
        ici.update { it + (fil to b) }
        if (vieille != null && (apparences.value.values + apparencesPC.value.values).none { it.photo == vieille }) Medias.oublierFond(ctx, vieille)
        if (pc) annoncer("change")
    }

    /** Supprime une discussion du téléphone, du PC, ou des deux. Android ne laisse que Google Messages effacer les SMS : ils y restent. */
    fun supprimer(fil: Long, tel: Boolean, pc: Boolean) {
        // La date d'un SMS est souvent arrondie à la seconde : celui qui arrive juste après doit rester visible.
        val t = maxOf(System.currentTimeMillis() / 1000 * 1000 - 1, tous.firstOrNull { it.id == fil }?.date ?: 0)
        if (tel) lu(fil)
        effaces.edit().apply { if (tel) putLong("tel$fil", t); if (pc) putLong("pc$fil", t) }.apply()
        conversationsDe(fil).forEach { notes.effacer(it.cle, effaceJusque(fil)) }
        actualiser()
    }

    /** Affiche d'abord la liste d'hier, puis lit la vraie. Sans effet de bord si c'est déjà fait. */
    fun ouvrir() {
        fond.post {
            if (fils.value == null) runCatching { JSONArray(memoire.readText()).objets().map(Fil::lire) }.onSuccess { Medias.visages(ctx, it); fils.value = it }
            if (smsPermis) { repertoire.assurer(); surveiller(); relire.run() }
        }
    }

    private fun surveiller() {
        if (observe) return
        observe = true
        dernierSms = max(Sms.CONTENT_URI)
        dernierMms = max(Mms.CONTENT_URI)
        val nouveau = Runnable { nouveautes() }
        r.registerContentObserver(Uri.parse("content://mms-sms/"), true, object : ContentObserver(fond) {
            override fun onChange(selfChange: Boolean) { fond.removeCallbacks(nouveau); fond.postDelayed(nouveau, 150) }
        })
    }

    private fun max(uri: Uri): Long = lire(uri, arrayOf("_id"), null, null, "_id DESC LIMIT 1") { it.getLong(0) }.firstOrNull() ?: 0

    private fun nouveautes() {
        // des messages remis d'une sauvegarde arrivent aussi par ici, avec leur date d'origine : ils ne s'annoncent pas
        val recent = System.currentTimeMillis() - 600_000
        lire(Sms.CONTENT_URI, arrayOf("_id", "thread_id", "address", "body", "type", "date"), "_id > ?", arrayOf("$dernierSms"), "_id") {
            dernierSms = it.getLong(0)
            if (it.getInt(4) == Sms.MESSAGE_TYPE_INBOX && it.getLong(5) > recent) arrive(it.getLong(1), it.getString(2) ?: "", it.getString(3) ?: "")
        }
        lire(Mms.CONTENT_URI, arrayOf("_id", "thread_id", "date"), "_id > ? AND msg_box = 1 AND m_type = 132", arrayOf("$dernierMms"), "_id") {
            dernierMms = it.getLong(0)
            if (it.getLong(2) * 1000 > recent) arrive(it.getLong(1), expediteur(it.getLong(0)), extraitMms(it.getLong(1), -it.getLong(0)))
        }
        relire.run()
    }

    private fun arrive(fil: Long, num: String, texte: String) {
        val a = Annonce(fil, repertoire.nom(num), texte, repertoire.qui(num)?.photo)
        arrive(a)
        if (!Ecoute.suitLesSms(ctx)) voir(a)
    }

    /** Prévient le PC. */
    fun arrive(a: Annonce) = annoncer("recu", JSONObject().put("fil", a.fil).put("nom", a.nom).put("texte", a.texte).put("photo", a.photo ?: ""))

    /**
     * Montre ce message sur le téléphone. Une notification mise à jour repasse avec le même texte : on ne la montre qu'une fois.
     * Au premier message d'une discussion, Android ne lui a pas encore donné son numéro : elle le prend au passage suivant.
     */
    fun voir(a: Annonce) {
        val t = System.currentTimeMillis()
        val avant = synchronized(dites) {
            dites.values.removeAll { t - it.first > 8000 }
            dites.put("${a.nom} ${a.texte}", t to a.fil)
        }
        if (avant == null) montrer(a) else if (avant.second != a.fil) Notifs.deplacer(ctx, avant.second, a)
    }

    /** La conversation de cette annonce, même si la liste ne la connaît pas encore. */
    fun fil(a: Annonce): Fil = fils.value?.firstOrNull { it.id == a.fil } ?: Fil(a.fil, listOf(a.nom), a.nom, a.photo, a.texte, System.currentTimeMillis(), true, a.app, true)

    /** Relit les conversations, puis prévient l'écran et le PC. */
    fun actualiser() { fond.removeCallbacks(relire); fond.post(relire) }

    private val relire = Runnable {
        if (!smsPermis) return@Runnable
        tous = lireFils()
        val l = tous.filter { it.date > coupure(it.id, false) }
        if (l != fils.value) runCatching { memoire.writeText(JSONArray(l.take(40).map(Fil::json)).toString()) }
        Medias.visages(ctx, l)
        fils.value = l
        version.value++
        annoncer("change")
        // Les conversations du haut de la liste sont lues d'avance : elles s'ouvriront sans attendre.
        val haut = l.take(8).map { it.id }
        pages.keys.retainAll(haut.toSet())
        for ((i, id) in haut.withIndex()) runCatching {
            val p = page(id)
            if (i < 3) p.liste.take(12).flatMap { it.pieces }.filter { it.image }.take(3).forEach { Medias.lire(ctx, it.id, Medias.COTE) }
        }
    }

    private fun <T> lire(uri: Uri, cols: Array<String>?, ou: String?, args: Array<String>?, tri: String?, f: (Cursor) -> T): List<T> {
        val l = ArrayList<T>()
        r.query(uri, cols, ou, args, tri)?.use { while (it.moveToNext()) l += f(it) }
        return l
    }

    // ---- Conversations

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
            val id = c.getLong(0)
            val date = c.getLong(1)
            Fil(id, nums, nomDe(nums), if (nums.size == 1) repertoire.qui(nums[0])?.photo else null,
                c.getString(3)?.ifBlank { null } ?: extraitMms(id, date), date, (nonlus[id] ?: 0) >= date - 1000 && date > lus.getLong("$id", 0))
        }.filterNotNull()
    }

    /** Android ne résume pas les MMS : on lit le dernier, une seule fois. */
    private fun extraitMms(fil: Long, date: Long): String = extraits["$fil|$date"] ?: run {
        val id = lire(Mms.CONTENT_URI, arrayOf("_id"), "thread_id = ? AND msg_box != 3 AND m_type IN (128, 132)", arrayOf("$fil"), "date DESC LIMIT 1") { it.getLong(0) }.firstOrNull()
        val parts = if (id == null) emptyList() else lire(PARTS, arrayOf("ct", "text"), "mid = ? AND ct != 'application/smil'", arrayOf("$id"), null) { (it.getString(0) ?: "") to it.getString(1) }
        val texte = parts.firstOrNull { it.first == "text/plain" && !it.second.isNullOrBlank() }?.second ?: parts.firstOrNull { it.first != "text/plain" }?.let { Piece("", it.first).nature }
        texte?.also { extraits["$fil|$date"] = it } ?: "Pièce jointe"
    }

    private fun nomDe(nums: List<String>): String =
        if (nums.size == 1) repertoire.nom(nums[0]) else nums.joinToString(", ") { repertoire.nom(it).substringBefore(' ').ifEmpty { it } }

    /** Les conversations RCS rejoignent celle des SMS quand c'est la même personne. */
    private fun rattacher(sms: List<Fil>, c: Conversation): Fil? =
        if (c.app.isNotEmpty() || c.groupe) null
        else sms.firstOrNull { it.nums.size == 1 && (c.num.isNotEmpty() && memeNumero(it.nums[0], c.num) || it.nom == c.nom) }

    fun lireFils(): List<Fil> {
        val l = LinkedHashMap<Long, Fil>()
        filsSms().forEach { l[it.id] = it }
        val sms = l.values.toList()
        val place = HashMap<String, Long>()
        for (c in notes.conversations()) {
            val f = rattacher(sms, c)?.let { l[it.id] }
            place[c.cle] = f?.id ?: c.id
            if (f == null) l[c.id] = Fil(c.id, listOf(c.num.ifEmpty { c.nom }), c.nom, if (c.num.isEmpty()) null else repertoire.qui(c.num)?.photo, c.texte, c.date, c.nonlu, c.app, true)
            else if (c.date > f.date) l[f.id] = f.copy(date = c.date, extrait = c.texte, nonlu = c.nonlu)
        }
        places = place
        for (a in attentes) l[a.fil]?.let { f ->
            if (a.message.date > f.date) l[a.fil] = f.copy(date = a.message.date, extrait = a.message.texte.ifEmpty { a.message.pieces.firstOrNull()?.nature ?: "" }, nonlu = false)
        }
        return l.values.sortedByDescending { it.date }
    }

    private fun conversationsDe(fil: Long): List<Conversation> {
        val l = notes.conversations()
        if (l.any { it.cle !in places }) lireFils()
        return l.filter { places[it.cle] == fil }
    }

    /** L'identifiant sous lequel l'interface connaît cette conversation. */
    fun filDe(c: Conversation): Long = places[c.cle] ?: (if (smsPermis) rattacher(filsSms(), c)?.id else null) ?: c.id

    /** La conversation avec ces numéros, qu'elle existe déjà ou non. */
    fun filPour(nums: List<String>): Fil =
        fils.value?.firstOrNull { f -> f.app.isEmpty() && f.nums.size == nums.size && f.nums.all { a -> nums.any { memeNumero(a, it) } } }
            ?: Fil(Telephony.Threads.getOrCreateThreadId(ctx, nums.toSet()), nums, nomDe(nums), if (nums.size == 1) repertoire.qui(nums[0])?.photo else null, "", 0, false)

    /** On vient de lire cette conversation ici : la notification de Google Messages n'a plus lieu d'être. */
    fun lu(fil: Long) {
        envois.execute {
            // relire la base : le message vient peut-être d'arriver, et la liste gardée en mémoire ne le sait pas encore
            if (lireFils().firstOrNull { it.id == fil }?.nonlu == true) {
                lus.edit().putLong("$fil", System.currentTimeMillis()).apply()
                conversationsDe(fil).forEach { notes.lu(it.cle) }
                actualiser()
            }
            Ecoute.retirer { filDe(it) == fil }
            Notifs.retirer(ctx, fil)
        }
    }

    fun numeros(fil: Long) = fils.value?.firstOrNull { it.id == fil }?.nums ?: lireFils().firstOrNull { it.id == fil }?.nums ?: error("Cette discussion n'existe plus.")

    /** Ce message a-t-il déjà été lu ici ? */
    fun dejaLu(fil: Long, date: Long) = date <= maxOf(lus.getLong("$fil", 0), effaceJusque(fil))

    // ---- Messages

    fun enMemoire(fil: Long): Page? = pages[fil]

    /** 50 messages, du plus récent au plus ancien, à partir de la date demandée. */
    fun page(fil: Long, avant: Long = 0, pc: Boolean = false): Page {
        val l = ArrayList<Message>()
        val limite = if (avant > 0) avant else Long.MAX_VALUE
        if (fil > 0) {
            val groupe = tous.firstOrNull { it.id == fil }?.groupe ?: false
            lire(Sms.CONTENT_URI, arrayOf("_id", "date", "body", "type", "address"), "thread_id = ? AND date <= ? AND type != 3", arrayOf("$fil", "$limite"), "date DESC LIMIT $PAGE") {
                val sens = sens(it.getInt(3))
                l += Message("s${it.getLong(0)}", sens, it.getLong(1), it.getString(2) ?: "", de = if (groupe && sens == Sens.RECU) repertoire.nom(it.getString(4) ?: "") else "")
            }
            val mms = lire(Mms.CONTENT_URI, arrayOf("_id", "date", "msg_box", "resp_st"), "thread_id = ? AND date <= ? AND msg_box != 3 AND m_type IN (128, 132)", arrayOf("$fil", "${limite / 1000}"), "date DESC LIMIT $PAGE") { m ->
                val rate = !m.isNull(3) && m.getInt(3) !in intArrayOf(0, 128)
                Triple(m.getLong(0), m.getLong(1) * 1000, if (rate && m.getInt(2) != 1) Sens.ECHEC else sens(m.getInt(2)))
            }
            val textes = HashMap<Long, String>()
            val pieces = HashMap<Long, List<Piece>>()
            if (mms.isNotEmpty()) lire(PARTS, arrayOf("_id", "mid", "ct", "text", "name", "cl"), "mid IN (${mms.joinToString(",") { "${it.first}" }})", null, "mid, seq, _id") {
                val mid = it.getLong(1)
                val type = it.getString(2) ?: ""
                when {
                    type == "application/smil" -> Unit
                    type == "text/plain" -> it.getString(3)?.ifEmpty { null }?.let { t -> textes.merge(mid, t) { a, b -> "$a\n$b" } }
                    else -> {
                        val id = "p${it.getLong(0)}"
                        val (w, h) = if (type.startsWith("image/") || type.startsWith("video/")) Medias.taille(ctx, id) else 0 to 0
                        pieces[mid] = (pieces[mid] ?: emptyList()) + Piece(id, type, it.getString(4) ?: it.getString(5) ?: "", w, h)
                    }
                }
            }
            for ((id, date, sens) in mms)
                l += Message("m$id", sens, date, textes[id] ?: "", pieces[id] ?: emptyList(), if (groupe && sens == Sens.RECU) repertoire.nom(expediteur(id)) else "")
        }
        for (c in conversationsDe(fil)) for (n in notes.messages(c, limite, PAGE))
            l += Message("r${n.id}", if (n.moi) Sens.ENVOYE else Sens.RECU, n.date, n.texte, n.piece?.let { t -> Medias.taille(ctx, "n${n.id}").let { (w, h) -> listOf(Piece("n${n.id}", t, "", w, h)) } } ?: emptyList(), if (c.groupe && !n.moi) n.de else "")
        val efface = coupure(fil, pc)
        l.removeAll { it.date <= efface }
        l.sortByDescending { it.date }
        val suite = l.size >= PAGE
        val coupe = if (l.size > PAGE) l.subList(0, PAGE) else l
        if (avant == 0L) synchronized(alias) {
            for (a in attentes) if (a.fil == fil) {
                val m = a.message
                val range = coupe.firstOrNull { it.moi && !alias.containsKey(it.cle) && it.texte == m.texte && it.pieces.size == m.pieces.size && it.date >= m.date - 2000 }
                if (range != null) { alias[range.cle] = m.cle; attentes -= a }
            }
        }
        val rendus = coupe.map { m -> alias[m.cle]?.let { m.copy(cle = it) } ?: m }
        val reste = if (avant == 0L) attentes.filter { it.fil == fil }.map { it.message } else emptyList()
        return Page((reste + rendus).distinctBy { it.cle }.sortedByDescending { it.date }, suite).also { if (avant == 0L && !pc) pages[fil] = it }
    }

    private fun sens(boite: Int) = when (boite) { 1 -> Sens.RECU; 2 -> Sens.ENVOYE; 5 -> Sens.ECHEC; else -> Sens.ENCOURS }

    private fun expediteur(mms: Long): String =
        lire(Uri.parse("content://mms/$mms/addr"), arrayOf("address"), "type = 137", null, null) { it.getString(0) ?: "" }.firstOrNull() ?: ""

    /** Les messages qui contiennent ce texte, du plus récent au plus ancien. */
    fun chercher(q: String, pc: Boolean = false): List<Pair<Fil, Message>> {
        val connus = tous.associateBy { it.id }
        val motif = "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"
        val sms = lire(Sms.CONTENT_URI, arrayOf("_id", "thread_id", "date", "body", "type"), "body LIKE ? ESCAPE '!' AND type != 3", arrayOf(motif), "date DESC LIMIT 60") {
            connus[it.getLong(1)]?.let { f -> f to Message("s${it.getLong(0)}", sens(it.getInt(4)), it.getLong(2), it.getString(3) ?: "") }
        }.filterNotNull()
        val rcs = notes.chercher(motif).mapNotNull { (c, n) -> connus[filDe(c)]?.let { it to Message("r${n.id}", if (n.moi) Sens.ENVOYE else Sens.RECU, n.date, n.texte) } }
        return (sms + rcs).filter { (f, m) -> m.date > coupure(f.id, pc) }.sortedByDescending { it.second.date }.take(60)
    }

    // ---- Envoi

    /** Vrai si la réponse partira en RCS (ou par l'autre messagerie), par le bouton de sa notification. */
    fun parNotification(fil: Long): Boolean = canal(fil) != null

    private fun canal(fil: Long): Conversation? {
        val rcs = conversationsDe(fil).maxByOrNull { it.date } ?: return null
        val sms = if (fil > 0) lire(Sms.CONTENT_URI, arrayOf("date"), "thread_id = ?", arrayOf("$fil"), "date DESC LIMIT 1") { it.getLong(0) }.firstOrNull() ?: 0 else 0
        return rcs.takeIf { it.date > sms && Ecoute.peutRepondre(it) }
    }

    /** Envoie depuis l'écran : le message apparaît aussitôt, son état suit. */
    fun ecrire(fil: Fil, texte: String, ids: List<String>) {
        val pieces = ids.map { Medias.type(ctx, it).let { t -> val (w, h) = if (t.startsWith("image/") || t.startsWith("video/")) Medias.taille(ctx, it) else 0 to 0; Piece(it, t, Medias.nom(ctx, it), w, h) } }
        val a = Attente(fil.id, fil.nums, Message("a${System.nanoTime()}", Sens.ENCOURS, System.currentTimeMillis(), texte, pieces))
        attentes += a
        actualiser()
        partir(a)
    }

    private fun partir(a: Attente) = envois.execute {
        runCatching {
            val limite = limiteMms()
            envoyer(a.nums, a.message.texte, a.fil, if (a.message.pieces.isEmpty()) emptyList() else Medias.preparer(ctx, a.message.pieces.map { it.id }, limite))
        }.onFailure {
            Log.w("Echo", "envoi impossible", it)
            a.message = a.message.copy(sens = Sens.ECHEC, erreur = it.message ?: "Le message n'est pas parti.")
        }.onSuccess {
            // Android range le message lui-même, et page() fait le lien. Ce délai évite tout doublon si le lien échoue.
            a.message = a.message.copy(sens = Sens.ENVOYE)
            fond.postDelayed({ if (attentes.remove(a)) relire.run() }, 15_000)
        }
        actualiser()
    }

    /** Renvoie un message en échec, ou l'oublie. Android garde les siens : on les renvoie comme neufs. */
    fun reessayer(fil: Fil, m: Message) {
        val a = attentes.firstOrNull { it.message.cle == m.cle }
        if (a != null) {
            a.message = a.message.copy(sens = Sens.ENCOURS, date = System.currentTimeMillis(), erreur = null)
            actualiser()
            partir(a)
        } else ecrire(fil, m.texte, m.pieces.map { it.id })
    }

    fun abandonner(m: Message) {
        attentes.removeIf { it.message.cle == m.cle }
        actualiser()
    }

    /**
     * On répond par le chemin du dernier message : RCS si c'en est un, SMS sinon. Une pièce jointe ou un groupe passe en MMS.
     * Attend la réponse du réseau.
     */
    fun envoyer(nums: List<String>, texte: String, fil: Long, pieces: List<Joint> = emptyList()): Boolean {
        val rcs = if (pieces.isEmpty()) canal(fil) else null
        if (rcs != null && Ecoute.repondre(ctx, rcs, texte)) {
            notes.ajouter(rcs, "", texte, System.currentTimeMillis(), true)
            actualiser()
            return true
        }
        var a = nums
        if (fil < 0) {
            val c = conversationsDe(fil).firstOrNull() ?: error("Cette conversation n'existe plus.")
            if (c.num.isEmpty()) error(if (pieces.isEmpty()) "Réponds une fois depuis ${c.app.ifEmpty { "Google Messages" }} : la notification n'est plus disponible."
                else "${c.app.ifEmpty { "Google Messages" }} ne permet pas d'envoyer de pièce jointe d'ici.")
            a = listOf(c.num)
        }
        a = a.map { n -> n.filterNot { it.isWhitespace() || it in "-.()" } }.filter(::estNumero)
        if (a.isEmpty()) error("Cet expéditeur n'accepte pas de réponse.")
        if (pieces.isEmpty() && a.size == 1) sms(a[0], texte) else mms(a, texte, pieces)
        return true
    }

    @Suppress("DEPRECATION")
    private fun gestionnaire(): SmsManager {
        val carte = SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it != SubscriptionManager.INVALID_SUBSCRIPTION_ID }
            ?: lire(Sms.CONTENT_URI, arrayOf("sub_id"), "sub_id >= 0", null, "date DESC LIMIT 1") { it.getInt(0) }.firstOrNull()
        return if (carte != null) SmsManager.getSmsManagerForSubscriptionId(carte) else SmsManager.getDefault()
    }

    fun limiteMms(): Int = maxOf(gestionnaire().carrierConfigValues?.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE) ?: 0, 300 * 1024) * 9 / 10

    /** Donne à l'envoi un accusé par morceau, attend, et renvoie le premier code d'erreur (0 si tout va bien). */
    private fun attendre(morceaux: Int, minutes: Long, envoi: (ArrayList<PendingIntent>) -> Unit): Int {
        val fin = CountDownLatch(morceaux)
        val erreur = AtomicInteger(0)
        val action = "fr.echosystem.ENVOYE.${numero.incrementAndGet()}"
        val rec = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (resultCode != Activity.RESULT_OK) erreur.compareAndSet(0, resultCode)
                fin.countDown()
            }
        }
        ContextCompat.registerReceiver(ctx, rec, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            envoi(ArrayList(List(morceaux) { PendingIntent.getBroadcast(ctx, it, Intent(action).setPackage(ctx.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT) }))
            if (!fin.await(minutes, TimeUnit.MINUTES)) error("Pas de réponse du réseau. Vérifie avant de renvoyer.")
        } finally {
            ctx.unregisterReceiver(rec)
        }
        return erreur.get()
    }

    private fun sms(num: String, texte: String) {
        val g = gestionnaire()
        val morceaux = g.divideMessage(texte)
        when (val e = attendre(morceaux.size, 1) { g.sendMultipartTextMessage(num, null, morceaux, it, null) }) {
            0 -> Unit
            SmsManager.RESULT_ERROR_NO_SERVICE -> error("Pas de réseau mobile.")
            SmsManager.RESULT_ERROR_RADIO_OFF -> error("Le téléphone est en mode avion.")
            else -> error("Le SMS n'est pas parti (code $e).")
        }
    }

    private fun mms(a: List<String>, texte: String, pieces: List<Joint>) {
        val (f, uri) = Medias.fichier(ctx, "envoi.pdu")
        f.writeBytes(Multimedia.composer(a, texte, pieces, "E${System.currentTimeMillis().toString(16)}"))
        val e = try { attendre(1, 5) { gestionnaire().sendMultimediaMessage(ctx, uri, null, null, it[0]) } } finally { f.parentFile?.deleteRecursively() }
        when (e) {
            0 -> Unit
            SmsManager.MMS_ERROR_NO_DATA_NETWORK, SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS, 11 -> error("Pas de connexion au réseau MMS. Active les données mobiles.") // 11 : MMS_ERROR_DATA_DISABLED
            12 -> error("Ton opérateur a désactivé les MMS.") // MMS_ERROR_MMS_DISABLED_BY_CARRIER, Android 15
            SmsManager.MMS_ERROR_INVALID_APN -> error("Le MMS n'est pas réglé pour ton opérateur (APN).")
            else -> error("Le MMS n'est pas parti (code $e).")
        }
    }

    // ---- Questions du PC

    /** [lent] : la question vient par le Bluetooth, une photo y passe en taille d'écran. */
    fun repondre(m: String, p: JSONObject, lent: Boolean = false): Any {
        if (m.startsWith("fichiers.")) return Fichiers.faire(ctx, m.substringAfter('.'), p)
        if (m == "reponse") return true.also { SurPC.recevoir(p) }
        if (m == "transfert") return true.also { SurPC.avancer(ctx, p) }
        if (m == "nav") return (ctx.applicationContext as Echo).run { carnet.recevoir(p)?.let(::pageDuPC); carnet.json() }
        if (!smsPermis) error("Ouvre Echo-system sur le téléphone et autorise les SMS.")
        repertoire.assurer()
        return when (m) {
            "fils" -> JSONArray(lireFils().filter { it.date > coupure(it.id, true) }.map { f -> (apparencesPC.value[f.id] ?: Apparence()).let { f.json().put("couleur", it.couleur).put("fond", it.fond) } })
            "apparence" -> {
                val fil = p.getLong("fil")
                val fond = p.getString("fond")
                check(fond.length < 13 && fond.all { it in 'a'..'z' } || fond == apparencesPC.value[fil]?.fond) { "Fond inconnu." }
                habiller(fil, Apparence(p.getInt("couleur"), fond), p.optString("b").ifEmpty { null }?.let { Base64.decode(it, Base64.DEFAULT) }, true)
                true
            }
            "messages" -> page(p.getLong("fil"), p.optLong("avant"), true).let { JSONObject().put("liste", JSONArray(it.liste.map(Message::json))).put("suite", it.suite) }
            "lu" -> { lu(p.getLong("fil")); true }
            "effacer" -> { supprimer(p.getLong("fil"), p.optBoolean("partout"), true); true }
            "chercher" -> JSONArray(chercher(p.getString("q"), true).map { (f, m) -> m.json().put("fil", f.id) })
            "envoyer" -> {
                val pieces = p.optJSONArray("pieces")?.objets()?.map { Joint(it.getString("nom"), it.getString("type"), Base64.decode(it.getString("b"), Base64.DEFAULT)) } ?: emptyList()
                val texte = p.getString("texte")
                envoyer(p.optJSONArray("a")?.textes() ?: listOf(p.getString("a")), texte, p.optLong("fil"), if (pieces.isEmpty()) pieces else Medias.reduire(pieces, limiteMms() - texte.length * 3))
            }
            "image" -> Medias.pourPC(ctx, piece(p), lent && !p.optBoolean("entier")).let { (type, b) -> JSONObject().put("type", type).put("b", Base64.encodeToString(b, Base64.NO_WRAP)) }
            "feuilles" -> JSONArray(Medias.feuilles(ctx, piece(p)).map { (l, h) -> JSONArray(listOf(l, h)) })
            "texte" -> Medias.texte(ctx, piece(p))
            "contacts" -> JSONArray((repertoire.liste.value ?: emptyList()).map { JSONObject().put("id", it.id).put("nom", it.nom).put("nums", JSONArray(it.nums)).put("photo", it.photo ?: "").put("favori", it.favori) })
            "fiche" -> (p.optLong("id").takeIf { it > 0 } ?: repertoire.qui(p.optString("num"))?.id)?.let(repertoire::fiche)?.json() ?: JSONObject().put("id", 0)
            "enregistrer" -> {
                val id = p.optLong("id")
                val avant = if (id > 0) repertoire.fiche(id) ?: error("Ce contact n'existe plus.") else Fiche()
                (repertoire.fiche(repertoire.enregistrer(avant.avec(p))) ?: error("Ce contact n'existe plus.")).json()
            }
            "favori" -> { repertoire.favori(p.getLong("id"), p.getBoolean("oui")); true }
            "supprimer" -> { repertoire.supprimer(repertoire.fiche(p.getLong("id")) ?: error("Ce contact n'existe plus.")); true }
            "journal" -> JSONArray((ctx.applicationContext as Echo).journal.lire().map { a ->
                val q = repertoire.qui(a.num)
                JSONObject().put("id", a.id).put("num", a.num).put("nom", q?.nom ?: "").put("photo", q?.photo ?: "").put("type", a.type).put("date", a.date).put("duree", a.duree).put("nombre", a.nombre)
            })
            "appeler" -> { Appels.depuisPC(p.getString("num")); Journal.appeler(ctx, p.getString("num")); true }
            "appels" -> Appels.json(ctx)
            "repondre" -> { Appels.repondre(ctx, pc = true); true }
            "raccrocher" -> { Appels.raccrocher(ctx); true }
            "reprendre" -> { Appels.reprendre(); true }
            "casque" -> {
                val c = Casque.ici ?: error("Le Bluetooth n'est pas prêt sur le téléphone.")
                if (p.getString("faire") == "voir") { // le PC a vu un changement : on vérifie aussi ici
                    val l = p.getJSONArray("casques")
                    Casque.vus.value = Casque.Vus(List(l.length()) { l.getJSONObject(it).run { Casque.Vue(getString("adresse"), getString("nom"), getBoolean("ajoute"), getString("fixe"), getString("ou"), getBoolean("passe"), getBoolean("muet"), getString("manque")) } }, p.optString("refus"))
                    c.parler(false)
                    true
                }
                else c.faire(p.getString("faire"), p.getString("adresse")).also { if (it && p.getString("faire") == "prendre") montrer(Annonce(0, p.optString("nom").ifEmpty { "Tes écouteurs" }, "Le son sort de ce téléphone", null)) }
            }
            "pc" -> { Reglages.bt(ctx, p.getString("bt")); annoncer("telephone"); true }
            "micro" -> { Appels.micro(p.getBoolean("coupe")); true }
            "hautparleur" -> { Appels.hautParleur(p.getBoolean("oui")); true }
            "position" -> Position.maintenant(ctx).let { JSONObject().put("lon", it.longitude).put("lat", it.latitude).put("precision", it.accuracy) }
            "carte" -> { Notifs.lieu(ctx, p.getString("nom").take(200), p.getDouble("lon"), p.getDouble("lat"), p.optString("adresse").take(300)); true }
            "touche" -> { Appels.touche(p.getString("t").single { it in "0123456789*#" }); true }
            else -> error("Mets à jour Echo-system sur le téléphone.")
        }
    }

    /** Le PC ne désigne que nos propres pièces, jamais un fichier du téléphone. */
    private fun piece(p: JSONObject): String = p.getString("id").also { check(Medias.interne(it.substringBefore('#'))) { "Pièce inconnue." } }

    private companion object {
        val numero = AtomicInteger()
        val PARTS: Uri = Uri.parse("content://mms/part")
    }
}
