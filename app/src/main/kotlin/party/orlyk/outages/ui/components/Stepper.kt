package party.orlyk.outages.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme

/**
 * A value between a minus key and a plus key. The caller owns the value: it formats [value],
 * applies the steps, and turns a key off with [canDecrease] or [canIncrease] at the end of the
 * range. [decreaseLabel] and [increaseLabel] are what a screen reader says for the keys, and it
 * says the new [value] after a step.
 */
@Composable
fun Stepper(
    value: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    canDecrease: Boolean,
    canIncrease: Boolean,
    decreaseLabel: String,
    increaseLabel: String,
    modifier: Modifier = Modifier,
) {
    val colors = OutagesTheme.colors
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundKey(OutagesIcons.Minus, decreaseLabel, onDecrease, size = 34.dp, glyphSize = 15.dp, enabled = canDecrease)
        BasicText(
            value,
            Modifier.widthIn(min = 54.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = OutagesTheme.type.until.copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
            color = { colors.ink },
        )
        RoundKey(OutagesIcons.Plus, increaseLabel, onIncrease, size = 34.dp, glyphSize = 15.dp, enabled = canIncrease)
    }
}
