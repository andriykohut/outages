package party.orlyk.outages.alarm

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Test
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.Settings
import party.orlyk.outages.status.Outage
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.place
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class AlarmPlannerTest {
    private val now = Instant.parse("2026-12-16T12:05:00Z")
    private val home = place(7, "Дім", "3.1")

    private fun days(
        today: List<TimeRange>?,
        tomorrow: List<TimeRange>? = null,
    ) = listOf(PlaceDays(home, today, tomorrow))

    @Test
    fun headsUpAtLeadBeforeStart() {
        val headsUps = AlarmPlanner.headsUps(now, days(HOME_TODAY))

        assertEquals(
            listOf(
                HeadsUp(
                    7,
                    Instant.parse("2026-12-16T14:00:00Z"),
                    Outage(LocalDateTime(2026, 12, 16, 16, 30), LocalDateTime(2026, 12, 16, 20, 0)),
                ),
            ),
            headsUps,
        )
    }

    @Test
    fun pastHeadsUpSkipped() {
        assertEquals(emptyList(), AlarmPlanner.headsUps(Instant.parse("2026-12-16T14:10:00Z"), days(HOME_TODAY)))
    }

    @Test
    fun midnightContinuationHasNoHeadsUp() {
        val headsUps = AlarmPlanner.headsUps(now, days(listOf(TimeRange(1290, 1440)), listOf(TimeRange(0, 120))))

        assertEquals(listOf(Instant.parse("2026-12-16T19:00:00Z")), headsUps.map { it.at })
    }

    @Test
    fun touchingRangesOneHeadsUp() {
        val headsUps = AlarmPlanner.headsUps(Instant.parse("2026-12-16T03:00:00Z"), days(listOf(TimeRange(360, 540), TimeRange(540, 600))))

        assertEquals(listOf(Instant.parse("2026-12-16T03:30:00Z")), headsUps.map { it.at })
    }

    @Test
    fun tomorrowIncluded() {
        val headsUps = AlarmPlanner.headsUps(now, days(HOME_TODAY, HOME_TOMORROW))

        assertEquals(
            listOf("2026-12-16T14:00:00Z", "2026-12-17T01:00:00Z", "2026-12-17T11:30:00Z").map(Instant::parse),
            headsUps.map { it.at },
        )
    }

    @Test
    fun headsUpThatCameDueAndNotStartedIsKeptUntilHandled() {
        val at = Instant.parse("2026-12-16T14:00:00Z")
        val seenAt = Instant.parse("2026-12-16T14:01:00Z")
        val handledBefore = Instant.parse("2026-12-16T13:56:00Z")

        assertEquals(listOf(at), AlarmPlanner.headsUps(seenAt, days(HOME_TODAY), handledBefore).map { it.at })
        assertEquals(emptyList(), AlarmPlanner.headsUps(seenAt, days(HOME_TODAY), handledUntil = at))
        assertEquals(emptyList(), AlarmPlanner.headsUps(Instant.parse("2026-12-16T14:30:00Z"), days(HOME_TODAY), handledBefore))
    }

    @Test
    fun unknownTodaySkipsThePlace() {
        assertEquals(emptyList(), AlarmPlanner.headsUps(now, days(today = null, tomorrow = HOME_TOMORROW)))
    }

    @Test
    fun orderedByInstantThenPlace() {
        val other = place(3, "Батьки", "2.1", headsUpMinutes = 60)
        val places =
            listOf(
                PlaceDays(home, HOME_TODAY, null),
                PlaceDays(other, listOf(TimeRange(1020, 1100)), null),
                PlaceDays(place(5, "Дача", "3.1"), HOME_TODAY, null),
            )

        val headsUps = AlarmPlanner.headsUps(now, places)

        assertEquals(listOf(3L, 5L, 7L), headsUps.map { it.placeId })
        assertEquals(setOf(Instant.parse("2026-12-16T14:00:00Z")), headsUps.map { it.at }.toSet())
    }

    @Test
    fun dstSpringForward() {
        val beforeTheClocksMove = Instant.parse("2027-03-27T22:30:00Z")

        val at = AlarmPlanner.headsUps(beforeTheClocksMove, days(listOf(TimeRange(300, 360)))).single().at
        // 04:10 EEST is 01:10Z; the lead is taken from that instant, which lies before the clocks moved from 03:00 to 04:00.
        val acrossTheGap = AlarmPlanner.headsUps(beforeTheClocksMove, days(listOf(TimeRange(250, 360)))).single().at

        assertEquals(Instant.parse("2027-03-28T01:30:00Z"), at)
        assertEquals(Instant.parse("2027-03-28T00:40:00Z"), acrossTheGap)
    }

    @Test
    fun summaryAtNextQuietEnd() {
        val settings = Settings()

        assertEquals(Instant.parse("2026-12-17T05:00:00Z"), AlarmPlanner.nextSummary(now, settings, Kyiv.zone))
        assertEquals(
            Instant.parse("2026-12-16T05:00:00Z"),
            AlarmPlanner.nextSummary(Instant.parse("2026-12-16T03:00:00Z"), settings, Kyiv.zone),
        )
        assertEquals(
            Instant.parse("2026-12-17T05:00:00Z"),
            AlarmPlanner.nextSummary(Instant.parse("2026-12-16T05:00:00Z"), settings, Kyiv.zone, lastSummaryDate = LocalDate(2026, 12, 16)),
        )
        assertEquals(Instant.parse("2026-12-17T07:00:00Z"), AlarmPlanner.nextSummary(now, settings, TimeZone.UTC))
        assertNull(AlarmPlanner.nextSummary(now, settings.copy(morningSummary = false), Kyiv.zone))
    }

    @Test
    fun summaryStillDueInsideTheWindowUntilItIsShown() {
        val settings = Settings()
        val quietEnd = Instant.parse("2026-12-16T05:00:00Z")
        val tenPast = Instant.parse("2026-12-16T05:10:00Z")

        assertEquals(quietEnd, AlarmPlanner.nextSummary(tenPast, settings, Kyiv.zone))
        assertEquals(quietEnd, AlarmPlanner.nextSummary(tenPast, settings, Kyiv.zone, lastSummaryDate = LocalDate(2026, 12, 15)))
        assertEquals(
            Instant.parse("2026-12-17T05:00:00Z"),
            AlarmPlanner.nextSummary(tenPast, settings, Kyiv.zone, lastSummaryDate = LocalDate(2026, 12, 16)),
        )
    }

    @Test
    fun summaryIsNotDueAfterTheWindow() {
        val settings = Settings()

        assertEquals(
            Instant.parse("2026-12-16T05:00:00Z"),
            AlarmPlanner.nextSummary(Instant.parse("2026-12-16T06:59:59Z"), settings, Kyiv.zone),
        )
        assertEquals(
            Instant.parse("2026-12-17T05:00:00Z"),
            AlarmPlanner.nextSummary(Instant.parse("2026-12-16T07:00:00Z"), settings, Kyiv.zone),
        )
    }

    @Test
    fun nextTransitionIsNearestBoundary() {
        assertEquals(Instant.parse("2026-12-16T14:30:00Z"), AlarmPlanner.nextTransition(now, days(HOME_TODAY)))
        assertEquals(
            Instant.parse("2026-12-16T18:00:00Z"),
            AlarmPlanner.nextTransition(Instant.parse("2026-12-16T16:20:00Z"), days(HOME_TODAY)),
        )
    }

    @Test
    fun nextTransitionIncludesKyivMidnight() {
        val lateEvening = Instant.parse("2026-12-16T20:30:00Z")

        assertEquals(Instant.parse("2026-12-16T22:00:00Z"), AlarmPlanner.nextTransition(lateEvening, days(HOME_TODAY)))
        assertEquals(Instant.parse("2026-12-16T22:00:00Z"), AlarmPlanner.nextTransition(lateEvening, days(today = null)))
    }

    @Test
    fun noTransitionWithoutPlaces() {
        assertNull(AlarmPlanner.nextTransition(now, emptyList()))
    }

    @Test
    fun stagedTriggerConverges() {
        for (distance in listOf(24.hours, 3.hours, 61.minutes, 20.minutes, 7.minutes, 6.minutes + 1.seconds)) {
            val target = now + distance
            var from = now
            var stages = 0
            while (true) {
                val trigger = AlarmPlanner.inexactTrigger(from, target)
                val worstFiring = trigger + minOf((trigger - from) * 0.75, 1.hours)
                if (trigger == target) {
                    assertTrue(worstFiring - target <= 4.5.minutes, "the last alarm is late by ${worstFiring - target}")
                    break
                }
                assertTrue(trigger > from, "a stage must lie ahead of the time it is planned at")
                assertTrue(worstFiring < target, "a staging alarm must fire before the target, not after it")
                from = worstFiring
                assertTrue(++stages < 20, "the stages do not converge from $distance")
            }
        }
    }

    @Test
    fun triggerIsTheTargetWhenItIsNear() {
        val target = now + 6.minutes

        assertEquals(target, AlarmPlanner.inexactTrigger(now, target))
        assertEquals(now - 1.minutes, AlarmPlanner.inexactTrigger(now, now - 1.minutes))
    }
}
