package party.orlyk.outages.alarm

import kotlinx.datetime.LocalDateTime
import org.junit.Test
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.status.Outage
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.place
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/** The schedules are of 16 December 2026, when Kyiv is two hours ahead of UTC. */
class CountdownPlannerTest {
    private val home = place(7, "Дім", "3.1", countdown = true)
    private val evening = Outage(LocalDateTime(2026, 12, 16, 16, 30), LocalDateTime(2026, 12, 16, 20, 0))

    private fun days(
        today: List<TimeRange>?,
        tomorrow: List<TimeRange>? = null,
        yesterday: List<TimeRange>? = null,
    ) = listOf(PlaceDays(home, today, tomorrow, yesterday))

    private fun active(
        at: String,
        places: List<PlaceDays>,
        dismissed: Set<DismissedCountdown> = emptySet(),
    ) = CountdownPlanner.active(Instant.parse(at), places, dismissed)

    @Test
    fun startsAnHourBefore() {
        val days = days(HOME_TODAY)

        assertEquals(emptyList(), active("2026-12-16T13:29:59Z", days))
        assertEquals(listOf(Countdown(7, evening, started = false)), active("2026-12-16T13:30:00Z", days))
        assertEquals(listOf(Countdown(7, evening, started = true)), active("2026-12-16T14:30:00Z", days))
        assertEquals(emptyList(), active("2026-12-16T18:00:00Z", days))
    }

    @Test
    fun emergencyEndsTheCountdown() {
        val underEmergency = listOf(PlaceDays(home, null, null, todayEmergency = true))

        assertEquals(listOf(Countdown(7, evening, started = false)), active("2026-12-16T14:00:00Z", days(HOME_TODAY)))
        assertEquals(emptyList(), active("2026-12-16T14:00:00Z", underEmergency))
    }

    @Test
    fun onlyPlacesWithTheSwitchOn() {
        val off = listOf(PlaceDays(home.copy(countdown = false), HOME_TODAY, null))

        assertEquals(emptyList(), active("2026-12-16T15:00:00Z", off))
        assertNull(CountdownPlanner.nextChange(Instant.parse("2026-12-16T12:05:00Z"), off))
    }

    @Test
    fun nextChangeWalksThroughThePhases() {
        val phases =
            generateSequence(Instant.parse("2026-12-16T12:05:00Z")) { CountdownPlanner.nextChange(it, days(HOME_TODAY)) }

        assertEquals(
            listOf("2026-12-16T13:30:00Z", "2026-12-16T14:30:00Z", "2026-12-16T18:00:00Z"),
            phases.drop(1).map { it.toString() }.toList(),
        )
    }

    @Test
    fun outageAcrossMidnightStaysOne() {
        val late = listOf(TimeRange(1380, 1440))
        val early = listOf(TimeRange(0, 120))
        val end = LocalDateTime(2026, 12, 17, 2, 0)

        val before = active("2026-12-16T21:30:00Z", days(late, tomorrow = early)).single()
        val after = active("2026-12-16T22:10:00Z", days(early, yesterday = late)).single()

        assertEquals(listOf(end, end), listOf(before.outage.end, after.outage.end))
        assertEquals(listOf(true, true), listOf(before.started, after.started))
    }

    @Test
    fun dismissalHoldsAcrossMidnight() {
        val dismissed = DismissedCountdown(7, LocalDateTime(2026, 12, 16, 23, 0), LocalDateTime(2026, 12, 17, 2, 0))

        assertEquals(emptyList(), active("2026-12-16T22:10:00Z", days(listOf(TimeRange(0, 120))), setOf(dismissed)))
    }

    @Test
    fun dismissalHoldsWhenTheOutageMovesButNotForAnotherOne() {
        val dismissed = setOf(DismissedCountdown(7, evening.start, evening.end))
        val moved = days(listOf(TimeRange(1020, 1230)))
        val another = days(listOf(TimeRange(990, 1200), TimeRange(1260, 1320)))

        assertEquals(emptyList(), active("2026-12-16T17:00:00Z", moved, dismissed))
        assertEquals(
            listOf(LocalDateTime(2026, 12, 16, 21, 0)),
            active("2026-12-16T18:30:00Z", another, dismissed).map { it.outage.start },
        )
    }

    private fun followed(
        at: String,
        places: List<PlaceDays>,
        vararg dismissed: DismissedCountdown,
    ) = CountdownPlanner.follow(Instant.parse(at), places, dismissed.toSet())

    private fun dismissed(
        start: LocalDateTime,
        end: LocalDateTime,
    ) = DismissedCountdown(7, start, end)

    @Test
    fun dismissalFollowsAnOutageWhoseEndMoves() {
        assertEquals(
            setOf(dismissed(evening.start, LocalDateTime(2026, 12, 16, 21, 0))),
            followed("2026-12-16T15:00:00Z", days(listOf(TimeRange(990, 1260))), dismissed(evening.start, evening.end)),
        )
    }

    @Test
    fun dismissalFollowsAnOutageThatTomorrowsScheduleContinues() {
        val start = LocalDateTime(2026, 12, 16, 20, 0)
        val days = days(listOf(TimeRange(1200, 1440)), tomorrow = listOf(TimeRange(0, 120)))

        assertEquals(
            setOf(dismissed(start, LocalDateTime(2026, 12, 17, 2, 0))),
            followed("2026-12-16T18:30:00Z", days, dismissed(start, LocalDateTime(2026, 12, 17, 0, 0))),
        )
    }

    /** The second part is an outage that the user has not seen a countdown for. */
    @Test
    fun dismissalKeepsToTheFirstPartOfAnOutageThatIsSplit() {
        val split = days(listOf(TimeRange(990, 1080), TimeRange(1140, 1260)))

        assertEquals(
            setOf(dismissed(evening.start, LocalDateTime(2026, 12, 16, 18, 0))),
            followed("2026-12-16T15:00:00Z", split, dismissed(evening.start, evening.end)),
        )
    }

    @Test
    fun dismissalStaysAsItIsWhileItsOutageIsNotInTheSchedule() {
        val old = dismissed(evening.start, evening.end)

        assertEquals(setOf(old), followed("2026-12-16T15:00:00Z", days(emptyList()), old))
        assertEquals(setOf(old), followed("2026-12-16T15:00:00Z", days(null), old))
    }

    @Test
    fun dismissalGoesWithItsPlaceOrItsSwitch() {
        val old = dismissed(evening.start, evening.end)
        val off = listOf(PlaceDays(home.copy(countdown = false), HOME_TODAY, null))

        assertEquals(emptySet(), followed("2026-12-16T15:00:00Z", off, old))
        assertEquals(emptySet(), followed("2026-12-16T15:00:00Z", emptyList(), old))
    }

    /** The text names a time of the next day as tomorrow's, which it no longer is after midnight. */
    @Test
    fun midnightIsAChangeOnlyWhileACountdownCrossesIt() {
        val crossing = days(listOf(TimeRange(1380, 1440)), tomorrow = listOf(TimeRange(0, 120)))
        val later = days(emptyList(), tomorrow = listOf(TimeRange(120, 240)))

        assertEquals(
            listOf("2026-12-16T22:00:00Z", "2026-12-16T23:00:00Z"),
            listOf(crossing, later).map { CountdownPlanner.nextChange(Instant.parse("2026-12-16T21:00:00Z"), it).toString() },
        )
    }

    @Test
    fun dismissalIsForOnePlace() {
        val dismissed = setOf(DismissedCountdown(7, evening.start, evening.end))
        val both = days(HOME_TODAY) + PlaceDays(home.copy(id = 8), HOME_TODAY, null)

        assertEquals(listOf(8L), active("2026-12-16T15:00:00Z", both, dismissed).map { it.placeId })
    }

    @Test
    fun unknownDaysGiveNone() {
        assertEquals(emptyList(), active("2026-12-16T15:00:00Z", days(null)))
        assertNull(CountdownPlanner.nextChange(Instant.parse("2026-12-16T15:00:00Z"), days(null)))
    }

    @Test
    fun nextTickIsTheNextQuarter() {
        assertEquals(Instant.parse("2026-12-16T13:45:00Z"), CountdownPlanner.nextTick(Instant.parse("2026-12-16T13:30:00Z")))
        assertEquals(Instant.parse("2026-12-16T13:45:00Z"), CountdownPlanner.nextTick(Instant.parse("2026-12-16T13:44:59Z")))
    }
}
