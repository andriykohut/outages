package party.orlyk.outages.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import party.orlyk.outages.R
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme

private val AppBarGap = 12.dp

/**
 * The bar at the top of a screen: a back key when [onBack] is given, the [title], then
 * [trailing] in a row that takes the rest of the bar. Trailing content follows the title
 * directly; a `Spacer(Modifier.weight(1f))` sends whatever comes after it to the far end.
 * A title too long for the bar is cut with an ellipsis and never squeezes [trailing].
 */
@Composable
fun AppBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = OutagesTheme.colors
    Layout(
        content = {
            if (onBack != null) RoundIconButton(OutagesIcons.Back, stringResource(R.string.back), onBack)
            BasicText(
                title,
                Modifier.semantics { heading() },
                style = OutagesTheme.type.title,
                color = { colors.ink },
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(AppBarGap),
                verticalAlignment = Alignment.CenterVertically,
                content = trailing,
            )
        },
        modifier = modifier.fillMaxWidth().height(56.dp).padding(start = 2.dp, top = 6.dp, end = 2.dp),
    ) { measurables, constraints ->
        val gap = AppBarGap.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val trailingRow = measurables.last()
        val titleText = measurables[measurables.lastIndex - 1]

        val back = measurables.getOrNull(measurables.lastIndex - 2)?.measure(loose)
        val titleStart = if (back != null) back.width + gap else 0
        // The row's widest intrinsic width is what its content needs with every weighted spacer collapsed.
        val reserved = trailingRow.maxIntrinsicWidth(constraints.maxHeight).let { if (it > 0) it + gap else 0 }
        val titleLine = titleText.measure(loose.copy(maxWidth = (constraints.maxWidth - titleStart - reserved).coerceAtLeast(0)))
        val trailingStart = titleStart + titleLine.width + gap
        val trailingLine =
            trailingRow.measure(
                Constraints.fixedWidth((constraints.maxWidth - trailingStart).coerceAtLeast(0)).copy(maxHeight = constraints.maxHeight),
            )

        layout(constraints.maxWidth, constraints.maxHeight) {
            back?.placeRelative(0, (constraints.maxHeight - back.height) / 2)
            titleLine.placeRelative(titleStart, (constraints.maxHeight - titleLine.height) / 2)
            trailingLine.placeRelative(trailingStart, (constraints.maxHeight - trailingLine.height) / 2)
        }
    }
}
