package fr.echosystem

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap
import kotlin.concurrent.thread

/**
 * Les notifications de messages d'Echo-system, à la place de celles des autres applis (Ecoute.kt les retire).
 * À l'écran, le message tombe en goutte de verre (Survol). Celle-ci sonne, et reste dans le volet et sur l'écran verrouillé, qu'Android dessine lui-même.
 */
object Notifs {
    const val CANAL = "messages"
    private const val REPONSE = "texte"

    private fun service(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).also {
        // Sans « HIGH », Android la garde dans le volet : c'est la goutte qui s'affiche par-dessus les applis.
        it.createNotificationChannel(NotificationChannel(CANAL, "Messages", NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** On ne retire celles des autres que si on peut montrer les nôtres : jamais de message perdu. */
    fun remplace(ctx: Context) = Settings.canDrawOverlays(ctx) && service(ctx).run { areNotificationsEnabled() && getNotificationChannel(CANAL).importance != NotificationManager.IMPORTANCE_NONE }

    /** [outils] : les boutons propres à l'appli d'origine, comme « Copier le code ». [muette] : ce message n'est pas nouveau. */
    fun montrer(ctx: Context, a: Annonce, outils: List<Notification.Action> = emptyList(), muette: Boolean = false) {
        val nm = service(ctx)
        val tag = "fil${a.fil}"
        val avant = nm.activeNotifications.firstOrNull { it.tag == tag }?.notification?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification)
        val lui = Person.Builder().setName(a.nom).setKey(tag).apply { a.photo?.let { p -> Medias.lire(ctx, p, 128)?.let { setIcon(IconCompat.createWithBitmap(it)) } } }.build()
        val style = (avant ?: NotificationCompat.MessagingStyle(Person.Builder().setName("Moi").build())).addMessage(a.texte, System.currentTimeMillis(), lui)
        val n = NotificationCompat.Builder(ctx, CANAL).setSmallIcon(R.drawable.ic_petit).setColor(0xFF6E3AD6.toInt()).setStyle(style)
            .setCategory(Notification.CATEGORY_MESSAGE).setAutoCancel(true).setSilent(muette)
            .setContentIntent(PendingIntent.getActivity(ctx, 0, ouvrir(ctx, a.fil).setData(Uri.parse("echo:$tag")), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(NotificationCompat.Action.Builder(null, "Répondre", geste(ctx, a.fil, "repondre", PendingIntent.FLAG_MUTABLE)).addRemoteInput(RemoteInput.Builder(REPONSE).setLabel("Répondre").build()).build())
            .addAction(0, "Marquer comme lu", geste(ctx, a.fil, "lu", PendingIntent.FLAG_IMMUTABLE))
        outils.firstOrNull()?.let { n.addAction(NotificationCompat.Action.Builder.fromAndroidAction(it).build()) }
        nm.notify(tag, 1, n.build())
    }

    /** Un lieu envoyé par le PC : il tombe en goutte de verre, et reste dans le volet jusqu'à ce qu'on l'ouvre. */
    fun lieu(ctx: Context, nom: String, lon: Double, lat: Double, adresse: String) {
        val i = MapsActivity.ouvrir(ctx, "geo:$lat,$lon?q=" + Uri.encode("$lat,$lon($nom)"))
        val texte = adresse.ifEmpty { "Envoyé depuis ton PC" }
        service(ctx).run {
            createNotificationChannel(NotificationChannel("lieux", "Lieux envoyés par le PC", NotificationManager.IMPORTANCE_DEFAULT))
            notify("lieu", 1, NotificationCompat.Builder(ctx, "lieux").setSmallIcon(R.drawable.ic_petit).setColor(0xFF6E3AD6.toInt()).setContentTitle(nom).setContentText(texte).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
        }
        val cote = (46 * ctx.resources.displayMetrics.density).toInt()
        (ctx.applicationContext as Echo).boite.montrer(Annonce(0, nom, texte, null, app = "Echo-maps", image = ctx.packageManager.getActivityIcon(ComponentName(ctx, MapsActivity::class.java)).toBitmap(cote, cote)) { service(ctx).cancel("lieu", 1); ctx.startActivity(i) })
    }

    /** Cette discussion a changé de numéro : sa notification doit ouvrir la bonne. */
    fun deplacer(ctx: Context, de: Long, a: Annonce) {
        if (service(ctx).activeNotifications.none { it.tag == "fil$de" }) return
        retirer(ctx, de)
        montrer(ctx, a, Ecoute.outils(de), true)
    }

    fun retirer(ctx: Context, fil: Long) = service(ctx).cancel("fil$fil", 1)

    fun ouvrir(ctx: Context, fil: Long): Intent = Intent(ctx, MessagesActivity::class.java).setAction(Echo.CONVERSATION).putExtra("fil", fil).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun geste(ctx: Context, fil: Long, quoi: String, plus: Int) =
        PendingIntent.getBroadcast(ctx, 0, Intent(ctx, ActionMessage::class.java).setAction(quoi).setData(Uri.parse("echo:fil$fil")).putExtra("fil", fil), plus or PendingIntent.FLAG_UPDATE_CURRENT)

    internal fun reponse(i: Intent) = RemoteInput.getResultsFromIntent(i)?.getCharSequence(REPONSE)?.toString()?.trim().orEmpty()
}

/** Les boutons de la notification : répondre, ou marquer comme lu. */
class ActionMessage : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val boite = (c.applicationContext as Echo).boite
        val fil = i.getLongExtra("fil", 0)
        val texte = Notifs.reponse(i)
        val suite = goAsync()
        val envoi = thread {
            try {
                if (i.action == "repondre" && texte.isNotEmpty()) boite.envoyer(boite.numeros(fil), texte, fil)
                boite.lu(fil)
                Notifs.retirer(c, fil)
            } catch (e: Exception) { // la réponse n'est pas partie : on le dit à sa place
                Log.w("Echo", "réponse depuis la notification", e)
                Notifs.montrer(c, Annonce(fil, "Réponse non envoyée", e.message ?: "Ouvre la discussion pour réessayer.", null))
            }
        }
        // Un SMS peut mettre plus de dix secondes à partir : Android fermerait l'appli avant la fin.
        thread { envoi.join(7000); suite.finish() }
    }
}
