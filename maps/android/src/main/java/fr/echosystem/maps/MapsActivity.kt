package fr.echosystem.maps

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import fr.echosystem.ui.Fluidite
import fr.echosystem.ui.Pages
import fr.echosystem.ui.Pile
import fr.echosystem.ui.Socle

val LocalActivite = staticCompositionLocalOf<MapsActivity> { error("hors d'une activité") }

class MapsActivity : Socle() {
    /** Le lieu que le PC, un contact ou une autre appli veut montrer. */
    var demande by mutableStateOf<Plan.Demande?>(null)

    @Composable override fun Ecrans() = CompositionLocalProvider(LocalActivite provides this) { Pages(remember { Pile(Unit) }) { AccueilMaps() } }

    override fun onCreate(b: Bundle?) {
        Fluidite.allege = !BuildConfig.ESSAI
        super.onCreate(b)
        if (b == null) recevoir(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        recevoir(i)
    }

    private fun recevoir(i: Intent) { i.data?.takeIf { it.scheme == "geo" }?.let { demande = Plan.geo("$it") } }
}
