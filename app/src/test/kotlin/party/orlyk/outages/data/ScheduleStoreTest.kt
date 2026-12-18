package party.orlyk.outages.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.loe.LoeScheduleParser
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.db.SourceSync
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.inMemoryDatabase
import party.orlyk.outages.testing.version
import kotlin.test.assertEquals
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class ScheduleStoreTest {
    private val clock = MutableClock(Instant.parse("2026-12-16T12:05:00Z"))
    private val d = LocalDate(2026, 12, 16)
    private val nextDay = d.plus(1, DateTimeUnit.DAY)
    private val p1 = LocalDateTime(2026, 12, 15, 21, 32)
    private val p2 = LocalDateTime(2026, 12, 16, 14, 20)
    private val moved = listOf(TimeRange(360, 570), TimeRange(1020, 1230))

    private lateinit var db: OutagesDatabase
    private lateinit var store: ScheduleStore

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        store = ScheduleStore(db, clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun home(
        date: LocalDate,
        publishedAt: LocalDateTime,
        ranges: List<TimeRange>,
    ): GroupSchedule = version(date, publishedAt, "3.1" to ranges).groupSchedules().single()

    @Test
    fun firstApplyIsFirstPublishedWithoutPreviousDay() =
        runTest {
            val schedule = home(d, p1, HOME_TODAY)

            assertEquals(listOf(AppliedChange.FirstPublished(schedule, previousDayKnown = false)), store.apply(listOf(schedule)))
        }

    @Test
    fun tomorrowAfterTodayKnowsPreviousDay() =
        runTest {
            store.apply(listOf(home(d, p1, HOME_TODAY)))
            val tomorrow = home(nextDay, p1, HOME_TODAY)

            assertEquals(listOf(AppliedChange.FirstPublished(tomorrow, previousDayKnown = true)), store.apply(listOf(tomorrow)))
        }

    @Test
    fun firstApplyOfTwoDaysKnowsNoPreviousDay() =
        runTest {
            val today = home(d, p1, HOME_TODAY)
            val tomorrow = home(nextDay, p1, HOME_TODAY)

            assertEquals(
                listOf(
                    AppliedChange.FirstPublished(today, previousDayKnown = false),
                    AppliedChange.FirstPublished(tomorrow, previousDayKnown = false),
                ),
                store.apply(listOf(today, tomorrow)),
            )
        }

    @Test
    fun changedReportsOldRanges() =
        runTest {
            store.apply(listOf(home(d, p1, HOME_TODAY)))
            val changed = home(d, p2, moved)

            assertEquals(listOf(AppliedChange.Changed(changed, old = HOME_TODAY)), store.apply(listOf(changed)))
            assertEquals(moved, store.daysFrom(d).single().ranges)
        }

    @Test
    fun laterSameRangesIsSilent() =
        runTest {
            store.apply(listOf(home(d, p1, HOME_TODAY)))
            clock.now = Instant.parse("2026-12-16T12:20:00Z")

            assertEquals(emptyList(), store.apply(listOf(home(d, p2, HOME_TODAY))))
            val stored = store.daysFrom(d).single()
            assertEquals(p2, stored.publishedAt)
            assertEquals(clock.now, stored.receivedAt)
        }

    @Test
    fun olderPublishedAtIsIgnored() =
        runTest {
            store.apply(listOf(home(d, p2, moved)))

            assertEquals(emptyList(), store.apply(listOf(home(d, p1, HOME_TODAY))))
            val stored = store.daysFrom(d).single()
            assertEquals(moved, stored.ranges)
            assertEquals(p2, stored.publishedAt)
        }

    @Test
    fun sameChangeTwiceReportsOnce() =
        runTest {
            store.apply(listOf(home(d, p1, HOME_TODAY)))
            val changed = home(d, p2, moved)

            assertEquals(listOf(AppliedChange.Changed(changed, old = HOME_TODAY)), store.apply(listOf(changed)))
            assertEquals(emptyList(), store.apply(listOf(changed)))
        }

    @Test
    fun fullVersionReportsOnlyChangedGroups() =
        runTest {
            val groups = LoeScheduleParser.GROUPS.map { it to HOME_TODAY }.toTypedArray()
            store.apply(version(d, p1, *groups).groupSchedules())
            val updated = groups.map { (group, ranges) -> group to if (group == "3.1") moved else ranges }.toTypedArray()

            val reported = store.apply(version(d, p2, *updated).groupSchedules())

            assertEquals(listOf("3.1"), reported.map { it.schedule.groupId })
            assertEquals(listOf(AppliedChange.Changed::class), reported.map { it::class })
        }

    @Test
    fun rangesEndingAtMidnightRoundTrip() =
        runTest {
            val evening = listOf(TimeRange(1290, 1440))
            store.apply(listOf(home(d, p1, evening)))

            assertEquals(evening, store.daysFrom(d).single().ranges)
        }

    @Test
    fun pruneBeforeDeletes() =
        runTest {
            store.apply(listOf(home(LocalDate(2026, 12, 1), p1, HOME_TODAY), home(d, p1, HOME_TODAY)))

            assertEquals(1, store.pruneBefore(LocalDate(2026, 12, 9)))
            assertEquals(listOf(d), store.daysFrom(LocalDate(2026, 12, 1)).map { it.date })
        }

    @Test
    fun syncIsADefaultRowWhenAbsent() =
        runTest {
            assertEquals(SourceSync("loe"), store.sync("loe"))
        }

    @Test
    fun updateSyncPersistsTheTransform() =
        runTest {
            val checkedAt = Instant.parse("2026-12-16T12:00:00Z")

            store.updateSync("loe") { it.copy(checkedAt = checkedAt) }
            store.updateSync("loe") { it.copy(loeAttemptAt = clock.now) }

            val expected = SourceSync("loe", checkedAt = checkedAt, loeAttemptAt = clock.now)
            assertEquals(expected, store.sync("loe"))
            assertEquals(listOf(expected), store.observeSync().first())
        }
}
