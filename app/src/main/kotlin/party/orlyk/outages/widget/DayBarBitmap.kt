package party.orlyk.outages.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.ui.components.DayScale
import party.orlyk.outages.ui.theme.OutagesColors
import kotlin.math.min
import kotlin.math.roundToInt

private const val MinutesPerDay = 1440f
private const val HoursPerDay = 24
private const val HoursPerLabel = 6

/** The gap between the ticks and the hours under them, and the size of those hours, as in the Compose bar. */
private val LabelGap = 4.dp
private val LabelSize = 11.dp

/** How far the rim of a capsule reaches past the capsule on every side. */
private val Rim = 1.dp

/** How far the surface-coloured halo of the needle reaches past the needle on every side. */
private val Halo = 1.dp

/** The shade under the top edge of a capsule, a CSS inner shadow of `0 2px 3px`; black in both themes. */
private val CapsuleShade = Color(0x8C000000)
private val ShadeOffset = 2.dp
private val ShadeBlur = 3.dp

/**
 * The A2 day scale as a bitmap, for a widget, which has no canvas of its own. It has the geometry of the Compose
 * `DayBar` at full size, drawn from the same [DayScale], with the hours 0 to 24 under it and no time above the needle.
 */
object DayBarBitmap {
    /** The height of the scale with its hour labels, from the top of the capsules. */
    val Height: Dp = DayScale.Full.height + LabelGap + LabelSize

    /** [Height] with the room above it that the rims of the capsules take. */
    val HeightWithRim: Dp = Height + Rim

    /** [Height] with the room above it that a needle and its halo take. */
    val HeightWithNeedle: Dp = Height + DayScale.Full.needleRise + Halo

    /**
     * Draws a day on a transparent bitmap of [widthPx] by [heightPx]: a capsule for each of [ranges], and a needle at
     * [nowMinute], a wall-clock minute of the day, when there is one. An empty [ranges] is a day with power throughout;
     * a day whose schedule is unknown has no bar, so there is nothing to pass for it. [possible], the hours in which an
     * outage is only possible, are hollow slots.
     *
     * The scale spans the whole width and stands on the bottom edge: [HeightWithRim] of it at [density] px per dp, or
     * [HeightWithNeedle] with a needle. A bitmap lower than that cuts the top off, and a taller one stays transparent
     * above. The hour labels are in the system typeface at a fixed 11 dp, whatever the font scale, because the height
     * of a widget does not grow with it.
     */
    fun render(
        ranges: List<TimeRange>,
        nowMinute: Int?,
        widthPx: Int,
        heightPx: Int,
        colors: OutagesColors,
        density: Float,
        possible: List<TimeRange> = emptyList(),
    ): Bitmap {
        val bitmap = createBitmap(widthPx, heightPx)
        val canvas = Canvas(bitmap)
        val scale = DayScale.Full
        val width = widthPx.toFloat()
        val line = density
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun Dp.px(): Float = value * density

        // Midnight at the end of the day falls one dp short of the far edge, which leaves room for the last tick.
        fun minuteX(minute: Int): Float = minute / MinutesPerDay * (width - line)

        fun rect(
            color: Color,
            left: Float,
            top: Float,
            width: Float,
            height: Float,
            radius: Float = 0f,
        ) {
            paint.color = color.toArgb()
            canvas.drawRoundRect(left, top, left + width, top + height, radius, radius, paint)
        }

        fun capsule(
            color: Color,
            left: Float,
            top: Float,
            width: Float,
            height: Float,
        ) = rect(color, left, top, width, height, radius = min(width, height) / 2)

        // From here on y = 0 is the top of the capsules, as in the Compose bar.
        canvas.translate(0f, heightPx - Height.px())

        rect(colors.hair, 0f, scale.hairline.px(), width, line)
        rect(colors.hairLip, 0f, scale.hairline.px() + line, width, line)

        for (hour in 0..HoursPerDay) {
            val long = hour % HoursPerLabel == 0
            rect(
                color = if (long) colors.ink else colors.tick,
                // Whole pixels keep every tick equally sharp.
                left = minuteX(hour * 60).roundToInt().toFloat(),
                top = scale.ticks.px(),
                width = line,
                height = (if (long) scale.sixHourTick else scale.hourTick).px(),
            )
        }

        val slotHeight = scale.capsule.px() / 2
        for (range in possible) {
            // A slot that touches an outage runs on under its capsule, so that no gap shows between two round ends.
            val left = minuteX(range.start) - if (ranges.any { it.end == range.start }) slotHeight else 0f
            val right = minuteX(range.end) + if (ranges.any { it.start == range.end }) slotHeight else 0f
            capsule(colors.slot, left, slotHeight / 2, right - left, slotHeight)
            capsule(colors.bg, left + line, slotHeight / 2 + line, right - left - 2 * line, slotHeight - 2 * line)
        }

        for (range in ranges) {
            val left = minuteX(range.start)
            val wellWidth = minuteX(range.end) - left
            val wellHeight = scale.capsule.px()
            val radius = min(wellWidth, wellHeight) / 2
            // From the back: the lit lower lip and the shaded upper lip of an engraved edge, then the rim, which
            // covers both where the theme has one, then the well and the shade under its top edge.
            capsule(colors.hairLip, left, line, wellWidth, wellHeight)
            capsule(colors.hair.copy(alpha = 0.8f), left, -line, wellWidth, wellHeight)
            val rim = Rim.px()
            capsule(colors.capRim, left - rim, -rim, wellWidth + 2 * rim, wellHeight + 2 * rim)
            paint.color = Color.Black.toArgb()
            paint.shader = LinearGradient(0f, 0f, 0f, wellHeight, colors.capTop.toArgb(), colors.capBottom.toArgb(), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(left, 0f, left + wellWidth, wellHeight, radius, radius, paint)
            paint.shader = null

            val well = Path().apply { addRoundRect(left, 0f, left + wellWidth, wellHeight, radius, radius, Path.Direction.CW) }
            canvas.drawInnerShadow(well, CapsuleShade, dx = 0f, dy = ShadeOffset.px(), blur = ShadeBlur.px())
        }

        if (nowMinute != null) {
            // The whole needle stays inside the bitmap at either end of the day.
            val centre = minuteX(nowMinute).coerceIn(line, (width - line).coerceAtLeast(line))
            val top = -scale.needleRise.px()
            val height = scale.height.px() - top
            val halo = Halo.px()
            // A halo of the surface keeps the needle readable where it crosses a capsule or a tick.
            rect(colors.bg, centre - line - halo, top - halo, 2 * line + 2 * halo, height + 2 * halo, radius = line + halo)
            rect(colors.needle, centre - line, top, 2 * line, height, radius = line)
        }

        val text =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colors.ink2.toArgb()
                textSize = LabelSize.px()
                fontFeatureSettings = "tnum"
            }
        // The line of the labels is as tall as their size, with the glyphs centred in it.
        val baseline = (scale.height + LabelGap).px() + (LabelSize.px() - text.fontMetrics.ascent - text.fontMetrics.descent) / 2
        for (hour in 0..HoursPerDay step HoursPerLabel) {
            val label = hour.toString()
            val labelWidth = text.measureText(label)
            val left =
                when (hour) {
                    0 -> 0f
                    HoursPerDay -> width - labelWidth
                    else -> minuteX(hour * 60) + line / 2 - labelWidth / 2
                }
            canvas.drawText(label, left, baseline, text)
        }
        return bitmap
    }
}
