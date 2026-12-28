package fr.echosystem.ui

import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Au bout d'une liste, elle suit encore un peu le doigt puis revient en rebondissant. */
object Rebonds : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = Rebond()
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 1
}

private val RETOUR = spring(.7f, 170f, Offset(.5f, .5f))

private class Rebond : OverscrollEffect {
    private var ecart by mutableStateOf(Offset.Zero)
    private var ressort: Job? = null

    override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
        if (source != NestedScrollSource.UserInput) return performScroll(delta)
        ressort?.cancel()
        // le doigt ramène d'abord la liste à sa place, puis la fait défiler
        val rendu = Offset(rendre(ecart.x, delta.x), rendre(ecart.y, delta.y))
        val pris = performScroll(delta - rendu)
        val trop = delta - rendu - pris
        ecart += rendu + trop * (.5f * (1f - ecart.getDistance() / 700f)).coerceAtLeast(.06f)
        return delta
    }

    /** La part du geste [d] qui rapproche [e] de zéro. */
    private fun rendre(e: Float, d: Float) = if (e * d >= 0f) 0f else if (abs(d) < abs(e)) d else -e

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        val reste = velocity - performFling(if (ecart == Offset.Zero) velocity else Velocity.Zero)
        val elan = Offset((reste.x * .3f).coerceIn(-2600f, 2600f), (reste.y * .3f).coerceIn(-2600f, 2600f))
        coroutineScope { ressort = launch { animate(Offset.VectorConverter, ecart, Offset.Zero, elan, RETOUR) { v, _ -> ecart = v } } }
    }

    override val isInProgress get() = ecart != Offset.Zero

    override val node: DelegatableNode = object : Modifier.Node(), LayoutModifierNode {
        override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
            val p = measurable.measure(constraints)
            return layout(p.width, p.height) { p.placeWithLayer(0, 0) { translationX = ecart.x; translationY = ecart.y } }
        }
    }
}
