package party.orlyk.outages.widget

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.children
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt
import kotlin.test.assertEquals

/** [WidgetType] against the text views that a home screen builds from a widget's text. */
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "uk-w360dp-h780dp-xhdpi")
class WidgetTypeTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun measuresWhatATextViewTakes() {
        for (fontScale in listOf(1f, 1.3f, 2f)) {
            RuntimeEnvironment.setFontScale(fontScale)
            val type = WidgetType(context)
            for (size in listOf(12.sp, 19.sp, 30.sp)) {
                for (weight in listOf(FontWeight.Normal, FontWeight.Medium)) {
                    val view = textView("до 03:30 завтра", text(size, Ink, weight))
                    assertEquals(view.measuredWidth, px(type.width("до 03:30 завтра", size, weight)), "width at $size ×$fontScale")
                    assertEquals(view.measuredHeight, px(type.lineHeight(size)), "height at $size ×$fontScale")
                    assertEquals(view.measuredHeight - view.baseline, px(type.descent(size)), "descent at $size ×$fontScale")
                }
            }
        }
    }

    @Test
    fun fontSizeFollowsTheFontScale() {
        RuntimeEnvironment.setFontScale(2f)

        assertEquals(24.dp, WidgetType(context).fontSize(12.sp))
    }

    @Test
    fun largestStepsDownToWhatFits() {
        val type = WidgetType(context)

        assertEquals(19.sp, type.largest(19.sp) { true })
        assertEquals(16.5.sp, type.largest(19.sp) { it.value <= 16.7f })
        assertEquals(null, type.largest(19.sp) { false })
    }

    @Test
    fun smallestTextIsNineDpAtAnyFontScale() {
        assertEquals(9.sp, WidgetType(context).smallest)
        assertEquals(9.sp, WidgetType(context).largest(19.sp) { it.value <= 9f })
        assertEquals(null, WidgetType(context).largest(19.sp) { it.value < 9f })

        RuntimeEnvironment.setFontScale(2f)

        assertEquals(4.5.sp, WidgetType(context).smallest)
    }

    @Test
    fun wrappedCountsTheLinesOfATextView() {
        val type = WidgetType(context)
        val words = "Графік на завтра ще не опубліковано"

        assertEquals(1, type.wrapped(words, 12.5.sp, FontWeight.Normal, 300.dp).lines)
        assertEquals(type.lineHeight(12.5.sp), type.wrapped(words, 12.5.sp, FontWeight.Normal, 300.dp).height)
        assertEquals(2, type.wrapped(words, 12.5.sp, FontWeight.Normal, 150.dp).lines)
    }

    /** The text view a home screen builds for [words] in [style], measured with all the room it asks for. */
    private fun textView(
        words: String,
        style: androidx.glance.text.TextStyle,
    ): TextView {
        val views =
            runBlocking {
                GlanceRemoteViews().compose(context, DpSize(400.dp, 100.dp)) { Text(words, style = style, maxLines = 1) }
            }.remoteViews
        val view = checkNotNull(views.apply(context, FrameLayout(context)).textView())
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        return view
    }

    private fun View.textView(): TextView? = this as? TextView ?: (this as? ViewGroup)?.children?.firstNotNullOfOrNull { it.textView() }

    private fun px(dp: Dp): Int = (dp.value * context.resources.displayMetrics.density).roundToInt()
}
