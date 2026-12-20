package party.orlyk.outages.ui.components

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import party.orlyk.outages.ui.theme.LocalColors

private val FocusRingWidth = 1.5.dp

/**
 * Draws a 1.5 dp ink outline around [shape] while a control has focus (from a keyboard, D-pad or Switch Access),
 * matching [InsetField]'s focus ring and drawing nothing at rest or on touch press. [outset] pushes the ring away
 * from the control's edge, keeping it distinct on opposite-tone keys.
 */
data class FocusRingIndication(
    val shape: Shape,
    val outset: Dp = 0.dp,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = FocusRingNode(interactionSource, shape, outset)
}

private class FocusRingNode(
    private val interactionSource: InteractionSource,
    private val shape: Shape,
    private val outset: Dp,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {
    private var focused = false

    override fun onAttach() {
        coroutineScope.launch {
            var count = 0
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> count++
                    is FocusInteraction.Unfocus -> count--
                }
                val nowFocused = count > 0
                if (focused != nowFocused) {
                    focused = nowFocused
                    invalidateDraw()
                }
            }
        }
    }

    override fun onDetach() {
        focused = false
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (focused) {
            val stroke = FocusRingWidth.toPx()
            val gap = outset.toPx()
            val expand = gap * 2f + stroke
            val offset = -(gap + stroke / 2f)
            val outline = shape.createOutline(Size(size.width + expand, size.height + expand), layoutDirection, this)
            val color = currentValueOf(LocalColors).ink
            translate(left = offset, top = offset) {
                drawOutline(outline, color = color, style = Stroke(stroke))
            }
        }
    }
}
