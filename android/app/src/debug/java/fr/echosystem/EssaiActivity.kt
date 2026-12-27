package fr.echosystem

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput

/** Relie sans caméra (code), ou publie une notification de RCS avec son bouton Répondre (rcs, num). */
class EssaiActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        intent.getStringExtra("code")?.let { (application as Echo).relier(Association.depuisQR(it)!!) }
        intent.getStringExtra("rcs")?.let { rcs(it, intent.getStringExtra("num")!!) }
        finish()
    }

    private fun rcs(texte: String, num: String) {
        val g = getSystemService(NotificationManager::class.java)
        g.createNotificationChannel(NotificationChannel("essai", "Essai", NotificationManager.IMPORTANCE_DEFAULT))
        val lui = Person.Builder().setName(num).setUri("tel:$num").build()
        val rep = PendingIntent.getBroadcast(this, 0, Intent(this, EssaiReponse::class.java), PendingIntent.FLAG_MUTABLE)
        g.notify(77, NotificationCompat.Builder(this, "essai").setSmallIcon(R.drawable.ic_petit)
            .setStyle(NotificationCompat.MessagingStyle(Person.Builder().setName("Moi").build()).addMessage(texte, System.currentTimeMillis(), lui))
            .addAction(NotificationCompat.Action.Builder(null, "Répondre", rep).addRemoteInput(RemoteInput.Builder("texte").setLabel("Répondre").build()).build())
            .build())
    }
}

class EssaiReponse : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Log.i("Echo", "RCS envoyé : " + RemoteInput.getResultsFromIntent(i)?.getCharSequence("texte"))
    }
}
