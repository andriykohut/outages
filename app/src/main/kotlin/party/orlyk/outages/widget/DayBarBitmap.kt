package party.orlyk.outages.widget

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
    /** The height of the scale with its hour labels. */
    val Height: Dp = DayScale.Full.height + LabelGap + LabelSize

    /** [Height] with the room above it that a needle and its halo take. */
    val HeightWithNeedle: Dp = Height + DayScale.Full.needleRise + Halo

    /**
     * Draws a day on a transparent bitmap of [widthPx] by [heightPx]: a capsule for each of [ranges], and a needle at
     * [nowMinute], a wall-clock minute of the day, when there is one. An empty [ranges] is a day with power throughout;
     * a day whose schedule is unknown has no bar, so there is nothing to pass for it.
     *
     * The scale spans the whole width and stands on the bottom edge: [Height] of it at [density] px per dp, or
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
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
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

        val shade =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = CapsuleShade.toArgb()
                // Android's blur mask has a standard deviation of 0.57735 × radius + 0.5 px; CSS blurs with half its radius.
                val radius = (ShadeBlur.px() / 2 - 0.5f) / 0.57735f
                if (radius > 0f) maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)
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
            capsule(colors.capRim, left - line, -line, wellWidth + 2 * line, wellHeight + 2 * line)
            paint.color = Color.Black.toArgb()
            paint.shader = LinearGradient(0f, 0f, 0f, wellHeight, colors.capTop.toArgb(), colors.capBottom.toArgb(), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(left, 0f, left + wellWidth, wellHeight, radius, radius, paint)
            paint.shader = null

            // An inner shadow: everything outside the well, moved down and blurred, shows only inside the well.
            val well = Path().apply { addRoundRect(left, 0f, left + wellWidth, wellHeight, radius, radius, Path.Direction.CW) }
            val reach = ShadeOffset.px() + 2 * ShadeBlur.px()
            val outside =
                Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    addRect(left - reach, -reach, left + wellWidth + reach, wellHeight + reach, Path.Direction.CW)
                    addRoundRect(left, ShadeOffset.px(), left + wellWidth, wellHeight + ShadeOffset.px(), radius, radius, Path.Direction.CW)
                }
            canvas.save()
            canvas.clipPath(well)
            canvas.drawPath(outside, shade)
            canvas.restore()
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
