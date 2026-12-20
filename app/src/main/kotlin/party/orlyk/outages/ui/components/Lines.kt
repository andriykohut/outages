package party.orlyk.outages.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import party.orlyk.outages.ui.theme.Glyph
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.Relief
import party.orlyk.outages.ui.theme.relief

private val LineCardShape = RoundedCornerShape(24.dp)
private val LineFocus = FocusRingIndication(RoundedCornerShape(12.dp))
private val InsetRowShape = RoundedCornerShape(22.dp)
private val InsetRowFocus = FocusRingIndication(InsetRowShape)

/**
 * A raised card of rows, usually [Line]s. Every row after the first gets an engraved groove
 * along its top edge, whatever the row is.
 */
@Composable
fun LineCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = OutagesTheme.colors
    val rows = remember { RowTops() }
    Column(
        modifier
            .relief(Relief.RaisedL, LineCardShape)
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .drawBehind {
                val line = Size(size.width, 1.dp.toPx())
                for (top in rows.tops.drop(1)) {
                    drawRect(colors.groove, Offset(0f, top.toFloat()), line)
                    drawRect(colors.grooveLip, Offset(0f, top + line.height), line)
                }
            },
        verticalArrangement = rows,
        content = content,
    )
}

/**
 * Stacks a column's children from the top and keeps where each one starts.
 *
 * [tops] is a plain field: layout runs before the draw pass that reads it, and rows that move or
 * resize already make the card redraw, so there is nothing for snapshot state to invalidate.
 */
private class RowTops : Arrangement.Vertical {
    var tops: List<Int> = emptyList()
        private set

    override fun Density.arrange(
        totalSize: Int,
        sizes: IntArray,
        outPositions: IntArray,
    ) {
        var y = 0
        sizes.forEachIndexed { index, size ->
            outPositions[index] = y
            y += size
        }
        tops = outPositions.toList()
    }
}

/**
 * A row of a [LineCard]: [title] with an optional [description] under it, and an optional
 * control or glyph in [trailing]. With [label] the row shows a named value instead: the small
 * [label] above and [title] as the value. With [onClick] the whole row is one button.
 *
 * A control in [trailing] is a stop of its own for a screen reader, read without the row's
 * text. A row that is a switch is a [SwitchLine].
 */
@Composable
fun Line(
    title: String,
    description: String? = null,
    label: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val press =
        if (onClick != null) {
            Modifier.clickable(interactionSource = null, indication = LineFocus, role = Role.Button, onClick = onClick)
        } else {
            Modifier
        }
    LineRow(press, title, description, label, trailing)
}

/**
 * A [Line] that is a switch: [title], an optional [description] and a [ToggleSwitch] showing
 * [checked]. A tap anywhere on the row calls [onCheckedChange] with the opposite of [checked].
 * To a screen reader the row is one toggle, read with its text and its state; the drawn switch
 * is no stop of its own.
 */
@Composable
fun SwitchLine(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    LineRow(
        modifier.toggleable(checked, interactionSource = null, indication = LineFocus, role = Role.Switch, onValueChange = onCheckedChange),
        title,
        description,
        label = null,
    ) {
        ToggleSwitch(checked, onCheckedChange = null)
    }
}

/** The layout that [Line] and [SwitchLine] share: at least 58 dp tall, its 10 dp of padding above and below included. */
@Composable
private fun LineRow(
    modifier: Modifier,
    title: String,
    description: String?,
    label: String?,
    trailing: @Composable (() -> Unit)?,
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    Row(
        modifier.heightIn(min = 58.dp).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            if (label != null) {
                BasicText(label, style = type.caption, color = { colors.ink2 })
                BasicText(title, Modifier.padding(top = 1.dp), style = type.bodyStrong.copy(fontSize = 15.sp), color = { colors.ink })
            } else {
                BasicText(title, style = type.bodyStrong, color = { colors.ink })
            }
            if (description != null) {
                BasicText(description, Modifier.padding(top = 2.dp), style = type.caption.copy(fontSize = 12.sp), color = { colors.ink2 })
            }
        }
        trailing?.invoke()
    }
}

/**
 * A row set into the surface that opens another screen: [title], an optional [description] and a chevron. A row that
 * is [external] leaves the app, such as for a screen of Android's settings, and shows an arrow that points out
 * instead of the chevron.
 */
@Composable
fun InsetRow(
    title: String,
    description: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    external: Boolean = false,
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    Row(
        modifier
            .relief(Relief.PressedM, InsetRowShape)
            .clickable(interactionSource = null, indication = InsetRowFocus, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(title, style = type.bodyStrong.copy(fontWeight = FontWeight.SemiBold), color = { colors.ink })
            if (description != null) {
                BasicText(description, Modifier.padding(top = 2.dp), style = type.caption.copy(fontSize = 12.5.sp), color = { colors.ink2 })
            }
        }
        if (external) Glyph(OutagesIcons.External, colors.ink2, Modifier.size(18.dp)) else Glyph(OutagesIcons.Chevron, colors.ink2)
    }
}
