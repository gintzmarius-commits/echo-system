package fr.echosystem.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/**
 * Ce qui s'envole d'une page à l'autre : la photo d'une ligne s'ouvre en en-tête de conversation, le bouton du crayon en champ « À ».
 * Au retour, la pièce se referme et reprend sa place. [ancre] : dans la pièce, le rond qui correspond à ce qu'on a touché.
 */
@Stable
class Vol(private val e: Entree<*>?, private val pile: Pile<*>, private val ancre: Density.(Size) -> Rect) {
    private var repos: Rect? by mutableStateOf(null)
    private fun depart() = e?.let(pile::depart)

    fun modifier(): Modifier = if (e == null) Modifier else Modifier
        .onGloballyPositioned { n -> repos = e.coin?.localBoundingBoxOf(n, false); if (repos != null) e.enVol = true }
        .graphicsLayer {
            val v = e.place
            if (v == 0f) return@graphicsLayer
            val r = repos
            val de = depart()
            if (r == null) alpha = 0f
            else if (de == null) {
                // rien d'où partir : elle descend du haut
                translationX = -v * e.largeur
                translationY = -v * 130.dp.toPx()
            } else {
                val n = ancre(this, size)
                transformOrigin = TransformOrigin(n.center.x / size.width, n.center.y / size.height)
                val z = 1f + (de.width / n.width - 1f) * v
                scaleX = z
                scaleY = z
                translationX = (de.center.x - r.left - n.center.x - e.largeur) * v
                translationY = (de.center.y - r.top - n.center.y) * v
            }
        }

    /** Où en est l'ouverture : 1 encore ronde, 0 grande ouverte. */
    val ferme: Float get() = if (e == null || e.place <= 0f || depart() == null) 0f else e.place.coerceAtMost(1f)

    val cadre: Density.(Size) -> RoundRect = { t ->
        val r = lerp(Rect(Offset.Zero, t), ancre(this, t), ferme)
        RoundRect(r, CornerRadius(r.minDimension / 2))
    }
}

@Composable
fun rememberVol(ancre: Density.(Size) -> Rect): Vol {
    val e = LocalEntree.current
    val pile = LocalActivite.current.pile
    return remember(e) { Vol(e, pile, ancre) }
}

/** Une photo qui peut s'envoler vers la page suivante. Pendant ce temps, sa place reste vide : une seule photo à l'écran. */
@Composable
fun Modifier.envolable(vol: Any): Modifier {
    val pile = LocalActivite.current.pile
    val moi = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(vol) { onDispose { if (pile.photos[vol] === moi[0]) pile.photos.remove(vol) } }
    return onGloballyPositioned { moi[0] = it; pile.photos[vol] = it }.graphicsLayer { alpha = if (pile.entrees.any { it.vol == vol && it.enVol }) 0f else 1f }
}
