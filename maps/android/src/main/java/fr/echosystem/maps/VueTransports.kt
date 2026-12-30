package fr.echosystem.maps

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import fr.echosystem.ui.Icone
import fr.echosystem.ui.Icones
import fr.echosystem.ui.Rangee
import fr.echosystem.ui.Style
import fr.echosystem.ui.Texte
import fr.echosystem.ui.arrivee
import fr.echosystem.ui.couleurs
import fr.echosystem.ui.heure
import fr.echosystem.ui.touche
import kotlinx.coroutines.delay

internal val Vehicule.dessin: ImageVector get() = when (this) { Vehicule.BUS -> Icones.Bus; Vehicule.TRAM -> Icones.Tram; Vehicule.METRO, Vehicule.TRAIN -> Icones.Train; Vehicule.BATEAU -> Icones.Bateau }
private fun opaque(rvb: Int) = Color(0xFF000000 or rvb.toLong())
/** La couleur du tracé d'un morceau de voyage, sur la carte. Vide : le violet des trajets. */
internal val Troncon.couleur get() = if (ligne == null) Color(0xFF8C94A6) else ligne.fond?.let(::opaque)

/** Le nom d'une ligne, dans ses couleurs. */
@Composable
private fun Pastille(l: Ligne) = Row(Modifier.background(l.fond?.let(::opaque) ?: couleurs.accent, RoundedCornerShape(9.dp)).padding(horizontal = 7.dp, vertical = 3.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
    Icone(l.vehicule.dessin, l.vehicule.nom, couleur = opaque(l.encre), taille = 14.dp)
    Texte(l.nom, Modifier.widthIn(max = 120.dp), Style.petit, opaque(l.encre), 1, graisse = FontWeight.Bold)
}

/** « À l'heure » en vert, « 4 min de retard » en rouge. Rien si le réseau ne suit pas ses véhicules. */
@Composable
private fun Ponctualite(texte: String) { if (texte.isNotEmpty()) Texte(texte, style = Style.mini, couleur = if (texte == "À l'heure") couleurs.vert else couleurs.rouge, lignes = 1) }

/** Transitous le demande : un lien vers les réseaux dont il réunit les horaires. */
@Composable
private fun Source() {
    val a = LocalActivite.current
    Texte("Horaires : Transitous et ses sources", Modifier.touche { a.lancer(Intent(Intent.ACTION_VIEW, Uri.parse(Transports.SOURCES))) }.padding(horizontal = 12.dp, vertical = 9.dp), Style.mini, couleurs.doux, 1)
}

/** Les prochains départs d'un arrêt, redemandés chaque minute tant qu'on les regarde. */
@Composable
internal fun ColumnScope.Passages(l: Lieu) {
    val a = LocalActivite.current
    var passages by remember { mutableStateOf<Result<List<Passage>>?>(null) }
    var maintenant by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(l) {
        a.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val r = ailleurs { Transports.passages(l) }
                if (r.isSuccess || passages?.isSuccess != true) passages = r // une panne d'un instant n'efface pas ce qu'on lisait
                repeat(4) { maintenant = System.currentTimeMillis(); delay(15_000) }
            }
        }
    }
    val r = passages ?: return Texte("Recherche des prochains départs…", Modifier.padding(12.dp), couleur = couleurs.doux)
    r.onFailure { Texte(it.message ?: "Réessaie.", Modifier.padding(12.dp), couleur = couleurs.doux) }.onSuccess { tous ->
        val prochains = tous.filter { it.heure > maintenant - 30_000 }
        if (prochains.isEmpty()) Texte("Aucun départ prévu ici.", Modifier.padding(12.dp), couleur = couleurs.doux)
        LazyColumn(Modifier.weight(1f, false).heightIn(max = hauteurMax()).arrivee(y = 40.dp)) {
            items(prochains) { p ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
                    Box(Modifier.widthIn(min = 58.dp)) { Pastille(p.ligne) }
                    Column(Modifier.weight(1f)) {
                        Texte(p.vers, style = Style.nom, lignes = 1)
                        if (p.quai.isNotEmpty()) Texte("Voie ${p.quai}", style = Style.mini, couleur = couleurs.doux, lignes = 1)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Texte(if (p.supprime) heure(p.prevu) else Transports.bientot(p.heure, maintenant) ?: heure(p.heure), style = Style.nom, lignes = 1, graisse = FontWeight.Bold)
                        Ponctualite(Transports.ponctualite(p.heure, p.prevu, p.direct, p.supprime))
                    }
                }
            }
        }
        Source()
    }
}

/** Les trajets possibles, du premier départ au dernier. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.ListeVoyages(l: List<Voyage>, choisir: (Voyage) -> Unit, plusTard: (() -> Unit)?) {
    LazyColumn(Modifier.weight(1f, false).heightIn(max = hauteurMax() * .72f).arrivee(y = 50.dp)) {
        items(l) { v ->
            Rangee({ choisir(v) }) {
                Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 11.dp), Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Texte("${heure(v.depart)} à ${heure(v.arrivee)}", Modifier.weight(1f), Style.nom, lignes = 1, graisse = FontWeight.Bold)
                        Texte(Plan.duree((v.arrivee - v.depart) / 1000.0), style = Style.nom, lignes = 1)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        for (t in v.troncons) if (t.ligne != null) Pastille(t.ligne) else if (t.arrivee - t.depart >= 60_000) Row(verticalAlignment = Alignment.CenterVertically) {
                            Icone(Icones.Pied, "À pied", couleur = couleurs.doux, taille = 15.dp)
                            Texte("${(t.arrivee - t.depart) / 60_000} min", Modifier.padding(start = 3.dp), Style.mini, couleurs.doux, 1)
                        }
                    }
                    val t = v.troncons.first { it.ligne != null }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Texte("${heure(t.depart)}, ${t.de}", Modifier.weight(1f, false), Style.petit, couleurs.doux, 1)
                        Ponctualite(Transports.ponctualite(t.depart, t.prevu, t.direct, t.supprime))
                    }
                }
            }
        }
        if (plusTard != null) item { Texte("Partir plus tard", Modifier.touche(clic = plusTard).padding(12.dp), Style.petit, couleurs.lien, 1, graisse = FontWeight.SemiBold) }
    }
    Source()
}

/** Un trajet, étape par étape. Toucher une étape la montre sur la carte. */
@Composable
internal fun ColumnScope.DetailVoyage(v: Voyage, vers: String, retour: () -> Unit, montrer: (List<Point>) -> Unit) {
    Row(Modifier.touche(clic = retour).padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icone(Icones.Retour, "Les autres trajets", couleur = couleurs.lien, taille = 22.dp)
        Texte("${heure(v.depart)} à ${heure(v.arrivee)}", Modifier.padding(start = 6.dp).weight(1f), Style.page, lignes = 1, graisse = FontWeight.Bold)
        Texte(Plan.duree((v.arrivee - v.depart) / 1000.0), style = Style.nom, lignes = 1)
    }
    LazyColumn(Modifier.weight(1f, false).heightIn(max = hauteurMax() * .72f).arrivee(x = 40.dp)) {
        items(v.troncons) { t ->
            val duree = Plan.duree((t.arrivee - t.depart) / 1000.0)
            Rangee({ if (t.trace.size > 1) montrer(t.trace) }) {
                Texte(heure(t.depart), Modifier.align(Alignment.Top).padding(start = 12.dp, top = 11.dp).width(50.dp), Style.petit, couleurs.doux, 1)
                Column(Modifier.weight(1f).padding(end = 12.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(4.dp)) {
                    if (t.ligne == null) {
                        Texte("Marche jusqu'à ${if (t === v.troncons.last()) vers else t.a}", style = Style.nom, lignes = 2)
                        Texte("$duree, ${Plan.distance(t.m)}", style = Style.petit, couleur = couleurs.doux, lignes = 1)
                    } else {
                        Texte(t.de + if (t.quai.isEmpty()) "" else ", voie ${t.quai}", style = Style.nom, lignes = 2)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Pastille(t.ligne)
                            Texte("vers ${t.vers}", Modifier.weight(1f), Style.petit, couleurs.doux, 1)
                        }
                        Ponctualite(Transports.ponctualite(t.depart, t.prevu, t.direct, t.supprime))
                        Texte("Descends à ${t.a} à ${heure(t.arrivee)}. ${t.arrets}\u00A0arrêt${if (t.arrets > 1) "s" else ""}, ${duree.replace(' ', '\u00A0')}.", style = Style.petit)
                    }
                }
            }
        }
    }
    Source()
}
