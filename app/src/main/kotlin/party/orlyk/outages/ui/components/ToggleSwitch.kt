package party.orlyk.outages.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.pressed
import party.orlyk.outages.ui.theme.raised

/**
 * An on/off switch that reads without colour: the thumb's side, an I mark on the vacated side
 * when on and an O mark when off. The lamp in the thumb only reinforces it. On its own, a
 * screen reader hears a switch and its state. Inside a node that merges its descendants, such
 * as a [Line] with the switch in its trailing slot, the switch has no node of its own: its
 * state and its toggle action become that node's.
 */
@Composable
fun ToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OutagesTheme.colors
    val thumbStart by animateDpAsState(if (checked) 29.dp else 3.dp, label = "thumb")
    Box(
        modifier
            .size(width = 56.dp, height = 30.dp)
            .pressed(CircleShape, offset = 2.dp, blur = 5.dp)
            .drawBehind {
                if (checked) {
                    drawRoundRect(
                        colors.ink,
                        topLeft = Offset(14.dp.toPx(), 9.dp.toPx()),
                        size = Size(2.dp.toPx(), 12.dp.toPx()),
                        cornerRadius = CornerRadius(1.dp.toPx()),
                    )
                } else {
                    val stroke = 1.5.dp.toPx()
                    drawCircle(
                        colors.ink2,
                        radius = 5.dp.toPx() - stroke / 2,
                        center = Offset(41.dp.toPx(), 15.dp.toPx()),
                        style = Stroke(stroke),
                    )
                }
            }.clearAndSetSemantics {
                // These stand in for the semantics toggleable sets, which no parent can merge: a
                // Line folds the switch into its row, so a screen reader hears the row's title with it.
                role = Role.Switch
                toggleableState = ToggleableState(checked)
                onClick {
                    onCheckedChange(!checked)
                    true
                }
            }.toggleable(checked, interactionSource = null, indication = null, onValueChange = onCheckedChange),
    ) {
        Box(
            Modifier
                .offset { IntOffset(thumbStart.roundToPx(), 3.dp.roundToPx()) }
                .size(24.dp)
                .raised(CircleShape, offset = 3.dp, blur = 6.dp, hiOffset = 2.dp, hiBlur = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Lamp(size = 8.dp, glow = 6.dp)
        }
    }
}
