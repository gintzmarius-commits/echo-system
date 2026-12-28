package fr.echosystem

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.TelecomManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import fr.echosystem.ui.AccueilContacts
import fr.echosystem.ui.AccueilEcho
import fr.echosystem.ui.AccueilMessages
import fr.echosystem.ui.AccueilTelephone
import fr.echosystem.ui.Activite
import fr.echosystem.ui.EcranAppel
import fr.echosystem.ui.Route

class MessagesActivity : Activite() {
    @Composable override fun Accueil() = AccueilMessages()
    override fun pret() = app.boite.fils.value != null || !permis(*SMS)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (b == null) recevoir(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        recevoir(i)
    }

    /** Écrire à ce numéro, ou envoyer ce qu'une autre appli partage. */
    private fun recevoir(i: Intent) {
        when (i.action) {
            Intent.ACTION_SENDTO -> {
                val num = i.data?.schemeSpecificPart?.substringBefore('?') ?: ""
                val texte = i.getStringExtra("sms_body") ?: ""
                avec(*SMS) { pile.depuisLeDebut(if (num.isBlank()) Route.Nouveau(texte) else Route.Conversation(app.boite.filPour(num.split(',', ';').map(String::trim).filter(String::isNotEmpty)), texte)) }
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val l = if (i.action == Intent.ACTION_SEND) listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)) else IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
                // seulement ce qu'une autre appli prête : jamais un chemin de fichier, ni nos propres fichiers
                val ids = l.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }.map(Uri::toString)
                pile.depuisLeDebut(Route.Nouveau(i.getStringExtra(Intent.EXTRA_TEXT) ?: "", ids))
            }
        }
    }
}

class ContactsActivity : Activite() {
    @Composable override fun Accueil() = AccueilContacts()
    override fun pret() = app.repertoire.liste.value != null || !permis(*CONTACTS)
}

class TelephoneActivity : Activite() {
    var onglet by mutableIntStateOf(0)
    var numero by mutableStateOf("")
    val reglages by lazy { getSharedPreferences("telephone", MODE_PRIVATE) }
    /** Android 15 refuse ce rôle aux applis installées hors du Play Store, tant qu'on ne l'a pas débloqué dans leur fiche. */
    var refuse by mutableStateOf(false)
    private val role = registerForActivityResult(StartActivityForResult()) { app.journal.ouvrir(); refuse = Build.VERSION.SDK_INT >= 35 && !Appels.parDefaut(this) }

    @Composable override fun Accueil() = AccueilTelephone()
    override fun pret() = app.journal.liste.value != null || !permis(*APPELS)

    override fun onCreate(b: Bundle?) {
        app.journal.ouvrir()
        super.onCreate(b)
        if (b == null) recevoir(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        recevoir(i)
    }

    /** Un numéro à composer, venu d'une autre appli. Il s'affiche, il n'est jamais appelé tout seul. */
    private fun recevoir(i: Intent) {
        if (i.action != Intent.ACTION_DIAL && i.action != Intent.ACTION_VIEW) return
        while (pile.entrees.size > 1) pile.entrees.removeAt(pile.entrees.lastIndex)
        i.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart?.let { numero = it }
        onglet = if (i.action == Intent.ACTION_DIAL || i.data?.scheme == "tel") 2 else 0 // sinon, c'est la notification des appels manqués
    }

    fun devenirDefaut() {
        val i = if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_DIALER)
        else Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, packageName)
        role.launch(i)
    }

    /** Xiaomi bloque l'écran d'appel par-dessus l'écran verrouillé tant qu'on ne l'a pas autorisé là. */
    fun reglagesXiaomi() {
        val i = Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", packageName)
        runCatching { startActivity(i) }.onFailure { ouvrirFiche() }
    }

    companion object {
        fun clavier(c: Context) = Intent(c, TelephoneActivity::class.java).setAction(Intent.ACTION_DIAL)
    }
}

class EchoActivity : Activite() {
    @Composable override fun Accueil() {
        var pc by remember { mutableStateOf(Reglages.pc(this)?.nom) }
        var connecte by remember { mutableStateOf(EchoService.connecte) }
        DisposableEffect(Unit) {
            val f = { ev: String, _: Any? -> if (ev == "telephone") runOnUiThread { pc = Reglages.pc(this@EchoActivity)?.nom; connecte = EchoService.connecte } }
            app.boite.ecouter(f)
            onDispose { app.boite.oublier(f) }
        }
        AccueilEcho(pc, connecte)
    }
}

/** L'appel en cours, par-dessus l'écran verrouillé s'il le faut. */
class AppelActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT).let { enableEdgeToEdge(it, it) }
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        if (intent.action == "repondre") Appels.repondre()
        setContent { EcranAppel(this) }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.action == "repondre") Appels.repondre()
    }

    override fun onStart() { super.onStart(); Appels.devant(true) }
    override fun onStop() { super.onStop(); Appels.devant(false) }

    companion object {
        fun ouvrir(c: Context): Intent = Intent(c, AppelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    }
}
