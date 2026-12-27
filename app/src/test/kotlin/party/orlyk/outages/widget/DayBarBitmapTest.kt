package party.orlyk.outages.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.ui.theme.DarkColors
import party.orlyk.outages.ui.theme.LightColors
import kotlin.math.roundToInt
import kotlin.test.assertEquals

/**
 * The goldens of the day bar as a widget shows it, in both palettes: the bitmap on its theme's surface at 2 px per dp,
 * as wide as the bar of a widget 332 dp wide. They are compared with `dayBar_*` of the Compose bar and with
 * `docs/design/screens.html` §9.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DayBarBitmapTest {
    @Test
    fun bitmapHasRequestedSize() {
        val bitmap = DayBarBitmap.render(HOME_TODAY, nowMinute = 845, widthPx = 600, heightPx = 72, colors = LightColors, density = 1f)

        assertEquals(600, bitmap.width)
        assertEquals(72, bitmap.height)
    }

    @Test
    fun barWithoutANeedleFitsItsHeight() {
        val above = 10
        val height = px(DayBarBitmap.HeightWithRim)

        val bar = DayBarBitmap.render(HOME_TODAY, nowMinute = null, px(BarWidth), above + height, DarkColors, PxPerDp)

        val lost = (0 until above).filter { y -> (0 until bar.width).any { x -> bar.getPixel(x, y) != 0 } }
        assertEquals(emptyList(), lost, "rows that a bitmap of the bar's height cuts off")
    }

    @Test
    fun home_now845() = shoot("home_now845", HOME_TODAY, nowMinute = 845)

    @Test
    fun toMidnight() = shoot("toMidnight", listOf(TimeRange(1290, 1440)), nowMinute = 1425)

    @Test
    fun empty() = shoot("empty", emptyList(), nowMinute = null)

    @Test
    fun possible() = shoot("possible", HOME_TODAY, nowMinute = 845, possible = listOf(TimeRange(0, 180), TimeRange(570, 720)))

    private fun shoot(
        name: String,
        ranges: List<TimeRange>,
        nowMinute: Int?,
        possible: List<TimeRange> = emptyList(),
    ) {
        for ((theme, colors) in listOf("light" to LightColors, "dark" to DarkColors)) {
            val bar = DayBarBitmap.render(ranges, nowMinute, px(BarWidth), px(DayBarBitmap.HeightWithNeedle), colors, PxPerDp, possible)
            val margin = px(24.dp)
            val onSurface = Bitmap.createBitmap(bar.width + 2 * margin, bar.height + 2 * margin, Bitmap.Config.ARGB_8888)
            Canvas(onSurface).apply {
                drawColor(colors.bg.toArgb())
                drawBitmap(bar, margin.toFloat(), margin.toFloat(), null)
            }
            onSurface.captureRoboImage("src/test/screenshots/dayBarBitmap_${name}_$theme.png")
        }
    }

    private fun px(dp: Dp): Int = (dp.value * PxPerDp).roundToInt()

    private companion object {
        const val PxPerDp = 2f

        /** The bar of a medium widget on a phone 360 dp wide: 332 dp less the widget's 20 dp padding on each side. */
        val BarWidth = 292.dp
    }
}
