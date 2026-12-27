@file:Suppress("DEPRECATION")

package fr.echosystem.ui

import android.content.Context
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.echosystem.AppelActivity
import fr.echosystem.AppelEnCours
import fr.echosystem.Appels
import fr.echosystem.Echo
import fr.echosystem.ServiceAppels
import fr.echosystem.TelephoneActivity
import fr.echosystem.joliNumero
import kotlinx.coroutines.delay

private fun etat(a: AppelEnCours, maintenant: Long): String = when (a.etat) {
    Call.STATE_RINGING -> "Appel entrant"
    Call.STATE_DIALING, Call.STATE_CONNECTING -> "Appel…"
    Call.STATE_HOLDING -> "En attente"
    Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> "Appel terminé"
    Call.STATE_SELECT_PHONE_ACCOUNT -> "Avec quelle carte SIM ?"
    else -> if (a.debut > 0) chrono(maxOf(0, maintenant - a.debut) / 1000) else "En ligne"
}

@Composable
fun EcranAppel(a: AppelActivity) {
    val appels by Appels.liste.collectAsState()
    val son by Appels.son.collectAsState()
    var dernier by remember { mutableStateOf<AppelEnCours?>(null) }
    val c = appels.firstOrNull { it.sonne } ?: appels.firstOrNull { !it.pause } ?: appels.firstOrNull()
    if (c != null) dernier = c
    // Plus d'appel : l'écran le dit une seconde, puis s'en va.
    LaunchedEffect(c == null) { if (c == null) { delay(1100); a.finishAndRemoveTask() } }
    val vu = c ?: dernier ?: return
    val autre = appels.firstOrNull { it.appel !== vu.appel }
    val nom = remember(vu) { ServiceAppels.nomAppel(a, vu) }
    val rep = (a.application as Echo).repertoire
    val photo = remember(vu.num) { rep.qui(vu.num)?.photo?.uppercase() }
    var maintenant by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(vu.debut) { while (true) { maintenant = System.currentTimeMillis(); delay(1000 - (maintenant - vu.debut).mod(1000L)) } }
    var clavier by remember { mutableStateOf(false) }
    var sorties by remember { mutableStateOf(false) }
    var reponses by remember { mutableStateOf(false) }
    val route = son?.route ?: CallAudioState.ROUTE_EARPIECE

    // À l'oreille, l'écran s'éteint pour que la joue n'appuie sur rien.
    DisposableEffect(c != null && !vu.sonne && route == CallAudioState.ROUTE_EARPIECE) {
        val pm = a.getSystemService(Context.POWER_SERVICE) as PowerManager
        val v = if (c != null && !vu.sonne && route == CallAudioState.ROUTE_EARPIECE && pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK))
            pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "echo:appel").apply { acquire(4 * 3_600_000L) } else null
        onDispose { v?.release() }
    }

    val vif = teintes(nom, false).second
    Theme(true) {
        Ecran({ d ->
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(bottom = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (autre != null) Row(Modifier.padding(top = 14.dp).touche { autre.appel.unhold() }.verre(d).padding(18.dp, 11.dp)) { Texte("${ServiceAppels.nomAppel(a, autre)} : en attente", style = Style.petit, lignes = 1) }
                Spacer(Modifier.height(if (autre == null) 54.dp else 18.dp))
                if (!clavier) Avatar(nom, photo, 138.dp, Modifier.arrivee(echelle = .6f), vu.conference)
                Texte(nom, Modifier.padding(start = 24.dp, top = 20.dp, end = 24.dp), Style.titre, lignes = 2, align = TextAlign.Center)
                if (vu.num.isNotEmpty() && nom != joliNumero(vu.num)) Texte(joliNumero(vu.num), Modifier.padding(top = 2.dp), couleur = couleurs.doux)
                Texte(if (c == null) "Appel terminé" else etat(vu, maintenant), Modifier.padding(top = 6.dp), Style.nom, couleurs.doux)
                Spacer(Modifier.weight(1f))
                when {
                    c == null -> Unit
                    vu.etat == Call.STATE_SELECT_PHONE_ACCOUNT -> Cartes(a, vu, d)
                    vu.sonne -> {
                        if (vu.num.isNotEmpty()) Row(Modifier.touche { reponses = true }.verre(d).padding(20.dp, 13.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Icone(Icones.Bulle, null, taille = 19.dp); Texte("Répondre par message", style = Style.petit) }
                        Row(Modifier.fillMaxWidth().padding(top = 34.dp), Arrangement.SpaceEvenly) {
                            Gros(Icones.Raccrocher, "Refuser", couleurs.rouge) { Appels.raccrocher() }
                            Gros(Icones.Appeler, "Répondre", couleurs.vert) { Appels.repondre() }
                        }
                    }
                    else -> {
                        if (clavier) {
                            val sons = remember { Sons(a) }
                            DisposableEffect(Unit) { onDispose { sons.fermer() } }
                            Touches(Color(0x26FFFFFF), couleurs.texte, couleurs.doux) { t -> sons.jouer(t); vu.appel.playDtmfTone(t); vu.appel.stopDtmfTone() }
                        } else Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                                Commande(d, if (son?.isMuted == true) Icones.MicroCoupe else Icones.Micro, "Micro", son?.isMuted == true) { Appels.micro(son?.isMuted != true) }
                                Commande(d, Icones.Clavier, "Clavier", false) { clavier = true }
                                Commande(d, if (route == CallAudioState.ROUTE_BLUETOOTH) Icones.Bluetooth else Icones.HautParleur, if (route == CallAudioState.ROUTE_BLUETOOTH) "Bluetooth" else "Haut-parleur", route != CallAudioState.ROUTE_EARPIECE && route != CallAudioState.ROUTE_WIRED_HEADSET) {
                                    if ((son?.supportedRouteMask ?: 0) and CallAudioState.ROUTE_BLUETOOTH != 0) sorties = true
                                    else Appels.sortie(if (route == CallAudioState.ROUTE_SPEAKER) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                                if (autre != null) Commande(d, Icones.Permuter, "Permuter", false) { if (vu.actif) vu.appel.hold(); autre.appel.unhold() }
                                else Commande(d, if (vu.pause) Icones.Reprendre else Icones.Pause, if (vu.pause) "Reprendre" else "Pause", vu.pause, vu.pausable) { if (vu.pause) vu.appel.unhold() else vu.appel.hold() }
                                Commande(d, Icones.Plus, "Ajouter", false, autre == null) { a.startActivity(TelephoneActivity.clavier(a)) }
                                Commande(d, Icones.Fusion, "Fusionner", false, vu.fusionnable) {
                                    val x = vu.appel.conferenceableCalls.firstOrNull()
                                    if (x != null) vu.appel.conference(x) else vu.appel.mergeConference()
                                }
                            }
                        }
                        Row(Modifier.padding(top = 34.dp), Arrangement.spacedBy(26.dp), Alignment.CenterVertically) {
                            Spacer(Modifier.size(78.dp))
                            Gros(Icones.Raccrocher, null, couleurs.rouge) { Appels.raccrocher() }
                            Box(Modifier.size(78.dp), Alignment.Center) { if (clavier) Texte("Masquer", Modifier.touche { clavier = false }.padding(10.dp), Style.petit) }
                        }
                    }
                }
            }
            Feuille(d, sorties, { sorties = false }) {
                val m = son?.supportedRouteMask ?: 0
                for ((r, i, n) in listOf(Triple(CallAudioState.ROUTE_BLUETOOTH, Icones.Bluetooth, "Bluetooth"), Triple(CallAudioState.ROUTE_SPEAKER, Icones.HautParleur, "Haut-parleur"), Triple(CallAudioState.ROUTE_WIRED_HEADSET, Icones.Micro, "Casque"), Triple(CallAudioState.ROUTE_EARPIECE, Icones.Appeler, "Téléphone")))
                    if (m and r != 0) Choix(i, n, couleur = if (route == r) couleurs.lien else couleurs.texte) { sorties = false; Appels.sortie(r) }
            }
            Feuille(d, reponses, { reponses = false }) {
                for (t in listOf("Je te rappelle.", "Je ne peux pas répondre, écris-moi.", "J'arrive.")) Choix(Icones.Bulle, t) { reponses = false; vu.appel.reject(true, t) }
            }
        }) {
            // Un fond aux couleurs de la personne : c'est lui que le verre des boutons déforme.
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.verticalGradient(listOf(lerp(vif, Color.Black, .5f), lerp(vif, Color(0xFF06070A), .86f))))
                for ((x, y, r) in listOf(Triple(.12f, .2f, .5f), Triple(.95f, .52f, .62f), Triple(.18f, .86f, .55f))) {
                    val o = Offset(size.width * x, size.height * y)
                    drawCircle(Brush.radialGradient(listOf(vif.copy(alpha = .5f), vif.copy(alpha = 0f)), o, size.width * r), size.width * r, o)
                }
            }
        }
    }
}

@Composable
private fun Gros(icone: ImageVector, nom: String?, couleur: Color, clic: () -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.arrivee(y = 120.dp).touche(enfonce = 1.12f, clic = clic).size(78.dp).background(couleur, CircleShape), Alignment.Center) { Icone(icone, nom ?: "Raccrocher", couleur = Color.White, taille = 32.dp) }
    if (nom != null) Texte(nom, Modifier.padding(top = 10.dp), Style.petit)
}

@Composable
private fun Commande(d: Decor, icone: ImageVector, nom: String, allume: Boolean, actif: Boolean = true, clic: () -> Unit) = Column(Modifier.width(78.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.arrivee(echelle = .5f).touche(actif, 1.12f, clic = clic).size(72.dp).verre(d, teinte = if (allume) Color.White else Color(0x2EFFFFFF)), Alignment.Center) {
        Icone(icone, nom, couleur = if (allume) Color(0xFF12151B) else if (actif) Color.White else Color(0x59FFFFFF), taille = 28.dp)
    }
    Texte(nom, Modifier.padding(top = 8.dp), Style.mini, if (actif) couleurs.texte else couleurs.doux, 1, TextAlign.Center)
}

/** Deux cartes SIM et aucune choisie d'avance : Android attend la réponse. */
@Composable
private fun Cartes(a: AppelActivity, c: AppelEnCours, d: Decor) {
    val tm = a.getSystemService(TelecomManager::class.java)
    val l = remember(c) {
        val x = c.appel.details.intentExtras ?: c.appel.details.extras
        x?.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS) ?: arrayListOf()
    }
    Column(Modifier.padding(horizontal = 24.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        for (h in l) Box(Modifier.touche { Appels.choisirCarte(c, h) }.fillMaxWidth().height(58.dp).verre(d), Alignment.Center) { Texte(tm.getPhoneAccount(h)?.label?.toString() ?: "Carte SIM", style = Style.nom) }
        BoutonPlein("Annuler", Modifier.fillMaxWidth(), couleurs.rouge) { Appels.raccrocher() }
    }
}
