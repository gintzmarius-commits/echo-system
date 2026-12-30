package fr.echosystem

import android.app.DownloadManager
import android.app.DownloadManager.Query
import android.app.DownloadManager.Request
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Les fichiers que Navigateur télécharge. Android les porte, même quand l'appli est fermée ; c'est nous qui les montrons, à la place de sa notification. */
object Arrivages {
    private const val WEB = "web"
    private val portee = CoroutineScope(Dispatchers.IO)
    private var suivi: Job? = null

    fun lancer(ctx: Context, r: Request) {
        ctx.getSystemService(DownloadManager::class.java).enqueue(r.setNotificationVisibility(Request.VISIBILITY_HIDDEN))
        suivre(ctx.applicationContext)
    }

    /** Montre l'avancée de ce qui est en route, jusqu'au dernier fichier. */
    @Synchronized
    fun suivre(ctx: Context) {
        suivi?.cancel()
        suivi = portee.launch {
            do {
                val l = lire(ctx, Query().setFilterByStatus(DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or DownloadManager.STATUS_PAUSED)).map { it.first }
                SurPC.transferts.update { t -> t.filterValues { it.de != WEB } + l.associateBy(Transfert::id) }
                delay(300)
            } while (l.isNotEmpty())
        }
    }

    fun annuler(ctx: Context, t: Transfert) { ctx.getSystemService(DownloadManager::class.java).remove(t.id.substring(WEB.length).toLong()) }

    /** Avec l'état de chacun, tel qu'Android le donne. */
    private fun lire(ctx: Context, q: Query): List<Pair<Transfert, Int>> = ctx.getSystemService(DownloadManager::class.java).query(q)?.use { c ->
        fun texte(k: String) = c.getString(c.getColumnIndexOrThrow(k)) ?: ""
        fun nombre(k: String) = c.getLong(c.getColumnIndexOrThrow(k))
        List(c.count) {
            c.moveToPosition(it)
            Transfert(
                WEB + nombre(DownloadManager.COLUMN_ID), WEB, hoteDe(texte(DownloadManager.COLUMN_URI)), texte(DownloadManager.COLUMN_TITLE), 1,
                nombre(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR), nombre(DownloadManager.COLUMN_TOTAL_SIZE_BYTES), false, "", Uri.parse(texte(DownloadManager.COLUMN_LOCAL_URI)).path ?: "",
            ) to nombre(DownloadManager.COLUMN_STATUS).toInt()
        }
    } ?: emptyList()

    /** Android prévient qu'un fichier est arrivé, ou qu'il n'arrivera pas. */
    class Fin : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val attente = goAsync()
            portee.launch {
                try {
                    val (t, etat) = lire(c, Query().setFilterById(i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1))).firstOrNull() ?: return@launch // annulé
                    if (etat == DownloadManager.STATUS_SUCCESSFUL) SurPC.arrive(c.applicationContext, File(t.chemin), t.nom, "Téléchargé")
                    else (c.applicationContext as Echo).boite.montrer(Annonce(0, t.nom, "Le téléchargement s'est arrêté. Vérifie ta connexion et la place qu'il te reste.", null))
                } finally { attente.finish() }
            }
        }
    }
}
