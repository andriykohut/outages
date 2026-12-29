package party.orlyk.outages.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import party.orlyk.outages.ui.theme.OutagesTheme

/**
 * A number of hours without power as the day bar's capsule, over [share] of an engraved hairline: 1 is the whole width,
 * and at 0 there is only the hairline. The bar fills the width it is given, is 10 dp high and says nothing to a screen reader.
 */
@Composable
fun StatBar(
    share: Float,
    modifier: Modifier = Modifier,
) {
    val colors = OutagesTheme.colors
    val density = LocalDensity.current
    val shade = remember(density) { density.capsuleShade() }
    Canvas(modifier.fillMaxWidth().height(10.dp)) {
        val line = 1.dp.toPx()
        drawRect(colors.hair, Offset(0f, 4 * line), Size(size.width, line))
        drawRect(colors.hairLip, Offset(0f, 5 * line), Size(size.width, line))
        // A capsule narrower than it is high would lose its round ends.
        if (share > 0f) drawWell(colors, left = 0f, Size((size.width * share).coerceAtLeast(size.height), size.height), shade)
    }
}
