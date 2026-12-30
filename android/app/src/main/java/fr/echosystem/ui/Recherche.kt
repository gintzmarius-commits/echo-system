package fr.echosystem.ui

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import fr.echosystem.BarreAccueil
import fr.echosystem.PageWeb
import fr.echosystem.RechercheActivity
import fr.echosystem.Reglages
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k

/**
 * La barre de l'écran d'accueil, une fois touchée. Elle part de la place du widget, descend se poser au-dessus du clavier, puis s'ouvre sur les idées.
 * L'écran d'accueil reste derrière : le verre montre le fond d'écran, pas ses icônes, qu'Android ne laisse pas voir.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BarreDescendue(a: RechercheActivity) {
    val papier = remember { a.papier?.asImageBitmap() }
    val nuit = remember { a.papier?.let { BarreAccueil.sombre(it, a.place) } }
    LaunchedEffect(Unit) { // l'heure garde la couleur qu'elle a sur l'écran d'accueil
        WindowCompat.getInsetsController(a.window, a.window.decorView).isAppearanceLightStatusBars =
            Build.VERSION.SDK_INT >= 31 && WallpaperManager.getInstance(a).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.run { colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0 } == true
    }
    Theme(nuit ?: couleurs.nuit) {
        val c = couleurs
        val dp = LocalDensity.current
        val portee = rememberCoroutineScope()
        val clavier = LocalSoftwareKeyboardController.current
        val foyer = remember { FocusRequester() }
        /** 0 : à la place du widget. 1 : au-dessus du clavier. */
        val descend = remember { Animatable(0f) }
        /** Les idées se déplient au-dessus d'elle. */
        val ouvre = remember { Animatable(0f) }
        var part by remember { mutableStateOf(false) }
        var s by remember { mutableStateOf(TextFieldValue()) }
        var l by remember { mutableStateOf(emptyList<Idee>()) }
        val carnet = a.app.carnet
        val permis = remember { BarreAccueil.permis(a) }
        LaunchedEffect(s.text) { l = withContext(Dispatchers.Default) { idees(carnet, carnet.onglets, s.text, Reglages.pc(a)?.nom ?: "ton PC") } }

        // le clavier : on vise tout de suite la hauteur qu'il avait la dernière fois, sans attendre qu'il soit là
        val ime = WindowInsets.imeAnimationTarget.getBottom(dp)
        val bas = WindowInsets.navigationBars.getBottom(dp)
        var vu by remember { mutableStateOf(false) }
        var sans by remember { mutableStateOf(false) }
        val cible = animateFloatAsState((if (ime > bas) ime else if (sans) bas else a.clavier).toFloat(), spring(1f, 600f), label = "clavier")

        fun remonter(fin: () -> Unit = a::finir) {
            if (part) return
            part = true
            clavier?.hide()
            portee.launch {
                launch { ouvre.animateTo(0f, spring(1f, 900f, .002f)) }
                descend.animateTo(0f, spring(.86f, 330f, .0008f))
                fin()
            }
        }
        fun partir(q: String) {
            if (part) return
            part = true
            clavier?.hide()
            a.chercher(q)
        }
        LaunchedEffect(ime > bas) { if (ime > bas) { vu = true } else if (vu) remonter() } // le clavier se referme : elle remonte avec lui
        LaunchedEffect(ime) { if (ime > bas) a.clavier = ime }
        LaunchedEffect(Unit) {
            foyer.requestFocus()
            clavier?.show()
            repeat(2) { withFrameNanos { } } // elle est dessinée par-dessus le widget : il peut disparaître
            BarreAccueil.prendre(a, a.id, a.place)
            launch { descend.animateTo(1f, spring(.7f, 210f, .0005f)) }
            delay(170)
            launch { ouvre.animateTo(1f, spring(.74f, 330f, .0005f)) }
            delay(900)
            if (!vu) sans = true
        }
        BackHandler { remonter() }

        val d = rememberDecor()
        Box(Modifier.fillMaxSize().onGloballyPositioned { d.place = it }.drawBehind { if (FLOU && papier != null) d.calque.record { drawImage(papier) } }.pointerInput(Unit) { detectTapGestures { remonter() } })
        Column(
            Modifier.layout { m, k ->
                val marge = 12.dp.roundToPx()
                val x = m.measure(Constraints(maxOf(0, k.maxWidth - 2 * marge), maxOf(0, k.maxWidth - 2 * marge), 0, maxOf(BarreAccueil.HAUT.dp.roundToPx(), k.maxHeight - cible.value.roundToInt() - 70.dp.roundToPx())))
                layout(k.maxWidth, k.maxHeight) { x.place(marge, lerp(a.place.bottom.toFloat(), k.maxHeight - cible.value - 10.dp.toPx(), descend.value).roundToInt() - x.height) }
            }.verre(if (papier == null) null else d, teinte = androidx.compose.ui.graphics.lerp(c.verreChamp, c.fond.copy(alpha = if (c.nuit) .62f else .6f), ouvre.value.coerceIn(0f, 1f)), flou = 9.dp, ombre = (22 * descend.value.coerceIn(0f, 1f)).dp, cadre = { z ->
                val k = descend.value
                val marge = 12.dp.toPx()
                val h = lerp(a.place.height().toFloat(), BarreAccueil.HAUT.dp.toPx(), k.coerceIn(0f, 1f)) * (1f + (abs(descend.velocity) * .018f).coerceAtMost(.12f)) // elle s'étire un peu en route
                RoundRect(lerp(a.place.left - marge, 0f, k).coerceAtLeast(0f), lerp(z.height - h, 0f, ouvre.value).coerceAtLeast(0f), lerp(a.place.right - marge, z.width, k).coerceAtMost(z.width), z.height, CornerRadius(lerp(28f, 30f, ouvre.value) * density))
            }).pointerInput(Unit) { detectTapGestures { } }.animateContentSize(spring(.8f, 420f)),
        ) {
            Column(Modifier.padding(horizontal = 6.dp).padding(top = 6.dp)) {
                if (FLOU && !permis) Choix(Icones.Goutte, "Voir ton fond d'écran dans le verre", "Android demande ton accord", c.lien) { part = true; a.voirLeFond() }
                Idees(l, ::partir)
            }
            Case(s, foyer, Modifier.graphicsLayer { translationX = (a.place.left - 12.dp.toPx()) * (1f - descend.value) }, { s = it }, ::partir, androidx.compose.ui.graphics.lerp(c.texte, c.doux, ouvre.value.coerceIn(0f, 1f)))
        }
    }
}
