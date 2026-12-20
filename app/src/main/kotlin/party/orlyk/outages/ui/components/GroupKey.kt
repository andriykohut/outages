package party.orlyk.outages.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import party.orlyk.outages.ui.theme.Glyph
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.Relief
import party.orlyk.outages.ui.theme.pressed
import party.orlyk.outages.ui.theme.relief

private val GroupKeyShape = RoundedCornerShape(19.dp)
private val GroupKeyFocus = FocusRingIndication(GroupKeyShape)

/**
 * One of the keys that choose an outage group. The chosen key stays pressed in, is set bold and
 * carries a tick, so it reads without colour; a screen reader hears it as the selected option.
 * The keys of one choice belong in a parent with `Modifier.selectableGroup()`.
 */
@Composable
fun GroupKey(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OutagesTheme.colors
    val interactions = remember { MutableInteractionSource() }
    val held by interactions.collectIsPressedAsState()
    Box(
        modifier
            .height(58.dp)
            .then(
                if (selected || held) {
                    Modifier.pressed(GroupKeyShape, offset = 5.dp, blur = 10.dp)
                } else {
                    Modifier.relief(Relief.RaisedM, GroupKeyShape)
                },
            ).selectable(selected, interactions, indication = GroupKeyFocus, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = OutagesTheme.type.until.copy(fontSize = 19.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
            color = { colors.ink },
        )
        if (selected) {
            Glyph(OutagesIcons.Tick, colors.ink, Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 8.dp).size(13.dp))
        }
    }
}
