package fr.echosystem.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import fr.echosystem.Medias
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val lecteurs = Dispatchers.IO.limitedParallelism(4)

/** L'image demandée, dès qu'elle est lue. Celles déjà vues s'affichent dès la première image. */
@Composable
fun image(id: String?, cote: Int): ImageBitmap? {
    if (id == null) return null
    val ctx = LocalContext.current.applicationContext
    var b by remember(id, cote) { mutableStateOf(Medias.enMemoire(id, cote)?.asImageBitmap()) }
    LaunchedEffect(id, cote) { if (b == null) b = withContext(lecteurs) { Medias.lire(ctx, id, cote)?.asImageBitmap() } }
    return b
}

/** La photo, sinon la première lettre du prénom dans sa couleur. [vol] : son nom si elle peut s'envoler vers la page suivante. */
@Composable
fun Avatar(nom: String, photo: String?, taille: Dp, modifier: Modifier = Modifier, groupe: Boolean = false, vol: Any? = null, nuit: Boolean = couleurs.nuit) {
    val cote = with(LocalDensity.current) { taille.roundToPx() }
    val i = image(photo, cote)
    val (disque, lettre) = teintes(nom, nuit)
    Box(modifier.then(if (vol == null) Modifier else Modifier.envolable(vol)).size(taille).clip(CircleShape).background(disque), Alignment.Center) {
        val l = if (groupe) null else initiale(nom)
        when {
            i != null -> Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            l != null -> Texte(l, style = Style.nom, couleur = lettre, graisse = FontWeight.SemiBold, taille = with(LocalDensity.current) { (taille * .43f).toSp() })
            else -> Icone(if (groupe) Icones.Gens else Icones.Personne, null, couleur = lettre, taille = taille * .5f)
        }
    }
}
