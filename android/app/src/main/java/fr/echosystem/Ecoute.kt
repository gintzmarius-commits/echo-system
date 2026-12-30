package fr.echosystem

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.UserHandle
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import androidx.core.graphics.drawable.toBitmap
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
        relire() // retrouve aussi les boutons « Répondre » après un redémarrage
    }

    override fun onListenerDisconnected() { ici = null }

    override fun onNotificationPosted(s: StatusBarNotification, rangs: RankingMap) {
        if (s.packageName == packageName && s.notification.channelId == Notifs.CANAL) return // la nôtre
        val app = APPS[s.packageName]
        if (app == null) { // l'appli de SMS du téléphone, si ce n'est pas Google Messages : on lit ses messages dans la base d'Android
            if (s.packageName == Sms.getDefaultSmsPackage(this) && s.notification.category == Notification.CATEGORY_MESSAGE && Notifs.remplace(this)) cancelNotification(s.key) else autre(s, rangs)
            return
        }
        if (s.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return fond.postDelayed({ ranger(s) }, 1500).let { }
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(s.notification) ?: return autre(s, rangs)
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
        // On ne la retire qu'une fois sa bulle montrée : son canal ne doit plus en faire surgir.
        if (Bulles.actives(this)) Ranking().takeIf { rangs.getRanking(s.key, it) }?.channel?.takeIf { it.importance >= NotificationManager.IMPORTANCE_HIGH }?.let { Bulles.baisser(this, s.packageName, s.user, it) }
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

    /** Les notifications des autres applis restent dans le volet, avec leur son et leurs boutons. La goutte de verre remplace la bulle d'Android. */
    private fun autre(s: StatusBarNotification, rangs: RankingMap) {
        if (s.packageName == packageName && !BuildConfig.ESSAI || !Bulles.actives(this)) return
        val rang = Ranking().takeIf { rangs.getRanking(s.key, it) } ?: return
        val canal = rang.channel ?: return
        val n = s.notification
        fun drapeau(f: Int) = n.flags and f != 0
        // Un appel ou une alarme garde l'écran d'Android, avec ses boutons. S'il est venu par un canal baissé, on le montre aussi : il ne doit pas passer inaperçu.
        val urgent = n.fullScreenIntent != null || n.category == Notification.CATEGORY_CALL || n.category == Notification.CATEGORY_ALARM
        if (urgent) { if (!Bulles.laisser(this, s.packageName, s.user, canal)) return }
        else {
            if (drapeau(Notification.FLAG_ONGOING_EVENT) || drapeau(Notification.FLAG_FOREGROUND_SERVICE)) return // un téléchargement, un trajet : rien qui arrive
            if (canal.importance >= NotificationManager.IMPORTANCE_HIGH) return Bulles.baisser(this, s.packageName, s.user, canal)
            if (rang.importance < NotificationManager.IMPORTANCE_DEFAULT) return // une notification silencieuse
        }
        val titre = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val texte = (n.extras.getCharSequence(Notification.EXTRA_TEXT) ?: n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: n.tickerText)?.toString()?.trim().orEmpty()
        val avant = vues.put(s.key, titre + texte)
        if (avant == titre + texte || avant != null && drapeau(Notification.FLAG_ONLY_ALERT_ONCE) || System.currentTimeMillis() - s.postTime > 10_000) return
        val resume = drapeau(Notification.FLAG_GROUP_SUMMARY)
        if (!resume) groupes[s.groupKey] = s.postTime
        fond.postDelayed({
            if (resume && s.postTime - (groupes[s.groupKey] ?: 0) < 5000) return@postDelayed // celle qu'il résume vient de passer
            val appli = @Suppress("DEPRECATION") n.extras.getParcelable<ApplicationInfo>("android.appInfo") ?: runCatching { packageManager.getApplicationInfo(s.packageName, 0) }.getOrNull()
            val nom = appli?.let { packageManager.getApplicationLabel(it).toString() }.orEmpty()
            val cote = (46 * resources.displayMetrics.density).toInt()
            val image = runCatching { n.getLargeIcon()?.loadDrawable(this)?.toBitmap() }.getOrNull()?.let { RoundedBitmapDrawableFactory.create(resources, it).apply { isCircular = true } }
                ?: appli?.let(packageManager::getApplicationIcon) ?: packageManager.defaultActivityIcon
            boite.montrer(Annonce(0, titre.ifEmpty { nom }, texte.ifEmpty { "Nouvelle notification" }, null, app = nom, image = image.toBitmap(cote, cote)) { ouvrir(s) })
        }, if (resume) 1000 else 0)
    }

    /** Ce que ferait un appui sur la notification elle-même. */
    private fun ouvrir(s: StatusBarNotification) {
        val o = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 34) o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        runCatching { (s.notification.contentIntent ?: s.notification.fullScreenIntent)?.send(this, 0, null, null, null, null, o.toBundle()) }.onFailure { Log.w("Echo", "ouvrir ${s.packageName}", it) }
        if (s.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) runCatching { cancelNotification(s.key) }
    }

    /** L'utilisateur a remis lui-même une bulle dans les réglages d'Android : c'est lui qui décide. */
    override fun onNotificationChannelModified(pkg: String, u: UserHandle, c: NotificationChannel, type: Int) {
        if (type == NOTIFICATION_CHANNEL_OR_GROUP_ADDED && pkg == GOOGLE && c.importance >= NotificationManager.IMPORTANCE_HIGH && Bulles.actives(this)) return Bulles.baisser(this, pkg, u, c)
        if (type == NOTIFICATION_CHANNEL_OR_GROUP_UPDATED && c.importance >= NotificationManager.IMPORTANCE_HIGH && Bulles.baisse(this, pkg, u, c.id)) Bulles.laisser(this, pkg, u, c)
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
        vues.remove(s.key)
        val cle = cles.remove(s.key)?.cle ?: return
        // l'appli d'origine retire sa notification quand on a lu la conversation
        if (raison == REASON_APP_CANCEL || raison == REASON_CLICK) fond.postDelayed({ boite.notes.lu(cle); boite.actualiser() }, 2600)
    }

    private fun relire() {
        if (!Bulles.voulues(this) || !Notifs.remplace(this)) Bulles.rendre(this)
        // Google Messages a un canal par discussion : on n'attend pas que chacune ait fait surgir une première bulle.
        if (Bulles.actives(this)) runCatching { getNotificationChannels(GOOGLE, Process.myUserHandle()) }.getOrNull()?.filter { it.importance >= NotificationManager.IMPORTANCE_HIGH }?.forEach { Bulles.baisser(this, GOOGLE, Process.myUserHandle(), it) }
        val rangs = runCatching { currentRanking }.getOrNull() ?: return
        runCatching { activeNotifications }.getOrNull()?.forEach { onNotificationPosted(it, rangs) }
    }

    companion object {
        private const val GOOGLE = "com.google.android.apps.messaging"
        /** Les autres notifications déjà montrées, et la dernière de chaque groupe. */
        private val vues = ConcurrentHashMap<String, String>()
        private val groupes = ConcurrentHashMap<String, Long>()

        /** À appeler quand l'utilisateur change d'avis sur les bulles des autres applis. */
        fun relire() { ici?.relire() }

        /** Vide = Google Messages : ses conversations se mélangent aux SMS. WhatsApp reste dans WhatsApp. */
        val APPS = mapOf(
            GOOGLE to "",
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
