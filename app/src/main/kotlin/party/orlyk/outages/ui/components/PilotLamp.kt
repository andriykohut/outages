package party.orlyk.outages.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.pressed
import party.orlyk.outages.ui.theme.shadow
import kotlin.math.hypot

/** The hot spot of a lit lamp, the shade at its rim and the glow it throws; the same in both themes. */
private val LampHot = Color(0xFFFFE9A6)
private val LampRim = Color(0xFFDE9210)
private val LampGlow = Color(0xD9F6AA28)

/**
 * The pilot lamp next to a place's state: lit while the place has power. Unlit it is an empty
 * ring, so the two states differ in shape as well as in colour. It is decorative; the text
 * beside it says the state.
 */
@Composable
fun PilotLamp(
    lit: Boolean,
    modifier: Modifier = Modifier,
) {
    val ink2 = OutagesTheme.colors.ink2
    Box(modifier.size(24.dp).pressed(CircleShape, offset = 2.dp, blur = 5.dp), contentAlignment = Alignment.Center) {
        if (lit) {
            Lamp(size = 12.dp, glow = 9.dp)
        } else {
            Canvas(Modifier.size(12.dp)) {
                val stroke = 1.5.dp.toPx()
                drawCircle(ink2, radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
            }
        }
    }
}

/** A lit amber lamp of the given [size] that glows as far as a CSS shadow of blur radius [glow]. */
@Composable
internal fun Lamp(
    size: Dp,
    glow: Dp,
    modifier: Modifier = Modifier,
) {
    val lamp = OutagesTheme.colors.lamp
    Canvas(modifier.size(size).dropShadow(CircleShape, shadow(LampGlow, offset = 0.dp, blur = glow))) {
        // The hot spot sits up and to the left, where the light of the whole theme comes from.
        val hot = Offset(this.size.width * 0.35f, this.size.height * 0.3f)
        val reach = hypot(this.size.width - hot.x, this.size.height - hot.y)
        drawCircle(Brush.radialGradient(0f to LampHot, 0.6f to lamp, 1f to LampRim, center = hot, radius = reach))
    }
}
