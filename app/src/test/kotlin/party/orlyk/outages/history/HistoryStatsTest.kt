package party.orlyk.outages.history

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.Test
import party.orlyk.outages.core.api.HistoryDay
import party.orlyk.outages.core.api.HistoryResponse
import party.orlyk.outages.core.model.TimeRange
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HistoryStatsTest {
    private val today = december(29)

    private fun december(day: Int) = LocalDate(2026, 12, day)

    private fun stats(days: List<HistoryDay>) = historyStats(HistoryResponse("loe", "3.1", today, days, versions = emptyList()))

    private fun daysFrom(first: LocalDate): List<HistoryDay> =
        generateSequence(first) { it.plus(1, DateTimeUnit.DAY) }
            .takeWhile { it <= today }
            .map { HistoryDay(it, listOf(TimeRange(0, 60))) }
            .toList()

    @Test
    fun kyivsWeek() {
        val days =
            (24..29).map { day ->
                HistoryDay(december(day), listOf(TimeRange(0, 1050)).takeIf { day == 27 }, emergency = true)
            }

        val stats = assertNotNull(stats(days))

        assertEquals(PeriodTotal(december(24), today, minutesOff = 1050, emergencyDays = 5), stats.week)
        assertEquals(listOf(null, null, null, 1050, null, null), stats.days.map { it.minutesOff })
        assertEquals(listOf(true, true, true, false, true, true), stats.days.map { it.emergency })
        assertEquals(emptyList(), stats.weeks)
        assertEquals(emptyList(), stats.months)
    }

    @Test
    fun rangesOfADayAreSummed() {
        val stats = assertNotNull(stats(listOf(HistoryDay(today, listOf(TimeRange(420, 540), TimeRange(780, 960), TimeRange(1140, 1260))))))

        assertEquals(listOf(DayTotal(today, 420)), stats.days)
    }

    @Test
    fun aDayWithoutAScheduleIsZero() {
        val stats = assertNotNull(stats((24..29).map { HistoryDay(december(it), ranges = null) }))

        assertEquals(PeriodTotal(december(24), today, minutesOff = 0), stats.week)
        assertEquals(List(6) { 0 }, stats.days.map { it.minutesOff })
    }

    @Test
    fun onlyEmergencyDaysHaveNoHours() {
        val stats = assertNotNull(stats((24..29).map { HistoryDay(december(it), ranges = null, emergency = true) }))

        assertEquals(PeriodTotal(december(24), today, minutesOff = null, emergencyDays = 6), stats.week)
    }

    @Test
    fun aDayThatWasNotReadIsNotZero() {
        val stats = assertNotNull(stats(listOf(24, 26, 27, 28, 29).map { HistoryDay(december(it), ranges = null) }))

        assertEquals(DayTotal(december(25), minutesOff = null), stats.days[1])
        assertEquals(PeriodTotal(december(24), today, minutesOff = 0, unreadDays = 1), stats.week)
    }

    @Test
    fun todayNotReadYet() {
        val stats = assertNotNull(stats((26..28).map { HistoryDay(december(it), ranges = null) }))

        assertEquals(DayTotal(today, minutesOff = null), stats.days.last())
        assertEquals(PeriodTotal(december(26), today, minutesOff = 0, unreadDays = 1), stats.week)
    }

    @Test
    fun weeksEndTodayAndTheFirstOneStartsAtTheFirstDay() {
        val stats = assertNotNull(stats(daysFrom(december(12))))

        assertEquals(
            listOf(
                PeriodTotal(december(12), december(15), minutesOff = 240),
                PeriodTotal(december(16), december(22), minutesOff = 420),
                PeriodTotal(december(23), today, minutesOff = 420),
            ),
            stats.weeks,
        )
        assertEquals(stats.weeks.last(), stats.week)
        assertEquals((23..29).map(::december), stats.days.map { it.date })
    }

    @Test
    fun noMoreThanFourWeeksAndTwelveMonths() {
        val stats = assertNotNull(stats(daysFrom(LocalDate(2025, 12, 29))))

        assertEquals(december(2), stats.weeks.first().start)
        assertEquals(4, stats.weeks.size)
        assertEquals((1..12).map { LocalDate(2026, it, 1) }, stats.months.map { it.start })
        assertEquals(LocalDate(2026, 1, 31), stats.months.first().end)
        assertEquals(PeriodTotal(december(1), today, minutesOff = 29 * 60), stats.months.last())
    }

    @Test
    fun aMonthStartsAtTheFirstDay() {
        val stats = assertNotNull(stats(daysFrom(LocalDate(2026, 11, 20))))

        assertEquals(
            listOf(LocalDate(2026, 11, 20) to LocalDate(2026, 11, 30), december(1) to today),
            stats.months.map { it.start to it.end },
        )
    }

    @Test
    fun noDaysNoStatistics() = assertNull(stats(emptyList()))
}
