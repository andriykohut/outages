package party.orlyk.outages.status

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import party.orlyk.outages.core.model.TimeRange

internal const val MinutesPerDay = 1440

/** One continuous loss of power in Europe/Kyiv wall-clock time. [start] is inclusive, [end] exclusive. */
data class Outage(
    val start: LocalDateTime,
    val end: LocalDateTime,
)

/** The wall-clock time [minute] minutes after midnight on [date]; 1440 is 00:00 on the next day. */
fun minuteToDateTime(
    date: LocalDate,
    minute: Int,
): LocalDateTime =
    if (minute == MinutesPerDay) {
        LocalDateTime(date.plus(1, DateTimeUnit.DAY), LocalTime(0, 0))
    } else {
        LocalDateTime(date, LocalTime(minute / 60, minute % 60))
    }

/**
 * The outages of [today] followed by those of the next day, in chronological order, with ranges that touch or overlap joined into one outage.
 * That includes an outage ending at 24:00 and one starting at 00:00 the next day.
 *
 * A null [tomorrowRanges] means tomorrow's schedule is not known: it contributes no outages, and an outage that ends at 24:00 ends at 00:00 tomorrow.
 */
fun mergedOutages(
    today: LocalDate,
    todayRanges: List<TimeRange>,
    tomorrowRanges: List<TimeRange>?,
): List<Outage> {
    val tomorrow = today.plus(1, DateTimeUnit.DAY)
    val outages =
        (todayRanges.map { today to it } + tomorrowRanges.orEmpty().map { tomorrow to it })
            .map { (date, range) -> Outage(minuteToDateTime(date, range.start), minuteToDateTime(date, range.end)) }
            .sortedBy { it.start }
    return outages.fold(emptyList()) { merged, next ->
        val last = merged.lastOrNull()
        if (last != null && next.start <= last.end) {
            merged.dropLast(1) + Outage(last.start, maxOf(last.end, next.end))
        } else {
            merged + next
        }
    }
}
