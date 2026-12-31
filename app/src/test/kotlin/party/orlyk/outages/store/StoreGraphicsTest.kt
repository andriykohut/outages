package party.orlyk.outages.store

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import party.orlyk.outages.R
import party.orlyk.outages.core.api.PushType
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.toKyivInstant
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.db.GroupDay
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.db.Place
import party.orlyk.outages.data.db.SourceSync
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.place
import party.orlyk.outages.testing.pushPayload
import party.orlyk.outages.text.DayLabel
import party.orlyk.outages.text.dateHeader
import party.orlyk.outages.ui.screens.GroupScreen
import party.orlyk.outages.ui.screens.MainScreen
import party.orlyk.outages.ui.screens.PlaceScreen
import party.orlyk.outages.ui.state.MainUiState
import party.orlyk.outages.ui.state.PlaceCard
import party.orlyk.outages.ui.state.PlaceCardFactory
import party.orlyk.outages.ui.state.PlaceDraft
import party.orlyk.outages.ui.state.PlaceFlowState
import party.orlyk.outages.ui.state.RegionOption
import party.orlyk.outages.ui.theme.OutagesTheme
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Writes what `store/make.sh` builds the Google Play graphics from, into the directory that the environment variable
 * STORE_GRAPHICS_DIR names: four screens of the app, the launcher icon as Play shows it, and the same sample data as a
 * database and a push. The script gives those two to the app on an emulator, for the pictures of the alert of a changed
 * schedule, of the widget and of the warning before an outage.
 *
 * Without that variable the whole class is skipped, so an ordinary test run writes nothing. Nothing is compared
 * either: the goldens of the other screenshot tests are the visual contract.
 *
 * The sample data is the mockups' day, 16 December 2026, in Ukrainian. A screen is drawn as the script's emulator
 * shows one: 360 dp wide at 3 px per dp, 800 dp high, with the room of that emulator's system bars left free.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "uk-w360dp-h800dp-xxhdpi")
class StoreGraphicsTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val cards = PlaceCardFactory(context.resources)
    private val loe = LoeSource.INFO

    private val home = place(1, "Дім", "3.1", createdAt = at(8, 0))
    private val work = place(2, "Робота", "2.1", createdAt = at(8, 0))

    @Test
    fun main() = shoot("main") { Main(at(14, 5), tomorrowPublished = false) }

    @Test
    fun main_dark() = shoot("main_dark", dark = true) { Main(at(20, 25), tomorrowPublished = true) }

    @Test
    fun place() =
        shoot("place") {
            PlaceScreen(card(home, HOME_TODAY, HOME_TOMORROW, at(17, 40)), onBack = {}, onEdit = {}, onShowPossible = {}, onHistory = {})
        }

    @Test
    fun group() =
        shoot("group") {
            GroupScreen(groupState(at(14, 5)), onBack = {}, onGroup = {}, onNext = {})
        }

    /** The launcher icon as Google Play asks for it: 512 px square and full-bleed, at a launcher's scale. */
    @Test
    fun icon() {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        // The layers of an adaptive icon reach past the part a launcher shows by this fraction of it on every side.
        val overhang = (IconSize * AdaptiveIconDrawable.getExtraInsetFraction()).toInt()
        val bitmap = Bitmap.createBitmap(IconSize, IconSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        for (layer in listOf(icon.background, icon.foreground)) {
            layer.setBounds(-overhang, -overhang, IconSize + overhang, IconSize + overhang)
            layer.draw(canvas)
        }
        file("icon.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * The app's database as it is until the day's schedule changes: both places and their groups' schedules of today as
     * first published, with home's evening outage half an hour later than in the other pictures. Once the app has taken
     * [change] in, it holds the data of the other pictures. Room writes it without a write-ahead log, so `outages.db`
     * alone is the whole database.
     */
    @Test
    fun database() {
        val file = file("outages.db").apply { delete() }
        val database =
            Room
                .databaseBuilder<OutagesDatabase>(context, file.path)
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                .build()
        runBlocking {
            listOf(home, work).forEach { database.placeDao().insert(it) }
            listOf(home to HomeFirstPublished, work to WORK_TODAY).forEach { (place, ranges) ->
                val published = Day.minus(1, DateTimeUnit.DAY).atTime(20, 0)
                database.groupDayDao().upsert(GroupDay(place.sourceId, Day, place.groupId, ranges, published, at(8, 0)))
            }
            // Three minutes before the warning of the outage at 16:30, the emulator's only picture with a screen of the app.
            database.sourceSyncDao().upsert(SourceSync(loe.id, checkedAt = at(15, 57)))
        }
        database.close()
    }

    /** The push that moves home's evening outage to where the other pictures have it, as the debug build's receiver takes it. */
    @Test
    fun change() {
        val push = pushPayload(PushType.SCHEDULE_CHANGED, Day, Day.atTime(13, 38), HOME_TODAY, previous = HomeFirstPublished)
        file("change.json").writeText(push.toData().values.single())
    }

    @Composable
    private fun Main(
        now: Instant,
        tomorrowPublished: Boolean,
    ) {
        val places =
            listOf(
                card(home, HOME_TODAY, HOME_TOMORROW.takeIf { tomorrowPublished }, now),
                card(work, WORK_TODAY, emptyList<TimeRange>().takeIf { tomorrowPublished }, now),
            )
        val today = cards.dayView(DayLabel.TODAY, HOME_TODAY, now)
        MainScreen(
            MainUiState(
                dateHeader = context.resources.dateHeader(Day),
                sourceLines = places.map { it.sourceLine }.distinct(),
                places = places,
                loaded = true,
                nowMinute = checkNotNull(today.nowMinute),
                nowLabel = checkNotNull(today.nowLabel),
            ),
            onPlace = {},
            onReorder = {},
            onAddPlace = {},
            onSettings = {},
        )
    }

    /** A card as the app builds it at [now], from a source that was checked three minutes before. */
    private fun card(
        place: Place,
        today: List<TimeRange>,
        tomorrow: List<TimeRange>?,
        now: Instant,
    ): PlaceCard = cards.card(PlaceDays(place, today, tomorrow), SourceSync(loe.id, checkedAt = now - 3.minutes), now, SourceList.BuiltIn)

    /** The second step of adding the first place at [now], as the view model derives it once group 3.1 is chosen. */
    private fun groupState(now: Instant) =
        PlaceFlowState(
            regions = listOf(RegionOption(loe.id, loe.region, loe.name)),
            draft =
                PlaceDraft(
                    placeId = null,
                    name = home.name,
                    sourceId = loe.id,
                    groupId = home.groupId,
                    changeAlerts = true,
                    headsUpMinutes = 30,
                    powerBackAlerts = false,
                    countdown = false,
                ),
            groups = loe.groups,
            regionLine = "${loe.region} · ${loe.name}",
            groupPreview = cards.dayView(DayLabel.TODAY, HOME_TODAY, now),
            groupLine = "${home.groupId} · ${loe.name}",
            headsUpText = "30 хв",
            canDecrease = true,
            canIncrease = true,
            canSave = true,
            isNew = true,
        )

    /** Writes [screen] as `<name>.png`, in the dark theme if [dark]. */
    private fun shoot(
        name: String,
        dark: Boolean = false,
        screen: @Composable () -> Unit,
    ) {
        compose.setContent {
            OutagesTheme(dark = dark) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(OutagesTheme.colors.bg)
                        .padding(top = StatusBar, bottom = NavigationBar),
                ) { screen() }
            }
        }
        // Recorded whatever the build's roborazzi.test.* properties say: these pictures have no golden to verify.
        compose.onRoot().captureRoboImage(file("$name.png").path, RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    private fun file(name: String) = File(checkNotNull(directory), name)

    companion object {
        /** The mockups' day. */
        private val Day = LocalDate(2026, 12, 16)

        /** The heights of the system bars of the script's emulator. */
        private val StatusBar = 45.dp
        private val NavigationBar = 24.dp

        private const val IconSize = 512

        /** Home's day before [change]: [HOME_TODAY] with the evening outage half an hour later. */
        private val HomeFirstPublished = listOf(HOME_TODAY[0], TimeRange(1020, 1230))

        private val directory: String? = System.getenv("STORE_GRAPHICS_DIR")

        /** The instant of the wall-clock time [hour]:[minute] in Kyiv on [Day]. */
        private fun at(
            hour: Int,
            minute: Int,
        ): Instant = Day.atTime(hour, minute).toKyivInstant()

        @BeforeClass
        @JvmStatic
        fun onlyForTheScript() = assumeTrue("STORE_GRAPHICS_DIR is not set", directory != null)
    }
}
