package party.orlyk.outages.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.shadow.InnerShadowPainter
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.ui.theme.OutagesColors
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.cssBlur
import kotlin.math.roundToInt

private const val MinutesPerDay = 1440f
private const val HoursPerDay = 24
private const val HoursPerLabel = 6

/** The gap between the needle's tip and the time above it, and between the ticks and the hours under them. */
private val TextGap = 4.dp

private val CapsuleShape = RoundedCornerShape(percent = 50)

/** The shade under the top edge of a capsule; black in both themes, as a shadow is. */
private val CapsuleShade = Color(0x8C000000)

/**
 * The measures of the A2 scale, from the top of its capsules down.
 *
 * @property height the scale itself: capsules, hairline and ticks.
 * @property hairline the top of the engraved hairline, which runs through the middle of the capsules.
 * @property ticks the top of the hour ticks.
 * @property hourTick the length of an hour tick; every sixth tick has [sixHourTick].
 * @property capsule the height of an outage capsule.
 * @property needleRise how far the needle stands above the capsules.
 */
internal enum class DayScale(
    val height: Dp,
    val hairline: Dp,
    val ticks: Dp,
    val hourTick: Dp,
    val sixHourTick: Dp,
    val capsule: Dp,
    val needleRise: Dp,
) {
    Full(height = 24.dp, hairline = 5.dp, ticks = 16.dp, hourTick = 4.dp, sixHourTick = 8.dp, capsule = 12.dp, needleRise = 7.dp),

    /** Two thirds of the height, for rows that compare several days or groups. */
    Slim(height = 17.dp, hairline = 3.dp, ticks = 11.dp, hourTick = 3.dp, sixHourTick = 6.dp, capsule = 8.dp, needleRise = 4.dp),
}

/**
 * One day as the A2 scale «Шкала»: the bare surface means power, and each of [ranges] is a dark
 * capsule sunk into an engraved hairline, over a tick per hour with a longer tick every six
 * hours. Each of [possible], the hours in which an outage is only possible, is a hollow slot half as high as a capsule.
 * The bar fills the width it is given and sets its own height.
 *
 * With [nowMinute], a wall-clock minute of the day, a needle marks the present, and [nowLabel]
 * is the time written above it. The bar reserves room above the scale only for what it shows:
 * 7 dp for the needle, 4 dp in a [slim] bar, and a further 15 dp for [nowLabel] at the default
 * font size. Below that a full bar is 24 dp of scale and 15 dp of hour labels, 0 to 24; a [slim]
 * bar is 17 dp of scale and has no hour labels.
 *
 * With [contentDescription] the whole bar is one image for a screen reader; with `null` it is
 * decorative and invisible to one. The bar has no way to show a day whose schedule is unknown:
 * callers show a placeholder instead of a bar for such a day.
 */
@Composable
fun DayBar(
    ranges: List<TimeRange>,
    nowMinute: Int?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    slim: Boolean = false,
    nowLabel: String? = null,
    possible: List<TimeRange> = emptyList(),
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    val density = LocalDensity.current
    val scale = if (slim) DayScale.Slim else DayScale.Full
    val measurer = rememberTextMeasurer()
    val shade = remember(density) { density.capsuleShade() }

    val hourStyle = type.tick.copy(color = colors.ink2)
    val labelStyle = type.tick.copy(color = colors.ink, fontWeight = FontWeight.SemiBold)
    val label = if (nowMinute != null && nowLabel != null) measurer.measure(nowLabel, labelStyle) else null
    // The tick style sets its line as tall as its font, so one line of it is this high at any font scale.
    val textLine = with(density) { type.tick.fontSize.toDp() }
    val rise =
        when {
            nowMinute == null -> 0.dp
            label == null -> scale.needleRise
            else -> scale.needleRise + TextGap + textLine
        }
    val hours = if (slim) 0.dp else TextGap + textLine

    val draw: DrawScope.() -> Unit = {
        translate(top = rise.toPx()) {
            drawDayScale(ranges, nowMinute, colors, scale, shade, possible)
            if (label != null && nowMinute != null) {
                val left = (needleX(nowMinute) - label.size.width / 2f).coerceIn(0f, (size.width - label.size.width).coerceAtLeast(0f))
                drawText(label, topLeft = Offset(left, -(scale.needleRise + TextGap).toPx() - label.size.height))
            }
            if (!slim) {
                for (hour in 0..HoursPerDay step HoursPerLabel) {
                    val text = measurer.measure(hour.toString(), hourStyle)
                    val centre = minuteX(hour * 60) + 0.5.dp.toPx()
                    val left =
                        when (hour) {
                            0 -> 0f
                            HoursPerDay -> size.width - text.size.width
                            else -> centre - text.size.width / 2f
                        }
                    drawText(text, topLeft = Offset(left, (scale.height + TextGap).toPx()))
                }
            }
        }
    }
    val sized = modifier.fillMaxWidth().height(rise + scale.height + hours)
    if (contentDescription != null) Canvas(sized, contentDescription, draw) else Canvas(sized, draw)
}

/** The shade that turns a capsule into a well; pass it to [drawDayScale]. */
internal fun Density.capsuleShade(): Painter =
    InnerShadowPainter(CapsuleShape, Shadow(radius = cssBlur(3.dp), color = CapsuleShade, offset = DpOffset(0.dp, 2.dp)))

/**
 * Draws the A2 scale across the whole width of the scope with the top of its capsules at y = 0:
 * hairline, ticks, a slot for each of [possible], a capsule for each of [ranges], and the needle at [nowMinute] when there is
 * one. The scale is [DayScale.height] high and its needle starts [DayScale.needleRise] above
 * y = 0, so the caller leaves that much room there. It draws no text.
 */
internal fun DrawScope.drawDayScale(
    ranges: List<TimeRange>,
    nowMinute: Int?,
    colors: OutagesColors,
    scale: DayScale,
    shade: Painter,
    possible: List<TimeRange> = emptyList(),
) {
    val line = 1.dp.toPx()

    drawRect(colors.hair, Offset(0f, scale.hairline.toPx()), Size(size.width, line))
    drawRect(colors.hairLip, Offset(0f, scale.hairline.toPx() + line), Size(size.width, line))

    for (hour in 0..HoursPerDay) {
        val long = hour % HoursPerLabel == 0
        drawRect(
            color = if (long) colors.ink else colors.tick,
            // Whole pixels keep every tick equally sharp.
            topLeft = Offset(minuteX(hour * 60).roundToInt().toFloat(), scale.ticks.toPx()),
            size = Size(line, (if (long) scale.sixHourTick else scale.hourTick).toPx()),
        )
    }

    val radius = scale.capsule.toPx() / 2
    for (range in possible) {
        // A slot that touches an outage runs on under its capsule, so that no gap shows between two round ends.
        val left = minuteX(range.start) - if (ranges.any { it.end == range.start }) radius else 0f
        val right = minuteX(range.end) + if (ranges.any { it.start == range.end }) radius else 0f
        drawSlot(colors, Offset(left, radius / 2), Size(right - left, radius))
    }

    for (range in ranges) {
        val left = minuteX(range.start)
        drawWell(colors, left, Size(minuteX(range.end) - left, scale.capsule.toPx()), shade)
    }

    if (nowMinute != null) {
        val centre = needleX(nowMinute)
        val top = -scale.needleRise.toPx()
        val needle = Size(2 * line, scale.height.toPx() - top)
        // A halo of the surface keeps the needle readable where it crosses a capsule or a tick.
        drawRoundRect(
            colors.bg,
            Offset(centre - 2 * line, top - line),
            Size(needle.width + 2 * line, needle.height + 2 * line),
            CornerRadius(2 * line),
        )
        drawRoundRect(colors.needle, Offset(centre - line, top), needle, CornerRadius(line))
    }
}

/** Draws the dark capsule that stands for hours without power: a well of the size [well], sunk into the surface at [left] and y = 0. */
internal fun DrawScope.drawWell(
    colors: OutagesColors,
    left: Float,
    well: Size,
    shade: Painter,
) {
    val line = 1.dp.toPx()
    // From the back: the lit lower lip and the shaded upper lip of an engraved edge, then the rim, which
    // covers both where the theme has one, then the well and the shade under its top edge.
    drawCapsule(colors.hairLip, Offset(left, line), well)
    drawCapsule(colors.hair.copy(alpha = 0.8f), Offset(left, -line), well)
    drawCapsule(colors.capRim, Offset(left - line, -line), Size(well.width + 2 * line, well.height + 2 * line))
    drawRoundRect(
        Brush.verticalGradient(listOf(colors.capTop, colors.capBottom), startY = 0f, endY = well.height),
        Offset(left, 0f),
        well,
        CornerRadius(well.minDimension / 2),
    )
    translate(left = left) { with(shade) { draw(well) } }
}

/** Draws the hollow slot that stands for hours in which an outage is only possible: the bare surface inside an outline of 1 dp. */
internal fun DrawScope.drawSlot(
    colors: OutagesColors,
    topLeft: Offset,
    size: Size,
) {
    val line = 1.dp.toPx()
    drawCapsule(colors.bg, topLeft, size)
    drawRoundRect(
        colors.slot,
        topLeft + Offset(line / 2, line / 2),
        Size(size.width - line, size.height - line),
        CornerRadius((size.height - line) / 2),
        Stroke(line),
    )
}

/**
 * Where [minute] of the day falls across the scope. Midnight at the end of the day falls one dp
 * short of the far edge, which leaves room for the last tick.
 */
internal fun DrawScope.minuteX(minute: Int): Float = minute / MinutesPerDay * (size.width - 1.dp.toPx())

/** The centre of the needle at [minute], kept far enough from the edges for the whole needle to show. */
internal fun DrawScope.needleX(minute: Int): Float =
    minuteX(minute).coerceIn(1.dp.toPx(), (size.width - 1.dp.toPx()).coerceAtLeast(1.dp.toPx()))

private fun DrawScope.drawCapsule(
    color: Color,
    topLeft: Offset,
    size: Size,
) = drawRoundRect(color, topLeft, size, CornerRadius(size.minDimension / 2))
