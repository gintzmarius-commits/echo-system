@file:OptIn(ExperimentalTextApi::class)

package fr.echosystem.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import fr.echosystem.R
import kotlin.math.ceil

@Immutable
data class Couleurs(
    val nuit: Boolean, val fond: Color, val texte: Color, val doux: Color, val carte: Color, val appui: Color, val trait: Color,
    /** Boutons pleins et bulles envoyées, sous du texte blanc. */
    val accent: Color,
    /** Le même bleu quand c'est lui qui est écrit sur le fond. */
    val lien: Color,
    val vert: Color, val rouge: Color,
    /** Le verre d'un bouton, celui d'un champ où on lit du texte, et celui d'une carte. */
    val verre: Color, val verreChamp: Color, val verreCarte: Color, val reflet: Color, val ombre: Color,
)

private val JOUR = Couleurs(
    nuit = false, fond = Color.White, texte = Color(0xFF12151B), doux = Color(0xFF626A79), carte = Color(0xFFF1F3F7), appui = Color(0xFFE7EAF0), trait = Color(0xFFE4E7ED),
    accent = Color(0xFF0B63E5), lien = Color(0xFF0B5BD3), vert = Color(0xFF0E9F4B), rouge = Color(0xFFDE2F2A),
    verre = Color(0x3DFFFFFF), verreChamp = Color(0x8CFFFFFF), verreCarte = Color(0x57FFFFFF), reflet = Color(0xF2FFFFFF), ombre = Color(0xFF1B2A44),
)
private val NUIT = Couleurs(
    nuit = true, fond = Color(0xFF0B0D11), texte = Color(0xFFF1F3F7), doux = Color(0xFF9BA3B2), carte = Color(0xFF1A1D24), appui = Color(0xFF242832), trait = Color(0xFF262A33),
    accent = Color(0xFF2468E4), lien = Color(0xFF7FB2FF), vert = Color(0xFF16A853), rouge = Color(0xFFE5443E),
    verre = Color(0x57232832), verreChamp = Color(0x8C232832), verreCarte = Color(0x66262B36), reflet = Color(0x66FFFFFF), ombre = Color.Black,
)

private val LocalCouleurs = staticCompositionLocalOf { JOUR }
val couleurs: Couleurs @Composable @ReadOnlyComposable get() = LocalCouleurs.current

private fun figtree(w: FontWeight) = Font(R.font.figtree, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
private val Figtree = FontFamily(figtree(FontWeight.Normal), figtree(FontWeight.Medium), figtree(FontWeight.SemiBold), figtree(FontWeight.Bold))

object Style {
    val titre = TextStyle(fontFamily = Figtree, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.025).em, lineHeight = 40.sp)
    val page = TextStyle(fontFamily = Figtree, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.015).em, lineHeight = 28.sp)
    val nom = TextStyle(fontFamily = Figtree, fontSize = 17.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.005).em, lineHeight = 22.sp)
    val corps = TextStyle(fontFamily = Figtree, fontSize = 16.5.sp, lineHeight = 22.5.sp)
    val petit = TextStyle(fontFamily = Figtree, fontSize = 14.5.sp, lineHeight = 19.sp)
    val mini = TextStyle(fontFamily = Figtree, fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
}

/** Le bleu de l'appli, quelle que soit la couleur de la conversation. */
@Composable
fun accentDorigine() = if (couleurs.nuit) NUIT.accent else JOUR.accent

/** L'appli dans la couleur [rang] d'une conversation (0 : la sienne). [motif] : un fond est dessiné derrière les bulles reçues, qui deviennent blanches. */
@Composable
fun Teinte(rang: Int, motif: Boolean, nuit: Boolean = couleurs.nuit, contenu: @Composable () -> Unit) {
    val c = if (nuit) NUIT else JOUR
    val (pale, vive) = TEINTES.getOrElse(rang) { TEINTES[0] }
    val vise = if (rang == 0) c else c.copy(accent = vive, lien = if (c.nuit) pale else vive, carte = lerp(c.carte, vive, if (c.nuit) .12f else .07f))
    val accent by animateColorAsState(vise.accent, spring(1f, 300f), label = "accent")
    val carte by animateColorAsState(if (motif && !c.nuit) Color.White else vise.carte, spring(1f, 300f), label = "carte")
    CompositionLocalProvider(LocalCouleurs provides vise.copy(accent = accent, carte = carte), content = contenu)
}

@Composable
fun Theme(nuit: Boolean = isSystemInDarkTheme(), contenu: @Composable () -> Unit) =
    CompositionLocalProvider(LocalCouleurs provides if (nuit) NUIT else JOUR, content = contenu)

@Composable
fun Texte(
    texte: String, modifier: Modifier = Modifier, style: TextStyle = Style.corps, couleur: Color = couleurs.texte,
    lignes: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified, graisse: FontWeight? = null, taille: TextUnit = TextUnit.Unspecified,
) = BasicText(texte, modifier, style.merge(color = couleur, textAlign = align, fontWeight = graisse, fontSize = taille), maxLines = lignes, overflow = TextOverflow.Ellipsis)

/** Un texte sur plusieurs lignes qui n'est pas plus large que sa ligne la plus longue : la bulle l'épouse. */
@Composable
fun TexteAjuste(texte: AnnotatedString, modifier: Modifier = Modifier, couleur: Color = couleurs.texte) {
    val rendu = remember { arrayOfNulls<TextLayoutResult>(1) }
    BasicText(texte, modifier.layout { m, c ->
        val p = m.measure(c) // remplit « rendu » au passage
        val t = rendu[0]
        val l = if (t != null && t.lineCount > 1) minOf(p.width, ceil((0 until t.lineCount).maxOf(t::getLineRight)).toInt()) else p.width
        layout(l, p.height) { p.place(0, 0) }
    }, Style.corps.merge(color = couleur), onTextLayout = { rendu[0] = it })
}

// Le disque pâle et la lettre vive de chaque prénom, et les couleurs d'une conversation. Mêmes teintes et même ordre que sur le PC (base.js).
internal val TEINTES = arrayOf(
    Color(0xFFD3E4FF) to Color(0xFF0B57D0), Color(0xFFE9DDFF) to Color(0xFF6E3AD6), Color(0xFFFFD8E8) to Color(0xFFC2185B), Color(0xFFFFDAD5) to Color(0xFFC5281F), Color(0xFFFFDFC2) to Color(0xFFB04A00),
    Color(0xFFFDE9A2) to Color(0xFF835600), Color(0xFFCCEFD3) to Color(0xFF12733A), Color(0xFFC1EEE8) to Color(0xFF00766B), Color(0xFFC8EAFB) to Color(0xFF02709F), Color(0xFFDDE0FF) to Color(0xFF3D4ED1),
)

/** Disque puis lettre. La même personne garde toujours la même couleur. */
fun teintes(nom: String, nuit: Boolean): Pair<Color, Color> {
    val (pale, vif) = TEINTES[(nom.hashCode() and 0x7fffffff) % TEINTES.size]
    return if (nuit) lerp(vif, Color(0xFF0B0D11), .42f) to pale else pale to vif
}

/** Sa couleur en plus franc, pour les courbes du fond de sa fiche et de ses appels. */
fun ambiance(nom: String): Color {
    val tsl = FloatArray(3).also { android.graphics.Color.colorToHSV(teintes(nom, false).second.toArgb(), it) }
    return Color.hsv(tsl[0], .92f, .9f)
}

fun initiale(nom: String): String? = nom.firstOrNull { it.isLetter() }?.takeIf { nom.trimStart().firstOrNull()?.isLetter() == true }?.uppercase()
