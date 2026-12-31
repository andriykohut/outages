@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.ui.state

import android.app.Application
import android.content.res.Resources
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.LanguageStore
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.groupSchedules
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.MainDispatcherRule
import party.orlyk.outages.testing.SchedulerClock
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.changeLanguage
import party.orlyk.outages.testing.inMemoryDatabase
import party.orlyk.outages.testing.place
import party.orlyk.outages.testing.unreachableServer
import party.orlyk.outages.testing.version
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class MainViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val res: Resources get() = app.resources
    private val today = LocalDate(2026, 12, 16)
    private val tomorrow = LocalDate(2026, 12, 17)
    private val published = LocalDateTime(2026, 12, 16, 8, 0)

    private lateinit var db: OutagesDatabase

    @get:Rule
    val tmp = TemporaryFolder()

    private val sources by lazy {
        SourceList(
            PreferenceDataStoreFactory.create(
                scope = CoroutineScope(main.dispatcher),
                produceFile = { tmp.newFile("sources.preferences_pb") },
            ),
            unreachableServer(),
        )
    }

    private val settings by lazy {
        SettingsStore(
            PreferenceDataStoreFactory.create(
                scope = CoroutineScope(main.dispatcher),
                produceFile = { tmp.newFile("settings.preferences_pb") },
            ),
        )
    }

    @Before
    fun setUp() {
        db = inMemoryDatabase(main.dispatcher)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun clockAt(instant: String) = SchedulerClock(main.scheduler, Instant.parse(instant))

    private fun viewModel(clock: SchedulerClock) =
        MainViewModel(
            PlaceRepository(db, clock),
            ScheduleStore(db, clock),
            PlaceCardFactory(res),
            sources,
            settings,
            LanguageStore(app),
            clock,
            res,
        )

    @Test
    fun cardsInCreationOrder() =
        runTest {
            val clock = clockAt("2026-12-16T12:05:00Z")
            val store = ScheduleStore(db, clock)
            db.placeDao().insert(place(1, "Дім", "3.1"))
            db.placeDao().insert(place(2, "Робота", "2.1"))
            store.apply(version(today, published, "3.1" to HOME_TODAY, "2.1" to WORK_TODAY).groupSchedules())
            store.updateSync("loe") { it.copy(checkedAt = clock.now() - 3.minutes) }
            val viewModel = viewModel(clock)
            backgroundScope.launch { viewModel.state.collect {} }

            runCurrent()

            val state = viewModel.state.value
            assertTrue(state.loaded)
            assertEquals(listOf("Дім", "Робота"), state.places.map { it.name })
            assertEquals(listOf(HOME_TODAY, WORK_TODAY), state.places.map { it.today.ranges })
            assertEquals(listOf("Львівобленерго · оновлено 3 хв тому"), state.sourceLines)
        }

    @Test
    fun cardsFollowTheOrderThatIsSaved() =
        runTest {
            db.placeDao().insert(place(1, "Дім", "3.1"))
            db.placeDao().insert(place(2, "Робота", "2.1"))
            val viewModel = viewModel(clockAt("2026-12-16T12:05:00Z"))
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()

            viewModel.reorder(listOf(2, 1))
            runCurrent()

            assertEquals(
                listOf("Робота", "Дім"),
                viewModel.state.value.places
                    .map { it.name },
            )
        }

    @Test
    fun textsFollowAChangeOfTheLanguage() =
        runTest {
            val clock = clockAt("2026-12-16T12:05:00Z")
            db.placeDao().insert(place(1, "Дім", "3.1"))
            ScheduleStore(db, clock).apply(version(today, published, "3.1" to HOME_TODAY).groupSchedules())
            val viewModel = viewModel(clock)
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            assertEquals("Середа, 16 грудня", viewModel.state.value.dateHeader)

            app.changeLanguage("en")
            runCurrent()

            val state = viewModel.state.value
            assertEquals("Wednesday, 16 December", state.dateHeader)
            assertEquals(listOf("Львівобленерго · not updated yet"), state.sourceLines)
        }

    @Test
    fun dateHeaderIsKyivDate() =
        runTest {
            val viewModel = viewModel(clockAt("2026-12-16T22:30:00Z"))
            assertEquals("Четвер, 17 грудня", viewModel.state.value.dateHeader)
            backgroundScope.launch { viewModel.state.collect {} }

            runCurrent()

            assertTrue(viewModel.state.value.loaded)
            assertEquals("Четвер, 17 грудня", viewModel.state.value.dateHeader)
        }

    @Test
    fun nowIsKyivTimeEvenWithoutPlaces() =
        runTest {
            val viewModel = viewModel(clockAt("2026-12-16T12:05:00Z"))
            assertEquals(845 to "14:05", viewModel.state.value.let { it.nowMinute to it.nowLabel })
            backgroundScope.launch { viewModel.state.collect {} }

            advanceTimeBy(60.seconds)
            runCurrent()

            assertEquals(846 to "14:06", viewModel.state.value.let { it.nowMinute to it.nowLabel })
        }

    @Test
    fun theSwitchShowsPossibleOutagesOnEveryPlace() =
        runTest {
            val clock = clockAt("2026-12-16T12:05:00Z")
            val possible = listOf(TimeRange(600, 720))
            db.placeDao().insert(place(1, "Дім", "3.1"))
            db.placeDao().insert(place(2, "Робота", "2.1"))
            ScheduleStore(db, clock).apply(
                version(today, published, "3.1" to HOME_TODAY, "2.1" to WORK_TODAY)
                    .copy(possible = mapOf("3.1" to possible, "2.1" to possible))
                    .groupSchedules(),
            )
            val viewModel = viewModel(clock)
            backgroundScope.launch { viewModel.state.collect {} }

            fun shown() =
                viewModel.state.value.places
                    .map { it.possibleSwitch?.on to it.today.possible }

            runCurrent()
            assertEquals(List(2) { false to emptyList() }, shown())

            viewModel.setShowPossible(true)
            runCurrent()
            assertEquals(List(2) { true to possible }, shown())
            assertTrue(settings.current().showPossible)

            viewModel.setShowPossible(false)
            runCurrent()
            assertEquals(List(2) { false to emptyList() }, shown())
        }

    @Test
    fun cardIsNullOnlyForAMissingPlace() =
        runTest {
            val viewModel = viewModel(clockAt("2026-12-16T12:05:00Z"))
            val id = db.placeDao().insert(place(0, "Дім", "3.1"))

            assertEquals("Дім", viewModel.card(id).first()?.name)
            assertNull(viewModel.card(id + 1).first())
        }

    @Test
    fun rollsOverAtKyivMidnight() =
        runTest {
            val clock = clockAt("2026-12-16T21:59:00Z")
            val store = ScheduleStore(db, clock)
            db.placeDao().insert(place(1, "Дім", "3.1"))
            store.apply(version(today, published, "3.1" to HOME_TODAY).groupSchedules())
            store.apply(version(tomorrow, published, "3.1" to HOME_TOMORROW).groupSchedules())
            val viewModel = viewModel(clock)
            val seen = mutableListOf<MainUiState>()
            backgroundScope.launch { viewModel.state.toList(seen) }
            runCurrent()

            val before = viewModel.state.value
            assertEquals("Середа, 16 грудня", before.dateHeader)
            assertEquals(
                HOME_TODAY,
                before.places
                    .single()
                    .today.ranges,
            )
            assertEquals(
                HOME_TOMORROW,
                before.places
                    .single()
                    .tomorrow.ranges,
            )

            advanceTimeBy(60.seconds)
            runCurrent()

            val after = viewModel.state.value
            assertEquals("Четвер, 17 грудня", after.dateHeader)
            val card = after.places.single()
            assertEquals(HOME_TOMORROW, card.today.ranges)
            assertEquals(0, card.today.nowMinute)
            assertNull(card.tomorrow.ranges)
            assertEquals("Графік на завтра ще не опубліковано", card.tomorrow.text)
            // The new day's clock is never drawn against the old day's ranges.
            val mixed = seen.filter { it.dateHeader == after.dateHeader && it.places.any { card -> card.today.ranges == HOME_TODAY } }
            assertEquals(emptyList(), mixed)
        }
}
