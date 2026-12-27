package fr.echosystem

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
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

    override fun onListenerConnected() {
        // retrouve aussi les boutons « Répondre » après un redémarrage
        runCatching { activeNotifications }.getOrNull()?.forEach(::onNotificationPosted)
    }

    override fun onNotificationPosted(s: StatusBarNotification) {
        val app = APPS[s.packageName] ?: return
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(s.notification) ?: return
        val autres = style.messages.filter { it.person != null }
        val dernier = autres.lastOrNull()?.person ?: return
        val nom = (style.conversationTitle ?: dernier.name ?: return).toString()
        val num = autres.firstNotNullOfOrNull { it.person?.uri?.takeIf { u -> u.startsWith("tel:") } }?.let { android.net.Uri.decode(it.substring(4)) } ?: ""
        val c = Conversation("${s.packageName}|${s.notification.shortcutId ?: nom}", app, nom, if (style.isGroupConversation) "" else num, style.isGroupConversation)
        s.notification.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }?.let { boutons[c.cle] = it }
        cles[s.key] = c.cle
        // Un SMS a aussi sa notification : on laisse à la base d'Android le temps de le ranger, puis on trie.
        fond.postDelayed({
            var neuf = false
            for (m in style.messages) {
                val texte = m.text?.toString()?.ifBlank { null } ?: if (m.dataUri != null) "Photo ou pièce jointe (à ouvrir sur le téléphone)" else continue
                val moi = m.person == null
                if (app.isEmpty() && dansAndroid(texte, m.timestamp)) continue
                if (boite.notes.ajouter(c, m.person?.name?.toString() ?: "", texte, m.timestamp, moi) && !moi) {
                    neuf = true
                    if (System.currentTimeMillis() - m.timestamp < 120_000)
                        boite.arrive(boite.filDe(c), if (c.groupe) "${m.person?.name} (${c.nom})" else c.nom, texte)
                }
            }
            if (neuf) boite.annoncer("change")
        }, 2500)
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
        val cle = cles.remove(s.key) ?: return
        // l'appli d'origine retire sa notification quand on a lu la conversation
        if (raison == REASON_APP_CANCEL || raison == REASON_CLICK) fond.postDelayed({ boite.notes.lu(cle); boite.annoncer("change") }, 2600)
    }

    companion object {
        /** Vide = Google Messages : ses conversations se mélangent aux SMS. */
        val APPS = mapOf(
            "com.google.android.apps.messaging" to "",
            "com.whatsapp" to "WhatsApp",
            "com.instagram.android" to "Instagram",
            "com.facebook.orca" to "Messenger",
            "com.snapchat.android" to "Snapchat",
            "com.discord" to "Discord",
            "org.telegram.messenger" to "Telegram",
            "org.thoughtcrime.securesms" to "Signal",
        ) + if (BuildConfig.DEBUG) mapOf("com.android.shell" to "", "fr.echosystem" to "") else emptyMap()

        private val boutons = ConcurrentHashMap<String, Notification.Action>()
        private val cles = ConcurrentHashMap<String, String>()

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
