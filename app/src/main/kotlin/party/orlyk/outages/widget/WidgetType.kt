package party.orlyk.outages.widget

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.TextAppearanceSpan
import android.util.TypedValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.text.FontWeight
import kotlin.math.ceil

/** The step in which [WidgetType.largest] tries sizes. */
private const val SizeStep = 0.5f

/** The smallest text of a widget, as it comes out on the screen at any font scale. */
private val SmallestFont = 9.dp

/**
 * The measures of a widget's text as a home screen sets it: in the device's own typeface, in text views that keep
 * their font padding, at the user's font scale.
 *
 * A widget is as large as its cells and does not grow with its text, and it cannot ask its views how large they came
 * out. So it measures here what it is about to show, and shows only what has room.
 */
internal class WidgetType(
    context: Context,
) {
    private val metrics = context.resources.displayMetrics
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    // Glance sets text in the family of the device's default text appearance from Android 10, and before it in the
    // default typeface, where a medium weight is bold.
    private val family: String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            TextAppearanceSpan(context, android.R.style.TextAppearance_DeviceDefault).family
        } else {
            null
        }

    /** The size in dp of text set at [size], which above a font scale of 1 need not be the scale times [size]. */
    fun fontSize(size: TextUnit): Dp = (px(size) / metrics.density).dp

    /** The height of one line of text at [size]. */
    fun lineHeight(size: TextUnit): Dp = lineMetrics(size).let { ((it.bottom - it.top) / metrics.density).dp }

    /** How far a line of text at [size] reaches below its baseline. */
    fun descent(size: TextUnit): Dp = (lineMetrics(size).bottom / metrics.density).dp

    /** The width of [text] on one line at [size] and [weight], rounded up to a whole pixel as a text view's is. */
    fun width(
        text: String,
        size: TextUnit,
        weight: FontWeight,
    ): Dp {
        paint.textSize = px(size)
        paint.typeface = typeface(weight)
        return (ceil(paint.measureText(text)) / metrics.density).dp
    }

    /**
     * The number of lines that [text] takes at [size] and [weight] where it may wrap within [width], and their height
     * together.
     */
    fun wrapped(
        text: String,
        size: TextUnit,
        weight: FontWeight,
        width: Dp,
    ): Wrapped {
        paint.textSize = px(size)
        paint.typeface = typeface(weight)
        // A text view breaks lines with the high-quality strategy; from Android 10 it does not hyphenate. Lint knows
        // the strategies by their names in LineBreaker, which is newer than the oldest Android the app runs on.
        @SuppressLint("WrongConstant")
        val layout =
            StaticLayout.Builder
                .obtain(text, 0, text.length, paint, (width.value * metrics.density).toInt())
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .build()
        return Wrapped(layout.lineCount, (layout.height / metrics.density).dp)
    }

    /**
     * The largest size at which [fits], from [max] down in steps of half an sp to [smallest], or null when it fits at
     * none of them.
     */
    fun largest(
        max: TextUnit,
        fits: (TextUnit) -> Boolean,
    ): TextUnit? {
        var size = max.value
        while (fontSize(size.sp) >= SmallestFont) {
            if (fits(size.sp)) return size.sp
            size -= SizeStep
        }
        return null
    }

    /**
     * The smallest size a widget sets text at, which comes out at 9 dp at any font scale; text that has no room even
     * at this size is cut.
     */
    val smallest: TextUnit
        get() {
            var size = SmallestFont.value
            while (fontSize((size - SizeStep).sp) >= SmallestFont) size -= SizeStep
            return size.sp
        }

    /** The metrics of a line at [size], which are those of the family: its lines are as high at every weight. */
    private fun lineMetrics(size: TextUnit): Paint.FontMetricsInt {
        paint.textSize = px(size)
        paint.typeface = typeface(FontWeight.Normal)
        return paint.fontMetricsInt
    }

    private fun px(size: TextUnit): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size.value, metrics)

    private fun typeface(weight: FontWeight): Typeface =
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> Typeface.create(Typeface.create(family, Typeface.NORMAL), weight.value, false)
            weight == FontWeight.Normal -> Typeface.DEFAULT
            else -> Typeface.DEFAULT_BOLD
        }

    /** Text that wraps: the number of its [lines] and their [height] together. */
    class Wrapped(
        val lines: Int,
        val height: Dp,
    )

    companion object {
        /** The part of its full size that text keeps before something else gives way to it. */
        const val Comfortable = 0.8f
    }
}
