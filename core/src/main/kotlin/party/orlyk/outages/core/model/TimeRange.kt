package party.orlyk.outages.core.model

import kotlinx.serialization.Serializable

private const val MINUTES_PER_DAY = 1440

/**
 * A span of wall-clock Europe/Kyiv time within one day. [start] and [end] are the wall-clock
 * hour × 60 + minute, not minutes elapsed since midnight: on the days daylight saving time
 * begins or ends the two differ ("04:00" is 240 although only 180 minutes have passed), so
 * convert to an instant through the date, the wall-clock time and the zone.
 *
 * [start] is inclusive and [end] exclusive; an outage that runs to the end of the day
 * ends at 1440, which prints as "24:00".
 *
 * @throws IllegalArgumentException unless `0 <= start < end <= 1440`.
 */
@Serializable
data class TimeRange(
    val start: Int,
    val end: Int,
) {
    init {
        require(start >= 0 && start < end && end <= MINUTES_PER_DAY) {
            "TimeRange must satisfy 0 <= start < end <= $MINUTES_PER_DAY, got $start..$end"
        }
    }
}

/** Formats as "06:00–09:30" with an en dash (U+2013). */
fun TimeRange.format(): String = "${clock(start)}–${clock(end)}"

/** Formats the ranges separated by ", "; an empty list is "без відключень" ("no outages"). */
fun List<TimeRange>.formatRanges(): String = if (isEmpty()) "без відключень" else joinToString(", ") { it.format() }

private fun clock(minutes: Int): String = "${(minutes / 60).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"
