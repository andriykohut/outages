package party.orlyk.outages.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import party.orlyk.outages.ui.theme.Glyph
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.Relief
import party.orlyk.outages.ui.theme.relief

private val TabFocus = FocusRingIndication(CircleShape)

/**
 * A choice of one of a few [options], side by side in a shallow track. The option at index
 * [selected] is a raised key with a tick and bold text, so it reads without colour. Each tab is
 * as wide as its label needs. In a wider track the tabs share the spare width equally; in a
 * narrower one they shrink in proportion and cut their labels with an ellipsis.
 */
@Composable
fun SegmentedTabs(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        content = {
            options.forEachIndexed { index, option ->
                Tab(option, selected = index == selected, onClick = { onSelect(index) })
            }
        },
        modifier = modifier.relief(Relief.PressedS, CircleShape).padding(4.dp).selectableGroup(),
    ) { tabs, constraints ->
        val height = tabs.maxOfOrNull { it.minIntrinsicHeight(constraints.maxWidth) } ?: 0
        val natural = tabs.map { it.maxIntrinsicWidth(height) }
        val needed = natural.sum()
        val width = needed.coerceIn(constraints.minWidth, constraints.maxWidth)
        val widths =
            when {
                tabs.isEmpty() -> natural
                width >= needed -> natural.map { it + (width - needed) / tabs.size }
                else -> natural.map { it * width / needed }
            }
        val placeables = tabs.mapIndexed { index, tab -> tab.measure(Constraints.fixed(widths[index], height)) }
        layout(width, height) {
            var x = 0
            for (placeable in placeables) {
                placeable.placeRelative(x, 0)
                x += placeable.width
            }
        }
    }
}

@Composable
private fun Tab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = OutagesTheme.colors
    Row(
        Modifier
            .then(if (selected) Modifier.relief(Relief.RaisedS, CircleShape) else Modifier)
            .selectable(selected, interactionSource = null, indication = TabFocus, role = Role.Tab, onClick = onClick)
            .height(34.dp)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) Glyph(OutagesIcons.Tick, colors.ink, Modifier.size(14.dp))
        BasicText(
            text,
            style = OutagesTheme.type.body.copy(fontSize = 13.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = { if (selected) colors.ink else colors.ink2 },
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
        )
    }
}
