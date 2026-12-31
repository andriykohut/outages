package party.orlyk.outages.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.inMemoryDatabase
import party.orlyk.outages.testing.version
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class PlaceRepositoryTest {
    private val clock = MutableClock(Instant.parse("2026-12-16T12:05:00Z"))
    private val today = LocalDate(2026, 12, 16)
    private val published = LocalDateTime(2026, 12, 16, 8, 0)

    private lateinit var db: OutagesDatabase
    private lateinit var repository: PlaceRepository

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        repository = PlaceRepository(db, clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun placeDaysDistinguishesUnknownFromEmpty() =
        runTest {
            val store = ScheduleStore(db, clock)
            store.apply(version(today, published, "3.1" to HOME_TODAY, "2.1" to emptyList()).groupSchedules())
            val home = repository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)
            val work = repository.add("Робота", "loe", "2.1", changeAlerts = true, headsUpMinutes = 30)
            val unknown = repository.add("Дача", "loe", "1.1", changeAlerts = true, headsUpMinutes = 30)

            val days = repository.placeDays(today).associateBy { it.place.id }

            assertEquals(HOME_TODAY, days.getValue(home).today)
            assertNull(days.getValue(home).tomorrow)
            assertEquals(emptyList(), days.getValue(work).today)
            assertNull(days.getValue(work).tomorrow)
            assertNull(days.getValue(unknown).today)
            assertNull(days.getValue(unknown).tomorrow)
        }

    @Test
    fun placeDaysFollowsTodayAndTomorrow() =
        runTest {
            val tomorrow = today.plus(1, DateTimeUnit.DAY)
            val store = ScheduleStore(db, clock)
            store.apply(version(today, published, "3.1" to HOME_TODAY, "2.1" to WORK_TODAY).groupSchedules())
            store.apply(version(tomorrow, published, "3.1" to HOME_TOMORROW).groupSchedules())
            repository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)

            val onToday = repository.observePlaceDays(today).first().single()
            val onTomorrow = repository.observePlaceDays(tomorrow).first().single()

            assertEquals(HOME_TODAY, onToday.today)
            assertEquals(HOME_TOMORROW, onToday.tomorrow)
            assertEquals(HOME_TOMORROW, onTomorrow.today)
            assertNull(onTomorrow.tomorrow)
        }

    @Test
    fun placeDaysKeepYesterday() =
        runTest {
            val store = ScheduleStore(db, clock)
            store.apply(version(today, published, "3.1" to HOME_TODAY).groupSchedules())
            store.apply(version(today.plus(1, DateTimeUnit.DAY), published, "3.1" to HOME_TOMORROW).groupSchedules())
            repository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)

            val tomorrow = today.plus(1, DateTimeUnit.DAY)

            assertEquals(HOME_TODAY, repository.placeDays(tomorrow).single().yesterday)
            assertEquals(
                HOME_TODAY,
                repository
                    .observePlaceDays(tomorrow)
                    .first()
                    .single()
                    .yesterday,
            )
            assertNull(repository.placeDays(today).single().yesterday)
        }

    @Test
    fun aDayUnderEmergencyHasNoRangesAndIsFlagged() =
        runTest {
            val tomorrow = today.plus(1, DateTimeUnit.DAY)
            val store = ScheduleStore(db, clock)
            store.apply(version(today, published, "2.1" to WORK_TODAY, emergency = setOf("3.1")).groupSchedules())
            store.apply(version(tomorrow, published, "3.1" to HOME_TOMORROW, emergency = setOf("2.1")).groupSchedules())
            repository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)
            repository.add("Робота", "loe", "2.1", changeAlerts = true, headsUpMinutes = 30)

            val (home, work) = repository.placeDays(today)

            assertNull(home.today)
            assertEquals(true, home.todayEmergency)
            assertEquals(HOME_TOMORROW, home.tomorrow)
            assertEquals(false, home.tomorrowEmergency)
            assertEquals(WORK_TODAY, work.today)
            assertEquals(false, work.todayEmergency)
            assertNull(work.tomorrow)
            assertEquals(true, work.tomorrowEmergency)
        }

    @Test
    fun todayHasTheNoticeOfItsGroup() =
        runTest {
            val noticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30)
            val store = ScheduleStore(db, clock)
            store.apply(version(today, noticeAt, "3.1" to HOME_TODAY, emergencyNoticeAt = noticeAt).groupSchedules())
            repository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)
            repository.add("Робота", "loe", "2.1", changeAlerts = true, headsUpMinutes = 30)

            assertEquals(listOf(noticeAt, null), repository.placeDays(today).map { it.todayNoticeAt })
            assertEquals(listOf(null, null), repository.placeDays(today.minus(1, DateTimeUnit.DAY)).map { it.todayNoticeAt })
        }

    @Test
    fun daysHaveThePossibleHoursOfTheirGroup() =
        runTest {
            val store = ScheduleStore(db, clock)
            val published = LocalDateTime(2026, 12, 16, 8, 0)
            val possible = listOf(TimeRange(600, 720))
            val hours = version(today, published, "3.1" to HOME_TODAY)
            store.apply(hours.copy(possible = mapOf("3.1" to possible)).groupSchedules())
            store.apply(hours.copy(date = today.plus(1, DateTimeUnit.DAY), possible = mapOf("3.1" to emptyList())).groupSchedules())
            repository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)
            repository.add("Робота", "loe", "2.1", changeAlerts = true, headsUpMinutes = 30)

            val days = repository.placeDays(today)

            assertEquals(listOf(possible, null), days.map { it.todayPossible })
            assertEquals(listOf(emptyList(), null), days.map { it.tomorrowPossible })
        }

    @Test
    fun placesInCreationOrder() =
        runTest {
            val first = repository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)
            val second = repository.add("Робота", "loe", "2.1", changeAlerts = false, headsUpMinutes = 15)
            clock.now += 1.minutes
            val third = repository.add("Дача", "loe", "1.1", changeAlerts = true, headsUpMinutes = 45)

            assertEquals(listOf(first, second, third), repository.places().map { it.id })
            assertEquals(listOf(first, second, third), repository.observePlaces().first().map { it.id })
            assertEquals(listOf("Дім", "Робота", "Дача"), repository.places().map { it.name })
            assertEquals(false, repository.place(second)?.changeAlerts)
            assertEquals(15, repository.place(second)?.headsUpMinutes)
            assertEquals(clock.now, repository.place(third)?.createdAt)
        }

    @Test
    fun reorderedPlacesKeepTheirOrderAndANewOneGoesLast() =
        runTest {
            val first = repository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)
            val second = repository.add("Робота", "loe", "2.1", changeAlerts = true, headsUpMinutes = 30)
            val third = repository.add("Дача", "loe", "1.1", changeAlerts = true, headsUpMinutes = 30)

            repository.reorder(listOf(third, first, second))
            repository.update(repository.place(third)!!.copy(name = "Батьки"))
            val fourth = repository.add("Гараж", "loe", "4.1", changeAlerts = true, headsUpMinutes = 30)

            assertEquals(listOf(third, first, second, fourth), repository.places().map { it.id })
            assertEquals(listOf(third, first, second, fourth), repository.observePlaces().first().map { it.id })
        }

    @Test
    fun updateReplacesThePlace() =
        runTest {
            val id = repository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)

            repository.update(repository.place(id)!!.copy(name = "Дача", groupId = "1.1"))

            assertEquals("Дача" to "1.1", repository.place(id)?.let { it.name to it.groupId })
        }

    @Test
    fun deleteRemoves() =
        runTest {
            val id = repository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)

            repository.delete(id)

            assertNull(repository.place(id))
            assertEquals(emptyList(), repository.places())
        }
}
