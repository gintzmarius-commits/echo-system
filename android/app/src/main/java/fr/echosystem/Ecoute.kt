package fr.echosystem

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import java.util.concurrent.ConcurrentHashMap

/**
 * Google ne donne pas accès aux RCS. On note donc chaque message quand sa notification passe,
 * et on répond avec le bouton « Répondre » de cette notification.
 */
class Ecoute : NotificationListenerService() {
    private val boite get() = (application as Echo).boite
    private val fond = Handler(HandlerThread("ecoute").apply { start() }.looper)
    private val photos = ConcurrentHashMap<Uri, ByteArray>()

    override fun onListenerConnected() {
        ici = this
        // retrouve aussi les boutons « Répondre » après un redémarrage
        runCatching { activeNotifications }.getOrNull()?.forEach(::onNotificationPosted)
    }

    override fun onListenerDisconnected() { ici = null }

    override fun onNotificationPosted(s: StatusBarNotification) {
        if (s.packageName == packageName && s.notification.channelId == Notifs.CANAL) return // la nôtre
        val app = APPS[s.packageName]
        if (app == null) { // l'appli de SMS du téléphone, si ce n'est pas Google Messages : on lit ses messages dans la base d'Android
            if (s.packageName == Sms.getDefaultSmsPackage(this) && s.notification.category == Notification.CATEGORY_MESSAGE && Notifs.remplace(this)) cancelNotification(s.key)
            return
        }
        if (s.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return fond.postDelayed({ ranger(s) }, 1500).let { }
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(s.notification) ?: return
        val autres = style.messages.filter { it.person != null }
        val dernier = autres.lastOrNull()?.person ?: return
        val nom = (style.conversationTitle ?: dernier.name ?: return).toString()
        val num = autres.firstNotNullOfOrNull { it.person?.uri?.takeIf { u -> u.startsWith("tel:") } }?.let { Uri.decode(it.substring(4)) }
            ?: nom.takeIf { it.none(Char::isLetter) && it.count(Char::isDigit) >= 8 } ?: "" // un inconnu : Google n'écrit son numéro que dans le titre
        val c = Conversation("${s.packageName}|${s.notification.shortcutId ?: nom}", app, nom, if (style.isGroupConversation) "" else num, style.isGroupConversation)
        s.notification.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }?.let { boutons[c.cle] = it }
        cles[s.key] = c
        // La goutte de verre n'attend pas le tri ci-dessous : elle tombe dès que le message est là.
        val m = autres.last()
        val dit = m.text?.toString()?.trim().orEmpty().ifEmpty { Piece("", m.dataMimeType ?: "image/").nature }
        val remplace = Notifs.remplace(this)
        fond.post {
            val a = annonce(c, m.person?.name?.toString() ?: "", dit)
            outils[a.fil] = s.notification.actions.orEmpty().filter { it.remoteInputs.isNullOrEmpty() && (Build.VERSION.SDK_INT < 28 || it.semanticAction != Notification.Action.SEMANTIC_ACTION_MARK_AS_READ) }
            if (System.currentTimeMillis() - m.timestamp < 10_000) boite.voir(a)
            else if (remplace && !boite.dejaLu(a.fil, m.timestamp)) Notifs.montrer(this, a, outils(a.fil), true) // elle était là avant nous
        }
        // Une photo, une vidéo ou un son est prêté le temps de la notification : on le copie tout de suite.
        for (m in style.messages) {
            val uri = m.dataUri?.takeIf { m.dataMimeType?.substringBefore('/') in setOf("image", "video", "audio") } ?: continue
            fond.post { runCatching { contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.onSuccess { photos[uri] = it } }
        }
        if (remplace) fond.post { runCatching { cancelNotification(s.key) } } // après la copie : les pièces partent avec elle
        // Un SMS a aussi sa notification : on laisse à la base d'Android le temps de le ranger, puis on trie.
        fond.postDelayed({
            var neuf = false
            val efface = boite.effaceJusque(boite.filDe(c))
            for (m in style.messages) {
                if (m.timestamp <= efface) continue // la notification redonne aussi les messages d'une discussion supprimée
                val photo = m.dataUri?.let { photos.remove(it) }
                val dit = m.text?.toString()?.trim().orEmpty()
                // « Photo » tout seul ne dit rien de plus que la photo elle-même
                val texte = if (photo != null && dit.length < 12) "" else dit.ifEmpty { if (m.dataUri != null) "Pièce jointe à ouvrir dans ${app.ifEmpty { "Google Messages" }}" else continue }
                val moi = m.person == null
                if (app.isEmpty() && dansAndroid(texte, m.timestamp) || m.dataUri != null && boite.notes.existe(c, m.timestamp, moi)) continue
                val note = boite.notes.ajouter(c, m.person?.name?.toString() ?: "", texte, m.timestamp, moi, if (photo != null) m.dataMimeType else null) ?: continue
                if (photo != null) Medias.ranger(this, note, photo)
                if (!moi) {
                    neuf = true
                    if (System.currentTimeMillis() - m.timestamp < 120_000)
                        boite.arrive(annonce(c, m.person?.name?.toString() ?: "", texte.ifEmpty { Piece("", m.dataMimeType ?: "image/").nature }))
                }
            }
            if (neuf) boite.actualiser()
            if (System.currentTimeMillis() - m.timestamp < 7_000) boite.voir(annonce(c, m.person?.name?.toString() ?: "", dit))
        }, 2500)
    }

    /** Le résumé d'un groupe de notifications n'a plus rien à résumer quand on les a toutes remplacées. */
    private fun ranger(s: StatusBarNotification) {
        val reste = runCatching { activeNotifications }.getOrNull().orEmpty().any { it.groupKey == s.groupKey && it.key != s.key }
        if (!reste && Notifs.remplace(this)) runCatching { cancelNotification(s.key) }
    }

    private fun annonce(c: Conversation, de: String, texte: String): Annonce {
        val fil = boite.filDe(c)
        // Google Messages ne donne pas toujours le numéro : la photo vient alors de la conversation
        val photo = if (c.num.isEmpty()) boite.fils.value?.firstOrNull { it.id == fil }?.photo else boite.repertoire.qui(c.num)?.photo
        return Annonce(fil, if (c.groupe) "$de (${c.nom})" else c.nom, texte, photo, c.groupe, c.app)
    }

    /** Ce message est-il un SMS ou un MMS déjà rangé par Android ? */
    private fun dansAndroid(texte: String, date: Long): Boolean {
        if (!boite.smsPermis) return true // sans les SMS, impossible de trier : on ne note rien
        val sms = contentResolver.query(Sms.CONTENT_URI, arrayOf("_id"), "body = ? AND date BETWEEN ? AND ?", arrayOf(texte, "${date - 300_000}", "${date + 300_000}"), null)
        if (sms?.use { it.moveToFirst() } == true) return true
        val s = date / 1000
        val mms = contentResolver.query(Mms.CONTENT_URI, arrayOf("_id"), "date BETWEEN ? AND ? AND m_type IN (128, 132)", arrayOf("${s - 60}", "${s + 60}"), null)
        return mms?.use { it.moveToFirst() } == true
    }

    override fun onNotificationRemoved(s: StatusBarNotification, r: RankingMap?, raison: Int) {
        val cle = cles.remove(s.key)?.cle ?: return
        // l'appli d'origine retire sa notification quand on a lu la conversation
        if (raison == REASON_APP_CANCEL || raison == REASON_CLICK) fond.postDelayed({ boite.notes.lu(cle); boite.actualiser() }, 2600)
    }

    companion object {
        /** Vide = Google Messages : ses conversations se mélangent aux SMS. WhatsApp reste dans WhatsApp. */
        val APPS = mapOf(
            "com.google.android.apps.messaging" to "",
            "com.instagram.android" to "Instagram",
            "com.facebook.orca" to "Messenger",
            "com.snapchat.android" to "Snapchat",
            "com.discord" to "Discord",
            "org.telegram.messenger" to "Telegram",
            "org.thoughtcrime.securesms" to "Signal",
        ) + if (BuildConfig.ESSAI) mapOf("com.android.shell" to "", "fr.echosystem" to "") else emptyMap()

        private val boutons = ConcurrentHashMap<String, Notification.Action>()
        private val cles = ConcurrentHashMap<String, Conversation>()
        @Volatile private var ici: Ecoute? = null

        /** Vrai si les SMS passent aussi par ici : Google Messages les reçoit, et nous lisons ses notifications. */
        fun suitLesSms(ctx: Context) = ici != null && Sms.getDefaultSmsPackage(ctx) in APPS

        private val outils = ConcurrentHashMap<Long, List<Notification.Action>>()
        fun outils(fil: Long) = outils[fil].orEmpty()

        /** Nos notifications remplacent-elles celles des autres applis ? */
        fun remplace(ctx: Context) = ici != null && Notifs.remplace(ctx)

        fun peutRepondre(c: Conversation) = boutons.containsKey(c.cle)

        /** Retire les notifications des conversations lues dans notre appli. */
        fun retirer(lue: (Conversation) -> Boolean) {
            for ((cle, c) in cles) if (lue(c)) runCatching { ici?.cancelNotification(cle) }
        }

        fun repondre(ctx: Context, c: Conversation, texte: String): Boolean {
            val a = boutons[c.cle] ?: return false
            val champs = a.remoteInputs ?: return false
            val i = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            RemoteInput.addResultsToIntent(champs, i, Bundle().apply { champs.forEach { putCharSequence(it.resultKey, texte) } })
            return try {
                a.actionIntent.send(ctx, 0, i)
                true
            } catch (e: PendingIntent.CanceledException) {
                boutons.remove(c.cle)
                false
            }
        }
    }
}
