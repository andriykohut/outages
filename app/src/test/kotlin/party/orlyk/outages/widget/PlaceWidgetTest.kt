package party.orlyk.outages.widget

import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.children
import androidx.glance.AndroidResourceImageProvider
import androidx.glance.EmittableImage
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.runComposition
import androidx.glance.appwidget.testing.unit.GlanceAppWidgetUnitTest
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.GlanceNodeMatcher
import androidx.glance.testing.unit.MappedNode
import androidx.glance.testing.unit.hasContentDescriptionEqualTo
import androidx.glance.testing.unit.hasTextEqualTo
import androidx.glance.text.EmittableText
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDateTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.xmlpull.v1.XmlPullParser
import party.orlyk.outages.MainActivity
import party.orlyk.outages.R
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.kherson.KhersonSource
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.db.Place
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.place
import party.orlyk.outages.ui.state.PlaceCard
import party.orlyk.outages.ui.state.PlaceCardFactory
import party.orlyk.outages.ui.theme.DarkColors
import party.orlyk.outages.ui.theme.LightColors
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The place widget at the mockups' moment, 16 December 2026 at 14:05 in Kyiv, in Ukrainian. Its goldens, `widget_*`,
 * are the views a home screen builds from the widget, on a flat wallpaper of the theme's tone at 2 px per dp. Their
 * sizes are those of `docs/design/screens.html` §9 (a small widget of 158 × 68 dp, a medium one of 332 × 156 dp and a
 * large one of 332 × 249 dp), the cells of a Pixel's home screen, and the smallest cells of Android's sizing guide. The
 * screen is wide enough to show the widest of them whole.
 */
@OptIn(ExperimentalGlanceApi::class, ExperimentalGlanceRemoteViewsApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "uk-w720dp-h780dp-xhdpi")
class PlaceWidgetTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val cards = PlaceCardFactory(context.resources)
    private val now = Instant.parse("2026-12-16T12:05:00Z")

    /** 21:00 in Kyiv: today's outages are over, and the next change is tomorrow's first. */
    private val evening = Instant.parse("2026-12-16T19:00:00Z")
    private val home = place(1, "Дім", "3.1")
    private val noticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30)

    @Test
    fun smallShowsNameAndUntil() =
        widget(SmallSize, card()) {
            onNode(hasTextEqualTo("Дім · 3.1")).assertExists()
            onNode(hasTextEqualTo("до 16:30")).assert(hasFontSize(19.sp))
            // The one image is the glyph of the state: a small widget has no bar and no lamp.
            onNode(isImage).assert(hasContentDescriptionEqualTo("Світло є"))
            onAllNodes(isBitmap).assertCountEquals(0)
        }

    @Test
    fun mediumHasTodayBar() =
        widget(MediumSize, card()) {
            onNode(isBitmap and hasContentDescriptionEqualTo("Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00")).assertExists()
            // At the mockup's height the bar stands alone, without the day's name and ranges.
            onNode(hasTextEqualTo("Сьогодні")).assertDoesNotExist()
        }

    @Test
    fun tallMediumNamesToday() =
        widget(PixelMediumSize, card()) {
            onNode(hasTextEqualTo("Сьогодні")).assertExists()
            onNode(hasTextEqualTo("06:00–09:30, 16:30–20:00")).assertExists()
            onNode(hasTextEqualTo("Завтра")).assertDoesNotExist()
        }

    @Test
    fun rangesThatDoNotFitWholeAreLeftToTheBar() =
        widget(DpSize(277.dp, 202.dp), card(today = FourOutages)) {
            onNode(hasTextEqualTo("Сьогодні")).assertDoesNotExist()
            onNode(isBitmap and hasContentDescriptionEqualTo(card(today = FourOutages).today.description)).assertExists()
        }

    @Test
    fun largeHasTomorrowLine() =
        widget(LargeSize, card()) {
            onNode(hasTextEqualTo("Графік на завтра ще не опубліковано")).assertExists()
            onNode(hasContentDescriptionEqualTo("Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00")).assertExists()
            onNode(hasContentDescriptionEqualTo("Графік на завтра ще не опубліковано")).assertDoesNotExist()
        }

    @Test
    fun largeHasTomorrowBar() =
        widget(LargeSize, card(tomorrow = HOME_TOMORROW)) {
            onNode(isBitmap and hasContentDescriptionEqualTo("Завтра без світла з 03:30 до 07:00 і з 14:00 до 17:30")).assertExists()
        }

    @Test
    fun unknownTodayShowsPlaceholder() =
        widget(MediumSize, card(today = null)) {
            onNode(hasTextEqualTo("Графік на сьогодні ще не отримано")).assertExists()
            onNode(hasTextEqualTo("Графік невідомий")).assertExists()
            // No glyph and no lamp, because nothing is known of the power, and no bar: the one bitmap is the well of the placeholder.
            onAllNodes(isImage).assertCountEquals(0)
            onAllNodes(isBitmap).assertCountEquals(1)
            onNode(hasContentDescriptionEqualTo("Графік на сьогодні ще не отримано")).assertDoesNotExist()
        }

    @Test
    fun emergencyHasNoGlyphOrLamp() =
        widget(MediumSize, card(today = null, todayEmergency = true)) {
            onNode(hasTextEqualTo("Екстрені відключення")).assertExists()
            onNode(hasTextEqualTo("Екстрені відключення: графік не діє")).assertExists()
            // Neither on nor off is known: no glyph and no lamp, and the one bitmap is the well of the placeholder.
            onAllNodes(isImage).assertCountEquals(0)
            onAllNodes(isBitmap).assertCountEquals(1)
        }

    @Test
    fun noticeHasATriangleAndNoLamp() {
        // The bitmaps are today's bar and the well that stands in for tomorrow's: a lamp would be one more.
        for ((size, bitmaps) in listOf(SmallSize to 0, MediumSize to 1, LargeSize to 2)) {
            widget(size, card(noticeAt = noticeAt)) {
                onNode(isImage and hasContentDescriptionEqualTo("Аварійні відключення")).assert(showsDrawable(R.drawable.ic_widget_caution))
                onNode(isImage and hasContentDescriptionEqualTo("За\u00A0графіком світло\u00A0є")).assertExists()
                onNode(hasTextEqualTo("до 16:30")).assertExists()
                onAllNodes(isBitmap).assertCountEquals(bitmaps)
            }
        }
    }

    @Test
    fun noticeIsNamedInTheHeaderWhereItFits() {
        widget(MediumSize, card(noticeAt = noticeAt)) { onNode(hasTextEqualTo("Аварійні відключення")).assertExists() }
        widget(DpSize(179.dp, 202.dp), card(noticeAt = noticeAt)) { onNode(hasTextEqualTo("Аварійні відключення")).assertDoesNotExist() }
    }

    @Test
    fun noticeWithNoOutageAheadKeepsTheShortWords() =
        widget(SmallSize, card(today = emptyList(), noticeAt = noticeAt)) {
            onNode(hasTextEqualTo("Світло є")).assertExists()
            onNode(isImage and hasContentDescriptionEqualTo("Аварійні відключення")).assertExists()
        }

    @Test
    fun noticeDoesNotChangeTheLayout() {
        fun days(
            size: DpSize,
            card: PlaceCard,
        ) = inflate(size, card).words().filter { it in listOf(card.today.description, card.tomorrow.description) }

        for (height in 140..175 step 5) {
            for (at in listOf(now, evening)) {
                val size = DpSize(179.dp, height.dp)
                val without = days(size, card(tomorrow = HOME_TOMORROW, at = at))
                assertEquals(without, days(size, card(tomorrow = HOME_TOMORROW, at = at, noticeAt = noticeAt)), "at $height dp, $at")
            }
        }
    }

    @Test
    fun deletedPlaceShowsMessage() =
        widget(MediumSize, card = null) {
            onNode(hasTextEqualTo("Місце видалено")).assertExists()
        }

    @Test
    fun widgetWithoutAPlaceAsksForOne() =
        widget(MediumSize, card = null, setup = Intent()) {
            onNode(hasTextEqualTo("Оберіть місце")).assertExists()
            onNode(hasTextEqualTo("Місце видалено")).assertDoesNotExist()
        }

    @Test
    fun placeThatIsGoneIsCalledDeletedAndNotAskedFor() =
        widgetOf({ 1 }, first = 1L to null, cards = { flowOf(null) }) {
            onNode(hasTextEqualTo("Місце видалено")).assertExists()
            onNode(hasTextEqualTo("Оберіть місце")).assertDoesNotExist()
        }

    @Test
    fun newlyChosenPlaceIsNotCalledDeletedWhileItsCardLoads() {
        var placeId by mutableStateOf<Long?>(null)
        val loading = MutableSharedFlow<PlaceCard?>()
        widgetOf({ placeId }, first = null to null, cards = { if (it == null) flowOf(null) else loading }) {
            awaitIdle()
            placeId = 1
            awaitIdle()
            onNode(hasTextEqualTo("Місце видалено")).assertDoesNotExist()
            onNode(hasTextEqualTo("Оберіть місце")).assertExists()
        }
    }

    @Test
    fun newlyChosenPlaceIsShownOnceItsCardIsLoaded() {
        var placeId by mutableStateOf<Long?>(null)
        val loaded = MutableSharedFlow<PlaceCard?>(replay = 1)
        widgetOf({ placeId }, first = null to null, cards = { if (it == null) flowOf(null) else loaded }) {
            awaitIdle()
            placeId = 1
            awaitIdle()
            loaded.tryEmit(card())
            awaitIdle()
            onNode(hasTextEqualTo("Дім · 3.1")).assertExists()
            onNode(hasTextEqualTo("Оберіть місце")).assertDoesNotExist()
        }
    }

    @Test
    fun runningSessionFollowsAChangeOfTheLanguage() {
        val widget =
            object : GlanceAppWidget() {
                override val sizeMode: SizeMode = SizeMode.Exact

                override suspend fun provideGlance(
                    context: Context,
                    id: GlanceId,
                ) = provideContent { PlaceWidgetOf(1, first = 1L to card(), cards = { flow { emit(card()) } }, setup = Intent()) }
            }
        runBlocking {
            withTimeout(10.seconds) {
                val updates =
                    widget
                        .runComposition(context, sizes = listOf(PixelMediumSize))
                        .map {
                            it.apply(context, FrameLayout(context)).words()
                        }.produceIn(this)
                val ukrainian = listOf("до 16:30", "Сьогодні", "Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00")
                val english = listOf("until 16:30", "Today", "Today no power from 06:00 to 09:30 and from 16:30 to 20:00")
                assertTrue(updates.receive().containsAll(ukrainian))

                RuntimeEnvironment.setQualifiers("+en")
                context.onConfigurationChanged(context.resources.configuration)

                do {
                    val words = updates.receive()
                } while (!words.containsAll(english))
                updates.cancel()
            }
        }
    }

    @Test
    fun offHasItsOwnGlyphAndWords() =
        widget(SmallSize, card(at = now + 4.hours)) {
            onNode(hasTextEqualTo("до 20:00")).assertExists()
            onNode(isImage).assert(hasContentDescriptionEqualTo("Світла немає")).assert(showsDrawable(R.drawable.ic_widget_bolt_off))
        }

    @Test
    fun onGlyphIsTheBolt() =
        widget(SmallSize, card()) {
            onNode(isImage).assert(showsDrawable(R.drawable.ic_widget_bolt))
        }

    @Test
    fun powerWithNoOutageAheadSaysSoOnce() =
        widget(SmallSize, card(today = emptyList())) {
            // The state stands where a time would, at the size of one.
            onNode(hasTextEqualTo("Світло є")).assert(hasFontSize(19.sp))
            // The words stand beside the glyph, so the glyph does not repeat them to a screen reader.
            onNode(hasContentDescriptionEqualTo("Світло є")).assertDoesNotExist()
        }

    @Test
    fun tomorrowStandsApartFromTheTime() =
        widget(MediumSize, card(tomorrow = HOME_TOMORROW, at = evening)) {
            onNode(hasTextEqualTo("до 03:30")).assert(hasFontSize(30.sp))
            onNode(hasTextEqualTo("завтра")).assert(hasFontSize(13.sp))
        }

    @Test
    fun narrowestWidgetKeepsTheTimeAndItsDay() =
        widget(LeastSize, card(tomorrow = HOME_TOMORROW, at = evening)) {
            onNode(hasTextEqualTo("до 03:30")).assert(hasFontSize(19.sp))
            onNode(hasTextEqualTo("завтра")).assertExists()
            // Two cells in a landscape row have no room for a third line, and the name is the one that gives way.
            onNode(hasTextEqualTo("Дім · 3.1")).assertDoesNotExist()
        }

    @Test
    fun widgetWithoutRoomForTheNameNamesThePlaceToAScreenReader() =
        widget(LeastSize, card(tomorrow = HOME_TOMORROW, at = evening)) {
            onNode(hasTextEqualTo("Дім · 3.1")).assertDoesNotExist()
            onNode(isImage).assert(hasContentDescriptionEqualTo("Дім · 3.1, Світло є"))
        }

    @Test
    fun widgetWithoutRoomForTheNameOrAGlyphNamesThePlaceInItsWords() {
        RuntimeEnvironment.setFontScale(2f)
        widget(LeastSize, card(today = null)) {
            onNode(hasTextEqualTo("Дім · 3.1")).assertDoesNotExist()
            onNode(hasTextEqualTo("Графік невідомий")).assert(hasContentDescriptionEqualTo("Дім · 3.1, Графік невідомий"))
        }
    }

    @Test
    fun narrowestWidgetNamesThePlaceByDay() =
        widget(LeastSize, card()) {
            onNode(hasTextEqualTo("Дім · 3.1")).assertExists()
            // A row of 51 dp has room for both lines once the time gives up one sp.
            onNode(hasTextEqualTo("до 16:30")).assert(hasFontSize(18.sp))
        }

    @Test
    fun lowWidgetFallsBackToText() =
        // Four cells by two in landscape: wide enough for a bar, and too low for one under the status line.
        widget(DpSize(553.dp, 117.dp), card()) {
            onNode(hasTextEqualTo("до 16:30")).assert(hasFontSize(19.sp))
            onAllNodes(isBitmap).assertCountEquals(0)
        }

    @Test
    fun largeTextFallsBackToFewerLines() {
        RuntimeEnvironment.setFontScale(2f)
        widget(MediumSize, card()) {
            onNode(hasTextEqualTo("до 16:30")).assertExists()
            onAllNodes(isBitmap).assertCountEquals(0)
        }
        widget(LargeSize, card()) {
            onNode(isBitmap and hasContentDescriptionEqualTo("Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00")).assertExists()
            onNode(hasTextEqualTo("Завтра")).assertDoesNotExist()
        }
    }

    @Test
    fun twoCellsWithHeightHaveABar() =
        widget(DpSize(179.dp, 202.dp), card()) {
            onNode(isBitmap and hasContentDescriptionEqualTo("Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00")).assertExists()
        }

    @Test
    fun layoutIsTheSameByDayAndInTheEvening() {
        // The day's name takes a line of its own under the time here, and by day that line stays empty.
        for (height in 140..175 step 5) {
            val size = DpSize(179.dp, height.dp)
            val byDay = inflate(size, card(tomorrow = HOME_TOMORROW)).bitmaps()
            val inTheEvening = inflate(size, card(tomorrow = HOME_TOMORROW, at = evening)).bitmaps()
            assertEquals(byDay, inTheEvening, "at $height dp")
        }
    }

    /** Before Android 14 every text grows by the whole font scale, which from there on large text does not. */
    @Test
    @Config(sdk = [30])
    fun nothingIsCutAtTheLargestFontScaleBeforeAndroid14() = assertNothingIsCut(fontScales = listOf(2f))

    @Test
    fun nothingIsCutAtAnySizeOrFontScale() = assertNothingIsCut(fontScales = listOf(1f, 1.15f, 1.3f, 1.5f, 2f))

    private fun assertNothingIsCut(fontScales: List<Float>) {
        val cuts = mutableListOf<String>()
        for (language in listOf("uk", "en")) {
            for (fontScale in fontScales) {
                RuntimeEnvironment.setQualifiers("+$language")
                RuntimeEnvironment.setFontScale(fontScale)
                val states =
                    mapOf(
                        "on" to card(),
                        "on until tomorrow" to card(tomorrow = HOME_TOMORROW, at = evening),
                        "off" to card(at = now + 4.hours),
                        "off past midnight" to
                            card(today = listOf(TimeRange(1290, 1440)), tomorrow = listOf(TimeRange(0, 120)), at = evening + 1.hours),
                        "no outage ahead" to card(today = emptyList()),
                        "none announced" to khersonCard(),
                        "four outages" to card(today = FourOutages, tomorrow = FourOutages),
                        "unknown" to card(today = null),
                        "emergency" to card(today = null, todayEmergency = true, tomorrowEmergency = true),
                        "notice" to card(noticeAt = noticeAt),
                        "notice until tomorrow" to card(tomorrow = HOME_TOMORROW, at = evening, noticeAt = noticeAt),
                        "notice, off" to card(at = now + 4.hours, noticeAt = noticeAt),
                        "notice, no outage ahead" to card(today = emptyList(), noticeAt = noticeAt),
                        "deleted" to null,
                    )
                for ((state, card) in states) {
                    for (size in Sizes) {
                        val widget = inflate(size, card).also { it.layOut(size) }
                        cuts += widget.cuts().map { "$language ×$fontScale, $state, ${size.width} × ${size.height}: $it" }
                    }
                }
                for (size in Sizes) {
                    val widget = inflate(size, card = null, setup = Intent()).also { it.layOut(size) }
                    cuts += widget.cuts().map { "$language ×$fontScale, no place, ${size.width} × ${size.height}: $it" }
                }
            }
        }
        assertEquals(emptyList(), cuts)
    }

    @Test
    fun placeholderOfTomorrowTakesTwoLinesInANarrowWidget() {
        val size = DpSize(179.dp, 310.dp)
        val placeholder = inflate(size, card()).also { it.layOut(size) }.textView("Графік на завтра ще не опубліковано")

        // On one line the words would have to be under 9 dp. On two they give up half an sp of their 12.5.
        assertEquals(2, placeholder.maxLines)
        assertEquals(2, placeholder.lineCount)
        assertEquals(12f, placeholder.textSize / context.resources.displayMetrics.density)
    }

    @Test
    fun providerSetsNoLargestSize() {
        val info = context.resources.getXml(R.xml.place_widget_info)
        while (info.next() != XmlPullParser.START_TAG) Unit

        // A home screen counts a largest size in its own cells. The sizing guide's four cells, 276 dp, are three of a
        // Pixel's, so with that width the widget could not be four cells wide there.
        for (attribute in listOf("maxResizeWidth", "maxResizeHeight")) {
            assertEquals(null, info.getAttributeValue("http://schemas.android.com/apk/res/android", attribute), attribute)
        }
    }

    @Test
    @Config(sdk = [30])
    fun beforeAndroid12TheSurfaceKeepsTheThemeOfItsText() {
        for ((updatedIn, shownIn, colors) in listOf(Triple("notnight", "night", LightColors), Triple("night", "notnight", DarkColors))) {
            RuntimeEnvironment.setQualifiers("+$updatedIn")
            val update = update(MediumSize, card())
            // The home screen changes its theme, and shows what it has until the widget's next update.
            RuntimeEnvironment.setQualifiers("+$shownIn")
            val widget = update.apply(context, FrameLayout(context)).also { it.layOut(MediumSize) }
            val picture = Bitmap.createBitmap(widget.width, widget.height, Bitmap.Config.ARGB_8888).also { widget.draw(Canvas(it)) }

            assertEquals(colors.ink.toArgb(), widget.textView(PlaceName).currentTextColor, "the name, updated in $updatedIn")
            // A point in the side padding, half way down: on the surface, clear of its corners and of everything on it.
            assertEquals(colors.bg.toArgb(), picture.getPixel(px(10.dp), widget.height / 2), "the surface, updated in $updatedIn")
        }
    }

    @Test
    fun tapOpensItsOwnPlace() {
        val homeWidget = inflate(MediumSize, card())
        // A widget of another place is built after it, as a home screen with two widgets has them.
        inflate(
            MediumSize,
            cards.card(PlaceDays(place(2, "Робота", "2.1"), WORK_TODAY, null), sync = null, now = now, sources = SourceList.BuiltIn),
        )

        homeWidget.firstClickable().performClick()

        val started = shadowOf(context).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals(1L, started.getLongExtra(MainActivity.EXTRA_PLACE_ID, -1))
    }

    @Test
    fun deletedPlaceOpensTheApp() {
        inflate(MediumSize, card = null).firstClickable().performClick()

        val started = shadowOf(context).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals(false, started.hasExtra(MainActivity.EXTRA_PLACE_ID))
    }

    @Test
    fun widgetWithoutAPlaceOpensItsSetup() {
        inflate(MediumSize, card = null, setup = setupIntent(context, appWidgetId = 7)).firstClickable().performClick()

        val started = shadowOf(context).nextStartedActivity
        assertEquals(WidgetConfigActivity::class.java.name, started.component?.className)
        assertEquals(7, started.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID))
    }

    @Test
    fun widget_small() = shoot("widget_small", SmallSize, card())

    @Test
    fun widget_small_off() = shoot("widget_small_off", SmallSize, card(at = now + 4.hours))

    @Test
    fun widget_small_unknown() = shoot("widget_small_unknown", SmallSize, card(today = null))

    @Test
    fun widget_small_emergency() = shoot("widget_small_emergency", SmallSize, card(today = null, todayEmergency = true))

    @Test
    fun widget_small_notice() = shoot("widget_small_notice", SmallSize, card(noticeAt = noticeAt))

    @Test
    fun widget_small_least_notice() = shoot("widget_small_least_notice", LeastSize, card(noticeAt = noticeAt))

    @Test
    fun widget_medium_notice() = shoot("widget_medium_notice", MediumSize, card(noticeAt = noticeAt))

    @Test
    fun widget_medium_two_cells_notice() =
        shoot(
            "widget_medium_two_cells_notice",
            DpSize(179.dp, 202.dp),
            card(tomorrow = HOME_TOMORROW, at = evening, noticeAt = noticeAt),
        )

    @Test
    fun widget_large_notice() = shoot("widget_large_notice", LargeSize, card(noticeAt = noticeAt))

    @Test
    fun widget_large_notice_font130() =
        shoot(
            "widget_large_notice_font130",
            DpSize(373.dp, 310.dp),
            card(tomorrow = HOME_TOMORROW, noticeAt = noticeAt),
            fontScale = 1.3f,
        )

    @Test
    fun widget_small_tomorrow() = shoot("widget_small_tomorrow", SmallSize, card(tomorrow = HOME_TOMORROW, at = evening))

    @Test
    fun widget_small_pixel_tomorrow() = shoot("widget_small_pixel_tomorrow", PixelSmallSize, card(tomorrow = HOME_TOMORROW, at = evening))

    @Test
    fun widget_small_least() = shoot("widget_small_least", LeastSize, card())

    @Test
    fun widget_small_least_tomorrow() = shoot("widget_small_least_tomorrow", LeastSize, card(tomorrow = HOME_TOMORROW, at = evening))

    @Test
    fun widget_small_font200() = shoot("widget_small_font200", SmallSize, card(tomorrow = HOME_TOMORROW, at = evening), fontScale = 2f)

    @Test
    fun widget_small_unset() = shoot("widget_small_unset", SmallSize, card = null, setup = Intent())

    @Test
    fun widget_medium() = shoot("widget_medium", MediumSize, card())

    @Test
    fun widget_medium_off() = shoot("widget_medium_off", MediumSize, card(at = now + 4.hours))

    @Test
    fun widget_medium_unknown() = shoot("widget_medium_unknown", MediumSize, card(today = null))

    @Test
    fun widget_medium_emergency() = shoot("widget_medium_emergency", MediumSize, card(today = null, todayEmergency = true))

    @Test
    fun widget_medium_kherson() = shoot("widget_medium_kherson", MediumSize, khersonCard())

    @Test
    fun widget_large_kherson() = shoot("widget_large_kherson", LargeSize, khersonCard())

    @Test
    fun widget_medium_deleted() = shoot("widget_medium_deleted", MediumSize, card = null)

    @Test
    fun widget_medium_tomorrow() = shoot("widget_medium_tomorrow", MediumSize, card(tomorrow = HOME_TOMORROW, at = evening))

    @Test
    fun widget_medium_pixel() = shoot("widget_medium_pixel", PixelMediumSize, card())

    @Test
    fun widget_medium_two_cells() = shoot("widget_medium_two_cells", DpSize(179.dp, 202.dp), card(tomorrow = HOME_TOMORROW, at = evening))

    @Test
    fun widget_medium_pixel_font200() =
        shoot("widget_medium_pixel_font200", PixelMediumSize, card(tomorrow = HOME_TOMORROW, at = evening), fontScale = 2f)

    @Test
    fun widget_large() = shoot("widget_large", LargeSize, card())

    @Test
    fun widget_large_emergency() =
        shoot("widget_large_emergency", LargeSize, card(today = null, todayEmergency = true, tomorrowEmergency = true))

    @Test
    fun widget_large_tomorrow() = shoot("widget_large_tomorrow", LargeSize, card(tomorrow = HOME_TOMORROW))

    @Test
    fun widget_large_font130() = shoot("widget_large_font130", DpSize(373.dp, 310.dp), card(tomorrow = HOME_TOMORROW), fontScale = 1.3f)

    @Test
    fun widget_large_font200() = shoot("widget_large_font200", DpSize(373.dp, 310.dp), card(tomorrow = HOME_TOMORROW), fontScale = 2f)

    /** The card of «Дім» at [at], with [today]'s and [tomorrow]'s ranges; null ranges are a day whose schedule is unknown or under emergency. */
    private fun card(
        today: List<TimeRange>? = HOME_TODAY,
        tomorrow: List<TimeRange>? = null,
        at: Instant = now,
        place: Place = home,
        todayEmergency: Boolean = false,
        tomorrowEmergency: Boolean = false,
        noticeAt: LocalDateTime? = null,
    ): PlaceCard =
        cards.card(
            PlaceDays(place, today, tomorrow, null, todayEmergency, tomorrowEmergency, noticeAt),
            sync = null,
            now = at,
            sources = SourceList.BuiltIn,
        )

    /** A card of a source that announces outages late, on a day with possible ones only. */
    private fun khersonCard(): PlaceCard {
        val possible = listOf(TimeRange(180, 360), TimeRange(720, 900), TimeRange(1260, 1440))
        val place = home.copy(sourceId = "kherson", groupId = "2.3")
        return cards.card(
            PlaceDays(place, emptyList(), emptyList(), todayPossible = possible, tomorrowPossible = possible),
            sync = null,
            now = now,
            sources = listOf(KhersonSource.INFO),
        )
    }

    /** Composes the widget of [card] at [size] and runs [assertions] on what it emits. */
    private fun widget(
        size: DpSize,
        card: PlaceCard?,
        setup: Intent? = null,
        assertions: GlanceAppWidgetUnitTest.() -> Unit,
    ) = runGlanceAppWidgetUnitTest(timeout = 10.seconds) {
        setContext(context)
        setAppWidgetSize(size)
        provideComposable { PlaceWidgetContent(card, setup) }
        assertions()
    }

    /**
     * Composes a medium widget as a session does, for the id that [placeId] gives at each moment and with the cards
     * that [cards] loads for an id, and runs [assertions] on what it emits. Glance's test reads what is emitted once,
     * at the first assertion, so a test changes what it means to before it asserts anything.
     */
    private fun widgetOf(
        placeId: () -> Long?,
        first: Pair<Long?, PlaceCard?>,
        cards: (Long?) -> Flow<PlaceCard?>,
        assertions: GlanceAppWidgetUnitTest.() -> Unit,
    ) = runGlanceAppWidgetUnitTest(timeout = 10.seconds) {
        setContext(context)
        setAppWidgetSize(MediumSize)
        provideComposable { PlaceWidgetOf(placeId(), first, cards, setup = Intent()) }
        assertions()
    }

    /** What an update of the widget of [card] at [size] sends to the home screen. */
    private fun update(
        size: DpSize,
        card: PlaceCard?,
        setup: Intent? = null,
    ): RemoteViews = runBlocking { GlanceRemoteViews().compose(context, size) { PlaceWidgetContent(card, setup) } }.remoteViews

    /** The views that a home screen builds from the widget of [card] at [size], in a parent of [size]. */
    private fun inflate(
        size: DpSize,
        card: PlaceCard?,
        parent: FrameLayout = FrameLayout(context),
        setup: Intent? = null,
    ): View = update(size, card, setup).apply(context, parent).also { parent.addView(it, px(size.width), px(size.height)) }

    /** Lays this widget out at [size], as a home screen does when it shows it. */
    private fun View.layOut(size: DpSize) {
        measure(
            View.MeasureSpec.makeMeasureSpec(px(size.width), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(px(size.height), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, px(size.width), px(size.height))
    }

    /**
     * Everything in this laid-out widget that a home screen would cut: a view that leaves the room its parent has
     * for it or is squeezed under the size it asks for, and text that is ellipsized or higher than its view. The
     * name of the place is the one text that may end in an ellipsis, because it can be of any length.
     */
    private fun View.cuts(): List<String> {
        val cuts = mutableListOf<String>()

        fun visit(view: View) {
            if (view.visibility != View.VISIBLE) return
            val what = if (view is TextView) "«${view.text}»" else view.javaClass.simpleName
            val parent = view.parent as? ViewGroup
            if (parent != null && view !== this) {
                val leaves =
                    view.left < parent.paddingLeft ||
                        view.top < parent.paddingTop ||
                        view.right > parent.width - parent.paddingRight ||
                        view.bottom > parent.height - parent.paddingBottom
                if (leaves) cuts += "$what leaves its parent"
            }
            val asked = view.layoutParams
            if (asked != null && (asked.width > view.width || asked.height > view.height)) cuts += "$what is squeezed"
            if (view is TextView && view.text.isNotEmpty()) {
                val lines = view.layout
                when {
                    lines == null || view.width == 0 || view.height == 0 -> {
                        cuts += "$what has no room"
                    }

                    (0 until lines.lineCount).any { lines.getEllipsisCount(it) > 0 } && view.text.toString() != PlaceName -> {
                        cuts +=
                            "$what is ellipsized"
                    }

                    lines.height > view.height - view.paddingTop - view.paddingBottom -> {
                        cuts += "$what is cut in height"
                    }
                }
            }
            (view as? ViewGroup)?.children?.forEach(::visit)
        }
        visit(this)
        return cuts
    }

    private fun View.textView(text: String): TextView =
        checkNotNull(textViews().firstOrNull { it.text.toString() == text }) { "the widget does not show «$text»" }

    /** Every text of this widget and every description it gives a screen reader. */
    private fun View.words(): List<String> =
        listOfNotNull((this as? TextView)?.text?.toString(), contentDescription?.toString()) +
            ((this as? ViewGroup)?.children?.flatMap { it.words() } ?: emptySequence())

    private fun View.textViews(): List<TextView> =
        listOfNotNull(this as? TextView) + ((this as? ViewGroup)?.children?.flatMap { it.textViews() } ?: emptySequence())

    /** How many pictures this widget draws itself: its day bars, lamp and wells. */
    private fun View.bitmaps(): Int =
        (if (id == R.id.place_widget_bitmap) 1 else 0) + ((this as? ViewGroup)?.children?.sumOf { it.bitmaps() } ?: 0)

    private fun View.firstClickable(): View = checkNotNull(clickable()) { "the widget has nothing to tap" }

    private fun View.clickable(): View? =
        if (hasOnClickListeners()) {
            this
        } else {
            (this as? ViewGroup)?.children?.firstNotNullOfOrNull {
                it.clickable()
            }
        }

    /**
     * Records the widget of [card] at [size] and [fontScale] in the light and the dark theme of the system, on
     * wallpaper.
     */
    private fun shoot(
        name: String,
        size: DpSize,
        card: PlaceCard?,
        fontScale: Float = 1f,
        setup: Intent? = null,
    ) {
        for ((theme, qualifier, wallpaper) in listOf(Triple("light", "notnight", LightWallpaper), Triple("dark", "night", DarkWallpaper))) {
            RuntimeEnvironment.setQualifiers("+$qualifier")
            RuntimeEnvironment.setFontScale(fontScale)
            val controller = Robolectric.buildActivity(Activity::class.java).setup()
            val activity = controller.get()
            val screen =
                FrameLayout(activity).apply {
                    setBackgroundColor(wallpaper)
                    setPadding(px(Margin), px(Margin), px(Margin), px(Margin))
                }
            inflate(size, card, screen, setup)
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

        val LargeSize = DpSize(332.dp, 249.dp)

        /** Two cells by one, and four by two, of a Pixel's home screen in portrait. */
        val PixelSmallSize = DpSize(179.dp, 93.dp)
        val PixelMediumSize = DpSize(373.dp, 202.dp)

        /** The smallest widget of Android's sizing guide: two cells wide in portrait and one row high in landscape. */
        val LeastSize = DpSize(130.dp, 51.dp)

        /** Sizes from the smallest cells to a tablet's, for the check that nothing is cut. */
        val Sizes =
            listOf(LeastSize, DpSize(130.dp, 102.dp), DpSize(269.dp, 51.dp), SmallSize, PixelSmallSize, DpSize(150.dp, 150.dp)) +
                listOf(DpSize(179.dp, 202.dp), DpSize(179.dp, 310.dp), DpSize(277.dp, 117.dp), DpSize(277.dp, 202.dp), MediumSize) +
                listOf(
                    DpSize(553.dp, 117.dp),
                    PixelMediumSize,
                    LargeSize,
                    DpSize(277.dp, 310.dp),
                    DpSize(373.dp, 310.dp),
                    DpSize(700.dp, 420.dp),
                )

        /** A day of four outages, whose ranges in words are too long for the line of a day's label on most phones. */
        val FourOutages = listOf(TimeRange(0, 180), TimeRange(390, 600), TimeRange(810, 1020), TimeRange(1230, 1440))

        const val PlaceName = "Дім · 3.1"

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

        fun hasFontSize(size: TextUnit) =
            GlanceNodeMatcher<MappedNode>("is set at $size") { (it.value.emittable as? EmittableText)?.style?.fontSize == size }
    }
}
