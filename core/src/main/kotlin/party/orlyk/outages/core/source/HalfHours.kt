package party.orlyk.outages.core.source

import party.orlyk.outages.core.model.TimeRange
import java.util.Locale

/** The number of half-hours in a day's table. */
internal const val HALF_HOURS = 48

/** The length of a half-hour in minutes. */
internal const val HALF_HOUR = 30

/** Returns the time ranges of the half-hours in [slots], given as their places in the day from 0 to 47. Neighbours are one range. */
internal fun halfHourRanges(slots: List<Int>): List<TimeRange> {
    val starts = slots.filter { it - 1 !in slots }
    val ends = slots.filter { it + 1 !in slots }
    return starts.zip(ends) { first, last -> TimeRange(first * HALF_HOUR, (last + 1) * HALF_HOUR) }
}

/** Returns the start of the half-hour in [slot], its place in the day from 0 to 47, such as "09:30". */
internal fun halfHourStart(slot: Int): String = "%02d:%02d".format(Locale.ROOT, slot / 2, slot % 2 * HALF_HOUR)
