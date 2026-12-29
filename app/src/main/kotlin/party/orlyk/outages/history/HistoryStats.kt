package party.orlyk.outages.history

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import party.orlyk.outages.core.api.HistoryDay
import party.orlyk.outages.core.api.HistoryResponse

private const val DaysInWeek = 7
private const val MaxWeeks = 4
private const val MaxMonths = 12

/**
 * The scheduled minutes without power on [date]. [minutesOff] is null when they are not known: the day ended under
 * [emergency] shutdowns, or, without [emergency], the source was not read that day.
 */
data class DayTotal(
    val date: LocalDate,
    val minutesOff: Int?,
    val emergency: Boolean = false,
)

/**
 * The days from [start] to [end], both included. [minutesOff] is the sum over the days whose hours are known, or null when
 * there is no such day. The others are counted by why their hours are not known: [emergencyDays] and [unreadDays].
 */
data class PeriodTotal(
    val start: LocalDate,
    val end: LocalDate,
    val minutesOff: Int?,
    val emergencyDays: Int = 0,
    val unreadDays: Int = 0,
)

/**
 * A group's scheduled outages summed up, every list ascending by date.
 *
 * [week] and [days] are the last seven days, [weeks] up to four periods of seven days that end today, and [months] up to
 * twelve calendar months. A period in which the history begins starts at its first day. [weeks] and [months] are empty when
 * there is only one, because it has nothing to be compared with.
 */
data class HistoryStats(
    val week: PeriodTotal,
    val days: List<DayTotal>,
    val weeks: List<PeriodTotal>,
    val months: List<PeriodTotal>,
)

/** Sums up [history], today's whole day included. Null when it has no days. */
fun historyStats(history: HistoryResponse): HistoryStats? {
    val first = history.days.firstOrNull()?.date ?: return null
    val today = history.today
    val byDate = history.days.associateBy { it.date }

    fun totals(
        start: LocalDate,
        end: LocalDate,
    ): List<DayTotal> =
        generateSequence(maxOf(start, first)) { it.plus(1, DateTimeUnit.DAY) }
            .takeWhile { it <= end }
            .map { date -> byDate[date]?.total() ?: DayTotal(date, minutesOff = null) }
            .toList()

    val weekStarts = List(MaxWeeks) { today.minus((it + 1) * DaysInWeek - 1, DateTimeUnit.DAY) }
    val monthStarts = List(MaxMonths) { LocalDate(today.year, today.month.number, 1).minus(it, DateTimeUnit.MONTH) }
    val days = totals(weekStarts.first(), today)
    return HistoryStats(
        week = days.sum(),
        days = days,
        weeks = weekStarts.map { totals(it, it.plus(DaysInWeek - 1, DateTimeUnit.DAY)) }.toPeriods(),
        months = monthStarts.map { totals(it, minOf(today, it.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY))) }.toPeriods(),
    )
}

private fun HistoryDay.total(): DayTotal {
    val hours = ranges
    return when {
        hours != null -> DayTotal(date, hours.sumOf { it.end - it.start })
        emergency -> DayTotal(date, minutesOff = null, emergency = true)
        else -> DayTotal(date, minutesOff = 0)
    }
}

/** The totals of these periods, latest first, as a list that ascends; empty with fewer than two that have days. */
private fun List<List<DayTotal>>.toPeriods(): List<PeriodTotal> =
    filter { it.isNotEmpty() }
        .takeIf { it.size > 1 }
        ?.map { it.sum() }
        ?.reversed()
        .orEmpty()

private fun List<DayTotal>.sum(): PeriodTotal =
    PeriodTotal(
        start = first().date,
        end = last().date,
        minutesOff = mapNotNull { it.minutesOff }.takeIf { it.isNotEmpty() }?.sum(),
        emergencyDays = count { it.emergency },
        unreadDays = count { it.minutesOff == null && !it.emergency },
    )
