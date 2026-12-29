package party.orlyk.outages.server.api

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.api.HistoryDay
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import kotlin.test.Test
import kotlin.test.assertEquals

class GroupHistoryTest {
    private val date = december(13)
    private val morning = TimeRange(480, 690)
    private val evening = TimeRange(1110, 1200)
    private val dayBefore = LocalDateTime(2026, 12, 12, 20, 0)

    private fun december(day: Int) = LocalDate(2026, 12, day)

    private fun at(
        hour: Int,
        minute: Int = 0,
    ) = LocalDateTime(2026, 12, 13, hour, minute)

    private fun hours(
        publishedAt: LocalDateTime,
        vararg ranges: TimeRange,
    ) = ScheduleVersion("loe", date, publishedAt, mapOf("3.1" to ranges.toList()))

    private fun emergency(publishedAt: LocalDateTime) =
        ScheduleVersion("loe", date, publishedAt, groups = emptyMap(), emergency = setOf("3.1"))

    private fun nothing(publishedAt: LocalDateTime) = ScheduleVersion("loe", date, publishedAt, groups = emptyMap())

    private fun day(vararg versions: ScheduleVersion) = historyDays(versions.toList(), setOf(date), "3.1").single()

    /** Lviv's 13 December 2026: the operator emptied the schedule when both outages were over. */
    @Test
    fun hoursThatHadPassedStay() =
        assertEquals(HistoryDay(date, listOf(morning, evening)), day(hours(dayBefore, morning, evening), hours(at(20, 33))))

    @Test
    fun hoursCancelledInAdvanceDoNotCount() =
        assertEquals(HistoryDay(date, emptyList()), day(hours(dayBefore, morning, evening), hours(at(7))))

    @Test
    fun aDayThatEndsUnderEmergencyHasNoHours() {
        assertEquals(HistoryDay(date, ranges = null, emergency = true), day(hours(dayBefore, morning), emergency(at(12))))
        assertEquals(HistoryDay(date, ranges = null, emergency = true), day(hours(dayBefore, morning), emergency(at(12)), nothing(at(18))))
    }

    @Test
    fun hoursThatComeBackAfterAnEmergencyCount() =
        assertEquals(HistoryDay(date, listOf(evening), emergency = true), day(emergency(dayBefore), hours(at(12), evening)))

    @Test
    fun aScheduleThatIsWithdrawnKeepsWhatHadPassed() =
        assertEquals(
            HistoryDay(date, listOf(TimeRange(480, 720))),
            day(hours(dayBefore, TimeRange(480, 720), evening), nothing(at(14))),
        )

    @Test
    fun aReadDayWithoutVersionsHasNothing() =
        assertEquals(
            listOf(HistoryDay(december(12), ranges = null), HistoryDay(date, listOf(morning))),
            // The 11th was not read. A day with a version was, even if the server that stored it did not note the day.
            historyDays(listOf(hours(dayBefore, morning)), setOf(december(12)), "3.1"),
        )

    @Test
    fun aDayWhoseVersionsNeverHadTheGroupHasNothing() = assertEquals(HistoryDay(date, ranges = null), day(nothing(at(8))))
}
