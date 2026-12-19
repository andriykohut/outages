package party.orlyk.outages.widget

import android.app.Activity
import android.app.Application
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.children
import androidx.glance.AndroidResourceImageProvider
import androidx.glance.EmittableImage
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.appwidget.testing.unit.GlanceAppWidgetUnitTest
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.GlanceNodeMatcher
import androidx.glance.testing.unit.MappedNode
import androidx.glance.testing.unit.hasContentDescriptionEqualTo
import androidx.glance.testing.unit.hasTextEqualTo
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import party.orlyk.outages.MainActivity
import party.orlyk.outages.R
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.db.Place
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.place
import party.orlyk.outages.ui.state.PlaceCard
import party.orlyk.outages.ui.state.PlaceCardFactory
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The place widget at the mockups' moment, 16 December 2026 at 14:05 in Kyiv, in Ukrainian. Its goldens, `widget_*`,
 * are the views a home screen builds from the widget, on a flat wallpaper of the theme's tone at 2 px per dp and at
 * the sizes of `docs/design/screens.html` §9: a small widget of 158 × 68 dp, a medium one of 332 × 156 dp and a large
 * one 332 dp wide.
 */
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "uk-w360dp-h780dp-xhdpi")
class PlaceWidgetTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val cards = PlaceCardFactory(context.resources)
    private val now = Instant.parse("2026-12-16T12:05:00Z")
    private val home = place(1, "Дім", "3.1")

    @Test
    fun smallShowsNameAndUntil() =
        widget(PlaceWidget.SMALL, card()) {
            onNode(hasTextEqualTo("Дім · 3.1")).assertExists()
            onNode(hasTextEqualTo("до 16:30")).assertExists()
            // The one image is the glyph of the state: a small widget has no bar and no lamp.
            onNode(isImage).assert(hasContentDescriptionEqualTo("Світло є"))
            onAllNodes(isBitmap).assertCountEquals(0)
        }

    @Test
    fun mediumHasTodayBar() =
        widget(PlaceWidget.MEDIUM, card()) {
            onNode(isBitmap and hasContentDescriptionEqualTo("Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00")).assertExists()
        }

    @Test
    fun largeHasTomorrowLine() =
        widget(PlaceWidget.LARGE, card()) {
            onNode(hasTextEqualTo("Графік на завтра ще не опубліковано")).assertExists()
            onNode(hasContentDescriptionEqualTo("Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00")).assertExists()
            onNode(hasContentDescriptionEqualTo("Графік на завтра ще не опубліковано")).assertDoesNotExist()
        }

    @Test
    fun largeHasTomorrowBar() =
        widget(PlaceWidget.LARGE, card(tomorrow = HOME_TOMORROW)) {
            onNode(isBitmap and hasContentDescriptionEqualTo("Завтра без світла з 03:30 до 07:00 і з 14:00 до 17:30")).assertExists()
        }

    @Test
    fun unknownTodayShowsPlaceholder() =
        widget(PlaceWidget.MEDIUM, card(today = null)) {
            onNode(hasTextEqualTo("Графік на сьогодні ще не отримано")).assertExists()
            onNode(hasTextEqualTo("Графік невідомий")).assertExists()
            // No glyph and no lamp, because nothing is known of the power, and no bar: the one bitmap is the well of the placeholder.
            onAllNodes(isImage).assertCountEquals(0)
            onAllNodes(isBitmap).assertCountEquals(1)
            onNode(hasContentDescriptionEqualTo("Графік на сьогодні ще не отримано")).assertDoesNotExist()
        }

    @Test
    fun deletedPlaceShowsMessage() =
        widget(PlaceWidget.MEDIUM, card = null) {
            onNode(hasTextEqualTo("Місце видалено")).assertExists()
        }

    @Test
    fun offHasItsOwnGlyphAndWords() =
        widget(PlaceWidget.SMALL, card(at = now + 4.hours)) {
            onNode(hasTextEqualTo("до 20:00")).assertExists()
            onNode(isImage).assert(hasContentDescriptionEqualTo("Світла немає")).assert(showsDrawable(R.drawable.ic_widget_bolt_off))
        }

    @Test
    fun onGlyphIsTheBolt() =
        widget(PlaceWidget.SMALL, card()) {
            onNode(isImage).assert(showsDrawable(R.drawable.ic_widget_bolt))
        }

    @Test
    fun powerWithNoOutageAheadSaysSoOnce() =
        widget(PlaceWidget.SMALL, card(today = emptyList())) {
            onNode(hasTextEqualTo("Світло є")).assertExists()
            // The words stand beside the glyph, so the glyph does not repeat them to a screen reader.
            onNode(hasContentDescriptionEqualTo("Світло є")).assertDoesNotExist()
        }

    @Test
    fun tapOpensItsOwnPlace() {
        val homeWidget = inflate(PlaceWidget.MEDIUM, card())
        // A widget of another place is built after it, as a home screen with two widgets has them.
        inflate(PlaceWidget.MEDIUM, cards.card(PlaceDays(place(2, "Робота", "2.1"), WORK_TODAY, null), sync = null, now = now))

        homeWidget.firstClickable().performClick()

        val started = shadowOf(context).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals(1L, started.getLongExtra(MainActivity.EXTRA_PLACE_ID, -1))
    }

    @Test
    fun deletedPlaceOpensTheApp() {
        inflate(PlaceWidget.MEDIUM, card = null).firstClickable().performClick()

        val started = shadowOf(context).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals(false, started.hasExtra(MainActivity.EXTRA_PLACE_ID))
    }

    @Test
    fun widget_small() = shoot("widget_small", SmallSize, card())

    @Test
    fun widget_small_off() = shoot("widget_small_off", SmallSize, card(at = now + 4.hours))

    @Test
    fun widget_small_unknown() = shoot("widget_small_unknown", SmallSize, card(today = null))

    @Test
    fun widget_medium() = shoot("widget_medium", MediumSize, card())

    @Test
    fun widget_medium_off() = shoot("widget_medium_off", MediumSize, card(at = now + 4.hours))

    @Test
    fun widget_medium_unknown() = shoot("widget_medium_unknown", MediumSize, card(today = null))

    @Test
    fun widget_medium_deleted() = shoot("widget_medium_deleted", MediumSize, card = null)

    @Test
    fun widget_large() = shoot("widget_large", LargeSize, card())

    @Test
    fun widget_large_tomorrow() = shoot("widget_large_tomorrow", LargeSize, card(tomorrow = HOME_TOMORROW))

    /** The card of «Дім» at [at], with [today]'s and [tomorrow]'s ranges; null ranges are a day whose schedule is unknown. */
    private fun card(
        today: List<TimeRange>? = HOME_TODAY,
        tomorrow: List<TimeRange>? = null,
        at: Instant = now,
        place: Place = home,
    ): PlaceCard = cards.card(PlaceDays(place, today, tomorrow), sync = null, now = at)

    /** Composes the widget of [card] at [size] and runs [assertions] on what it emits. */
    private fun widget(
        size: DpSize,
        card: PlaceCard?,
        assertions: GlanceAppWidgetUnitTest.() -> Unit,
    ) = runGlanceAppWidgetUnitTest(timeout = 10.seconds) {
        setContext(context)
        setAppWidgetSize(size)
        provideComposable { PlaceWidgetContent(card) }
        assertions()
    }

    /** The views that a home screen builds from the widget of [card] at [size], in a parent of [size]. */
    private fun inflate(
        size: DpSize,
        card: PlaceCard?,
        parent: FrameLayout = FrameLayout(context),
    ): View {
        val views = runBlocking { GlanceRemoteViews().compose(context, size) { PlaceWidgetContent(card) } }.remoteViews
        return views.apply(context, parent).also { parent.addView(it, px(size.width), px(size.height)) }
    }

    private fun View.firstClickable(): View = checkNotNull(clickable()) { "the widget has nothing to tap" }

    private fun View.clickable(): View? =
        if (hasOnClickListeners()) {
            this
        } else {
            (this as? ViewGroup)?.children?.firstNotNullOfOrNull {
                it.clickable()
            }
        }

    /** Records the widget of [card] at [size] in the light and the dark theme of the system, on wallpaper. */
    private fun shoot(
        name: String,
        size: DpSize,
        card: PlaceCard?,
    ) {
        for ((theme, qualifier, wallpaper) in listOf(Triple("light", "notnight", LightWallpaper), Triple("dark", "night", DarkWallpaper))) {
            RuntimeEnvironment.setQualifiers("+$qualifier")
            val controller = Robolectric.buildActivity(Activity::class.java).setup()
            val activity = controller.get()
            val screen =
                FrameLayout(activity).apply {
                    setBackgroundColor(wallpaper)
                    setPadding(px(Margin), px(Margin), px(Margin), px(Margin))
                }
            inflate(size, card, screen)
            activity.setContentView(screen, ViewGroup.LayoutParams(px(size.width + Margin * 2), px(size.height + Margin * 2)))
            shadowOf(activity.mainLooper).idle()
            screen.captureRoboImage("src/test/screenshots/${name}_$theme.png")
            controller.pause().stop().destroy()
        }
    }

    private fun px(dp: Dp): Int = (dp.value * context.resources.displayMetrics.density).roundToInt()

    private companion object {
        /** The widgets of the mockups: two small ones share the 332 dp of a phone 360 dp wide, less the 16 dp between them. */
        val SmallSize = DpSize(158.dp, 68.dp)
        val MediumSize = DpSize(332.dp, 156.dp)

        // The mockup's large widget is 249 dp tall; a 30 sp line in a widget's text view is 7 dp taller than in it.
        val LargeSize = DpSize(332.dp, 256.dp)

        val Margin = 14.dp

        /** The middle tones of the mockups' wallpapers, where a widget of the same tone has its edge hardest to see. */
        val LightWallpaper = Color.rgb(0xCA, 0xD4, 0xE1)
        val DarkWallpaper = Color.rgb(0x0E, 0x11, 0x19)

        /** A glyph or another drawable resource. */
        val isImage = GlanceNodeMatcher<MappedNode>("is an image") { it.value.emittable is EmittableImage }

        /** Something the widget draws itself: a day bar, the pilot lamp or the well of a placeholder. */
        val isBitmap =
            GlanceNodeMatcher<MappedNode>("is a drawn bitmap") {
                it.value.emittable.javaClass.simpleName ==
                    "EmittableAndroidRemoteViews"
            }

        fun showsDrawable(id: Int) =
            GlanceNodeMatcher<MappedNode>("shows the drawable $id") {
                ((it.value.emittable as? EmittableImage)?.provider as? AndroidResourceImageProvider)?.resId == id
            }
    }
}
