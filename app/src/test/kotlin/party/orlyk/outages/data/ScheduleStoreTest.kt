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
import party.orlyk.outages.core.api.PushType
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.loe.LoeScheduleParser
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.db.SourceSync
import party.orlyk.outages.data.db.knownRanges
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.inMemoryDatabase
import party.orlyk.outages.testing.pushPayload
import party.orlyk.outages.testing.version
import kotlin.test.assertEquals
import kotlin.test.assertNull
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

    private fun emergency(
        date: LocalDate,
        publishedAt: LocalDateTime,
    ): GroupSchedule = version(date, publishedAt, emergency = setOf("3.1")).groupSchedules().single()

    @Test
    fun firstScheduleOfADayIsFirstPublished() =
        runTest {
            val today = home(d, p1, HOME_TODAY)
            val tomorrow = home(nextDay, p1, HOME_TODAY)

            assertEquals(
                listOf(AppliedChange.FirstPublished(today), AppliedChange.FirstPublished(tomorrow)),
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

    @Test
    fun emergencyThatReplacesHoursReportsThem() =
        runTest {
            store.apply(listOf(home(d, p1, HOME_TODAY)))
            val replaced = emergency(d, p2)

            assertEquals(listOf(AppliedChange.Changed(replaced, old = HOME_TODAY)), store.apply(listOf(replaced)))
            val stored = store.daysFrom(d).single()
            assertEquals(true, stored.emergency)
            assertEquals(emptyList(), stored.ranges)
            assertNull(stored.knownRanges)
        }

    @Test
    fun hoursThatReplaceEmergencyReportNoOldRanges() =
        runTest {
            store.apply(listOf(emergency(d, p1)))
            val back = home(d, p1, emptyList())

            assertEquals(listOf(AppliedChange.Changed(back, old = null)), store.apply(listOf(back)))
            assertEquals(emptyList(), store.daysFrom(d).single().knownRanges)
        }

    @Test
    fun emergencyAfterEmergencyIsSilent() =
        runTest {
            store.apply(listOf(emergency(d, p1)))

            assertEquals(emptyList(), store.apply(listOf(emergency(d, p2))))
        }

    @Test
    fun firstRowUnderEmergencyIsFirstPublished() =
        runTest {
            val today = emergency(d, p1)

            assertEquals(listOf(AppliedChange.FirstPublished(today)), store.apply(listOf(today)))
        }

    @Test
    fun emergencyThatGoesOnIntoANewDayIsSilent() =
        runTest {
            store.apply(listOf(emergency(d, p1)))

            assertEquals(emptyList(), store.apply(listOf(emergency(nextDay, p2))))
            assertEquals(listOf(true, true), store.daysFrom(d).map { it.emergency })
        }

    @Test
    fun emergencyOfTwoDaysThatArriveTogetherIsReportedOnce() =
        runTest {
            val today = emergency(d, p1)

            assertEquals(listOf(AppliedChange.FirstPublished(today)), store.apply(listOf(today, emergency(nextDay, p1))))
        }

    @Test
    fun aVersionStoresItsHoursAndItsGroupsUnderEmergency() =
        runTest {
            store.apply(version(d, p1, "3.1" to HOME_TODAY, emergency = setOf("2.1")).groupSchedules())

            val stored = store.daysFrom(d).associate { it.groupId to it.knownRanges }
            assertEquals(mapOf("3.1" to HOME_TODAY, "2.1" to null), stored)
        }

    /** The groups with a stored row for [d], each with its hours or null under emergency. */
    private suspend fun storedGroups() = store.daysFrom(d).filter { it.date == d }.associate { it.groupId to it.knownRanges }

    @Test
    fun aGroupThatWaitsLosesItsEmergencySilently() =
        runTest {
            store.apply(version(d, p1, emergency = setOf("3.1", "2.1", "1.1")).groupSchedules())
            store.apply(version(nextDay, p1, emergency = setOf("3.1")).groupSchedules())
            val answer = version(d, p2, "2.1" to moved, emergency = setOf("1.1"))

            val reported = store.applyVersions(listOf(answer))

            assertEquals(listOf(AppliedChange.Changed(GroupSchedule("loe", "2.1", d, p2, moved), old = null)), reported)
            assertEquals(mapOf("2.1" to moved, "1.1" to null), storedGroups())
            assertEquals(listOf("3.1"), store.daysFrom(nextDay).map { it.groupId })
        }

    @Test
    fun aDayThatWaitsClearsOnlyItsOwnSource() =
        runTest {
            store.apply(version(d, p1, emergency = setOf("3.1")).groupSchedules())
            store.apply(version(d, p1, emergency = setOf("3.1"), sourceId = "other").groupSchedules())

            assertEquals(emptyList(), store.applyVersions(listOf(version(d, p1))))

            assertEquals(listOf("other"), store.daysFrom(d).map { it.sourceId })
        }

    @Test
    fun aLaterEmergencyStaysWhenAnOlderAnswerWaits() =
        runTest {
            val raised = LocalDateTime(2026, 12, 15, 21, 32, 0, 1_000_000)
            store.apply(listOf(emergency(d, raised)))

            store.applyVersions(listOf(version(d, p1)))
            assertEquals(mapOf("3.1" to null), storedGroups())

            store.applyVersions(listOf(version(d, raised)))
            assertEquals(emptyMap(), storedGroups())
        }

    @Test
    fun hoursStayWhenTheDayWaits() =
        runTest {
            store.apply(listOf(home(d, p1, HOME_TODAY)))

            assertEquals(emptyList(), store.applyVersions(listOf(version(d, p2))))

            assertEquals(mapOf("3.1" to HOME_TODAY), storedGroups())
        }

    @Test
    fun hoursAfterADayThatWaitedAreFirstPublished() =
        runTest {
            store.apply(listOf(emergency(nextDay, p1)))
            store.applyVersions(listOf(version(nextDay, p1)))
            val hours = version(nextDay, p2, "3.1" to HOME_TODAY)

            assertEquals(
                listOf(AppliedChange.FirstPublished(hours.groupSchedules().single())),
                store.applyVersions(listOf(hours)),
            )
        }

    @Test
    fun aNoticeIsReportedOnceAndItsEndNever() =
        runTest {
            val noticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30)
            val withNotice = home(d, noticeAt, HOME_TODAY).copy(emergencyNoticeAt = noticeAt)
            store.apply(listOf(home(d, p1, HOME_TODAY)))

            assertEquals(
                listOf(AppliedChange.Changed(withNotice, old = HOME_TODAY, noticeStarted = true)),
                store.apply(listOf(withNotice)),
            )
            assertEquals(noticeAt, store.daysFrom(d).single().emergencyNoticeAt)
            assertEquals(emptyList(), store.apply(listOf(withNotice)))

            assertEquals(emptyList(), store.apply(listOf(home(d, p2, HOME_TODAY))))
            assertNull(store.daysFrom(d).single().emergencyNoticeAt)
        }

    @Test
    fun aChangeOfOnlyThePossibleHoursIsStoredWithoutAReport() =
        runTest {
            store.apply(listOf(home(d, p1, HOME_TODAY)))

            for (possible in listOf(emptyList(), listOf(TimeRange(600, 720)), null)) {
                assertEquals(emptyList(), store.apply(listOf(home(d, p2, HOME_TODAY).copy(possible = possible))))
                assertEquals(possible, store.daysFrom(d).single().possible)
            }
        }

    @Test
    fun aVersionAndAPushCarryThePossibleHours() =
        runTest {
            val possible = listOf(TimeRange(600, 720))
            val expected = home(d, p1, HOME_TODAY).copy(possible = possible)
            val push = pushPayload(PushType.SCHEDULE_CHANGED, d, p1, HOME_TODAY, HOME_TODAY).copy(possible = possible)

            assertEquals(expected, version(d, p1, "3.1" to HOME_TODAY).copy(possible = mapOf("3.1" to possible)).groupSchedules().single())
            assertEquals(expected, push.groupSchedule())
        }

    @Test
    fun movedHoursUnderANoticeDoNotStartItAgain() =
        runTest {
            val noticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30)
            store.apply(listOf(home(d, noticeAt, HOME_TODAY).copy(emergencyNoticeAt = noticeAt)))
            val changed = home(d, p2, moved).copy(emergencyNoticeAt = noticeAt)

            assertEquals(listOf(AppliedChange.Changed(changed, old = HOME_TODAY)), store.apply(listOf(changed)))
        }

    @Test
    fun aVersionAndAPushCarryTheNotice() =
        runTest {
            val noticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30)
            val expected = home(d, noticeAt, HOME_TODAY).copy(emergencyNoticeAt = noticeAt)
            val push = pushPayload(PushType.SCHEDULE_CHANGED, d, noticeAt, HOME_TODAY, HOME_TODAY).copy(emergencyNoticeAt = noticeAt)

            assertEquals(expected, version(d, noticeAt, "3.1" to HOME_TODAY, emergencyNoticeAt = noticeAt).groupSchedules().single())
            assertEquals(expected, push.groupSchedule())
        }

    @Test
    fun anEmergencyPushIsStoredAsEmergency() =
        runTest {
            val push = pushPayload(PushType.SCHEDULE_CHANGED, d, p1, emptyList(), emergency = true)

            store.apply(listOf(push.groupSchedule()))

            assertEquals(true, store.daysFrom(d).single().emergency)
        }

    @Test
    fun anAnswerFromBeforeTheEmergencyDoesNotUndoIt() =
        runTest {
            val raisedOnce = LocalDateTime(2026, 12, 15, 21, 32, 0, 1_000_000)
            val raisedTwice = LocalDateTime(2026, 12, 15, 21, 32, 0, 2_000_000)
            val push = pushPayload(PushType.SCHEDULE_CHANGED, d, raisedOnce, emptyList(), emergency = true).groupSchedule()
            store.apply(listOf(home(d, p1, HOME_TODAY)))
            store.apply(listOf(push))

            assertEquals(emptyList(), store.apply(listOf(home(d, p1, HOME_TODAY))))
            assertEquals(true, store.daysFrom(d).single().emergency)

            store.apply(listOf(home(d, raisedTwice, HOME_TODAY)))

            assertEquals(emptyList(), store.apply(listOf(push)))
            assertEquals(HOME_TODAY, store.daysFrom(d).single().knownRanges)
        }
}
