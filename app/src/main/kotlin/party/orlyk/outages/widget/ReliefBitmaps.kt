package party.orlyk.outages.widget

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import party.orlyk.outages.ui.theme.OutagesColors
import kotlin.math.abs
import kotlin.math.hypot

/** The hot spot of a lit lamp, the shade at its rim and the glow it throws, as the app's `PilotLamp` has them. */
private val LampHot = Color(0xFFFFE9A6)
private val LampRim = Color(0xFFDE9210)
private val LampGlow = Color(0xD9F6AA28)

private val Lamp = 12.dp
private val LampGlowBlur = 9.dp
private val RingStroke = 1.5.dp

private val WellRadius = 12.dp

/**
 * The reliefs of direction A that a widget cannot build from views, as bitmaps: a widget has no blurred shadows, so
 * whatever is sunk into its surface is drawn here with the measures of the app's components.
 */
internal object ReliefBitmaps {
    /** The well of the app's pilot lamp. */
    val LampWell: Dp = 24.dp

    /**
     * How far the bitmap of [lamp] reaches past the well on every side. The glow of a lit lamp spills over the edge
     * of the well and fades out within this margin.
     */
    val LampHalo: Dp = 4.dp

    /** The side of [lamp]. */
    val LampSize: Dp = LampWell + LampHalo * 2

    /**
     * The pilot lamp in its well, in the middle of a transparent square of [LampSize]: glowing amber when [lit], and
     * an empty ring when not, so that the two differ in shape as well as in colour.
     */
    fun lamp(
        lit: Boolean,
        colors: OutagesColors,
        density: Float,
    ): Bitmap {
        fun Dp.px(): Float = value * density
        val side = LampSize.px()
        val centre = side / 2
        val bitmap = createBitmap(side.toInt(), side.toInt())
        val canvas = Canvas(bitmap)

        val well = Path().apply { addCircle(centre, centre, LampWell.px() / 2, Path.Direction.CW) }
        canvas.drawPressed(well, colors, offset = 2.dp.px(), blur = 5.dp.px())

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = Lamp.px() / 2
        if (lit) {
            paint.color = LampGlow.toArgb()
            paint.maskFilter = blurMask(LampGlowBlur.px())
            canvas.drawCircle(centre, centre, radius, paint)
            paint.maskFilter = null
            // The hot spot sits up and to the left, where the light of the whole theme comes from.
            val left = centre - radius
            val hotX = left + Lamp.px() * 0.35f
            val hotY = left + Lamp.px() * 0.3f
            val reach = hypot(left + Lamp.px() - hotX, left + Lamp.px() - hotY)
            paint.color = Color.Black.toArgb()
            paint.shader =
                RadialGradient(
                    hotX,
                    hotY,
                    reach,
                    intArrayOf(LampHot.toArgb(), colors.lamp.toArgb(), LampRim.toArgb()),
                    floatArrayOf(0f, 0.6f, 1f),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawCircle(centre, centre, radius, paint)
        } else {
            paint.color = colors.ink2.toArgb()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = RingStroke.px()
            canvas.drawCircle(centre, centre, radius - RingStroke.px() / 2, paint)
        }
        return bitmap
    }

    /**
     * A shallow well of [widthPx] by [heightPx] with corners of 12 dp, on a transparent bitmap: the place of a day
     * bar that is not there, behind the words that say why.
     */
    fun well(
        widthPx: Int,
        heightPx: Int,
        colors: OutagesColors,
        density: Float,
    ): Bitmap {
        val bitmap = createBitmap(widthPx, heightPx)
        val radius = WellRadius.value * density
        val shape = Path().apply { addRoundRect(0f, 0f, widthPx.toFloat(), heightPx.toFloat(), radius, radius, Path.Direction.CW) }
        Canvas(bitmap).drawPressed(shape, colors, offset = 2 * density, blur = 4 * density)
        return bitmap
    }
}

/**
 * Sinks [shape] into the surface, as the app's pressed relief does: shaded inside its top-left edge and lit inside its
 * bottom-right edge, each shadow moved by [offset] px on both axes and as soft as a CSS blur radius of [blur] px.
 */
private fun Canvas.drawPressed(
    shape: Path,
    colors: OutagesColors,
    offset: Float,
    blur: Float,
) {
    drawInnerShadow(shape, colors.hi, -offset, -offset, blur)
    drawInnerShadow(shape, colors.lo, offset, offset, blur)
}

/**
 * Draws a CSS inset shadow inside [shape]: everything outside the shape, moved by ([dx], [dy]) px and blurred by a CSS
 * blur radius of [blur] px, shows only inside it.
 */
internal fun Canvas.drawInnerShadow(
    shape: Path,
    color: Color,
    dx: Float,
    dy: Float,
    blur: Float,
) {
    val bounds = RectF().also { shape.computeBounds(it, true) }
    val reach = abs(dx) + abs(dy) + 2 * blur
    val outside =
        Path(shape).apply {
            offset(dx, dy)
            fillType = Path.FillType.EVEN_ODD
            addRect(bounds.left - reach, bounds.top - reach, bounds.right + reach, bounds.bottom + reach, Path.Direction.CW)
        }
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb()
            maskFilter = blurMask(blur)
        }
    withSave {
        clipPath(shape)
        drawPath(outside, paint)
    }
}

/**
 * The blur mask that looks like a CSS blur radius of [blur] px, or null for no blur. CSS blurs with a standard
 * deviation of half the radius; Android's blur mask uses `0.57735 × radius + 0.5` px.
 */
private fun blurMask(blur: Float): BlurMaskFilter? {
    val radius = (blur / 2 - 0.5f) / 0.57735f
    return if (radius > 0f) BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL) else null
}
