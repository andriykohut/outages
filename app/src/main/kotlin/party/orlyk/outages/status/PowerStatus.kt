package party.orlyk.outages.status

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import kotlin.time.Instant

/**
 * Whether the power is on, derived from the published schedule.
 *
 * Milestone 2 adds LOE's live-outage list as a second input that wins over the schedule, and a nullable
 * reason on [Off].
 */
sealed interface PowerStatus {
    /** Power is on; [until] is the start of the next outage, or null when the known schedule has none. */
    data class On(
        val until: LocalDateTime?,
    ) : PowerStatus

    /** Power is off; [until] is the end of the merged outage, so an outage that runs past midnight ends after it. */
    data class Off(
        val until: LocalDateTime,
    ) : PowerStatus

    /** There is no schedule for today, so nothing can be said about the power. */
    data object Unknown : PowerStatus
}

/**
 * The power status at [now], where [today] and [tomorrow] are the ranges for the Kyiv date of [now] and the day after.
 * A null [today] gives [PowerStatus.Unknown]; a null [tomorrow] only limits how far ahead [PowerStatus.On] can see.
 * A range's start is inclusive and its end exclusive.
 */
fun powerStatus(
    now: Instant,
    today: List<TimeRange>?,
    tomorrow: List<TimeRange>?,
): PowerStatus {
    if (today == null) return PowerStatus.Unknown
    val wallClock = now.toLocalDateTime(Kyiv.zone)
    val outages = mergedOutages(wallClock.date, today, tomorrow)
    val current = outages.firstOrNull { wallClock >= it.start && wallClock < it.end }
    if (current != null) return PowerStatus.Off(current.end)
    return PowerStatus.On(outages.firstOrNull { it.start > wallClock }?.start)
}
