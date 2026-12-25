package party.orlyk.outages.core.source.chernihiv

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.MINUTES_PER_DAY
import party.orlyk.outages.core.source.ScheduleParseException
import java.util.BitSet

/**
 * The outages of each of the groups from [firstDay] on, as one stretch of time: an outage that a change makes longer
 * can have begun on the day before. A day has no schedule until [replaceDay] gives it one.
 */
internal class OutageTimeline(
    groups: List<String>,
    private val firstDay: LocalDate,
) {
    /** For each group, the minutes since the start of [firstDay] without power. */
    private val outages = groups.associateWith { BitSet() }
    private val daysWithSchedule = mutableSetOf<LocalDate>()

    /** Sets the whole schedule of [date] to [hours], whatever it was. */
    fun replaceDay(
        date: LocalDate,
        hours: Map<String, List<TimeRange>>,
    ) {
        val midnight = midnight(date)
        for ((group, minutes) in outages) {
            minutes.clear(midnight, midnight + MINUTES_PER_DAY)
            for (range in hours.getValue(group)) minutes.set(midnight + range.start, midnight + range.end)
        }
        daysWithSchedule += date
    }

    /**
     * Makes [change].
     *
     * @throws ScheduleParseException if a group has no outage within [MAX_MOVE] minutes whose start or end can have moved,
     * after the other groups are changed, or if the day has no schedule. A change with both times is made even then, because
     * it can reach into the next day.
     */
    fun apply(change: ScheduleChange) {
        val from = change.from?.let { midnight(change.date) + it }
        val until = change.until?.let { midnight(change.date) + it }
        val isKnown = change.date in daysWithSchedule
        if (!isKnown && (from == null || until == null)) throw withoutSchedule(change.date)
        val unknown =
            change.groups.filterNot { group ->
                val minutes = outages.getValue(group)
                val start = from ?: lastEnd(minutes, checkNotNull(until), change.date)
                val end = until ?: nextStart(minutes, checkNotNull(from), midnight(change.date) + MINUTES_PER_DAY)
                if (start != null && end != null) minutes.set(start, if (end < start) end + MINUTES_PER_DAY else end)
                start != null && end != null
            }
        if (!isKnown) throw withoutSchedule(change.date)
        if (unknown.isNotEmpty()) {
            throw ScheduleParseException("${change.date}: no outage of ${unknown.joinToString()} that the change can move")
        }
    }

    private fun withoutSchedule(date: LocalDate) = ScheduleParseException("$date: a change of a schedule that is not known")

    /** When the first outage begins that is not over at [from], or [dayEnd] if none does by then or soon after it. */
    private fun nextStart(
        minutes: BitSet,
        from: Int,
        dayEnd: Int,
    ): Int? {
        val next = minutes.nextSetBit(from).takeIf { it >= 0 } ?: Int.MAX_VALUE
        return listOf(next, dayEnd).firstOrNull { it - from <= MAX_MOVE }
    }

    /** When the last outage before [until] ends. One that began on a day without a schedule goes on since midnight. */
    private fun lastEnd(
        minutes: BitSet,
        until: Int,
        date: LocalDate,
    ): Int? {
        val dayBefore = date.plus(-1, DateTimeUnit.DAY)
        val known = if (dayBefore in daysWithSchedule) midnight(dayBefore) else midnight(date)
        return maxOf(minutes.previousSetBit(until - 1) + 1, known).takeIf { until - it <= MAX_MOVE }
    }

    /** The outages of each group on [date], or null if it has no schedule. */
    fun hours(date: LocalDate): Map<String, List<TimeRange>>? {
        if (date !in daysWithSchedule) return null
        return outages.mapValues { (_, minutes) -> ranges(minutes.get(midnight(date), midnight(date) + MINUTES_PER_DAY)) }
    }

    private fun midnight(date: LocalDate): Int = firstDay.daysUntil(date) * MINUTES_PER_DAY

    companion object {
        /** The longest time in minutes by which a change moved the start or the end of an outage was 4 hours. */
        const val MAX_MOVE = 6 * 60
    }
}

/** The parts of these ranges that are in none of [others]. */
internal fun List<TimeRange>.without(others: List<TimeRange>): List<TimeRange> {
    val minutes = BitSet()
    forEach { minutes.set(it.start, it.end) }
    others.forEach { minutes.clear(it.start, it.end) }
    return ranges(minutes)
}

/** The minutes that are set in [minutes], those without a gap between them as one range. */
private fun ranges(minutes: BitSet): List<TimeRange> =
    generateSequence(minutes.nextSetBit(0)) { start -> minutes.nextSetBit(minutes.nextClearBit(start)) }
        .takeWhile { it >= 0 }
        .map { TimeRange(it, minutes.nextClearBit(it)) }
        .toList()
