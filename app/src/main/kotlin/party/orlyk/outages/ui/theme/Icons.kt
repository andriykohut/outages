package party.orlyk.outages.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Direction A's glyphs: thin round-capped lines on a 24 dp grid, apart from the solid [Bolt] and
 * the narrow [Chevron]. They are drawn in black and take their colour from [Glyph].
 */
object OutagesIcons {
    val Back = stroked("M15 5l-7 7 7 7")

    /** A pair of sliders. The mockups have no settings glyph; this one is drawn in their line. */
    val Settings =
        stroked(
            "M4 8h8.5M17.5 8H20M4 16h2.5M11.5 16H20 " +
                "M17.5 8a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0z " +
                "M11.5 16a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0z",
        )
    val Plus = stroked("M12 5v14M5 12h14")

    /** The same cross as [Plus], named for "add a place". */
    val Add = Plus
    val Minus = stroked("M5 12h14")
    val Edit = stroked("M4 20l1-4.5L15.5 5a2.1 2.1 0 0 1 3 3L8 18.5 4 20zM13.5 7l3 3")

    /** Heavier than the other glyphs, because it is always drawn small. */
    val Tick = stroked("M5 12.5l4.5 4.5L19 7.5", strokeWidth = 2.4f)
    val Trash = stroked("M5 7h14M10 7V5h4v2M7 7l1 12h8l1-12M10.5 10.5v5M13.5 10.5v5")

    /** An arrow to the top right: the row or link leaves the app. */
    val External = stroked("M8 16l8-8M9.5 8H16v6.5")

    /** A triangle with an exclamation mark: what stands beside it may not hold. */
    val Caution = stroked("M12 4.5l8.5 14.5h-17zM12 10v4.5M12 17.1v.2")

    /** Points right on an 8 × 14 dp grid: the row opens another screen. */
    val Chevron = stroked("M1 1l6 6-6 6", strokeWidth = 2f, width = 8f, height = 14f)

    /** Two columns of dots on an 8 × 20 dp grid: what holds them can be dragged. */
    val Grip = stroked("M1.5 4v.01M6.5 4v.01M1.5 10v.01M6.5 10v.01M1.5 16v.01M6.5 16v.01", strokeWidth = 2.6f, width = 8f, height = 20f)

    /** Solid, on a 14 × 20 dp grid: power, in widgets and notifications. */
    val Bolt =
        ImageVector
            .Builder(defaultWidth = 14.dp, defaultHeight = 20.dp, viewportWidth = 14f, viewportHeight = 20f)
            .addPath(addPathNodes("M8.5 0 0 11.5h5L3.5 20 14 7.5H8.2z"), fill = SolidColor(Color.Black))
            .build()
}

/**
 * Draws [icon] in [tint] at its own size unless [modifier] sets one. It has no description: the
 * control that holds it carries the meaning.
 */
@Composable
fun Glyph(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Image(icon, contentDescription = null, modifier = modifier, colorFilter = ColorFilter.tint(tint))
}

private fun stroked(
    path: String,
    strokeWidth: Float = 1.8f,
    width: Float = 24f,
    height: Float = 24f,
): ImageVector =
    ImageVector
        .Builder(defaultWidth = width.dp, defaultHeight = height.dp, viewportWidth = width, viewportHeight = height)
        .addPath(
            addPathNodes(path),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
