package party.orlyk.outages.alarm

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.status.Outage
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The countdown of the place [placeId]: to the start of [outage], or to its end once it has [started]. */
data class Countdown(
    val placeId: Long,
    val outage: Outage,
    val started: Boolean,
)

/** An outage of the place [placeId] whose countdown the user put away, from [start] to [end] on the Kyiv clock. */
data class DismissedCountdown(
    val placeId: Long,
    val start: LocalDateTime,
    val end: LocalDateTime,
)

/**
 * Which countdowns are to be on screen, and when that changes, computed from the stored schedules. Nothing here reads the
 * clock or the system.
 */
object CountdownPlanner {
    /** How long before its outage a countdown appears. */
    val Lead = 1.hours

    /** How often the needle of the day bar moves while a countdown is shown. */
    val Tick = 15.minutes

    /**
     * The countdown of each place that has [countdown][party.orlyk.outages.data.db.Place.countdown] on: the one for its
     * first outage that has not ended by [now], from [Lead] before the outage. [places] hold the days of Kyiv's date at
     * [now].
     *
     * An outage that overlaps one of the [dismissed] ones of the same place has none. Overlapping is enough because one
     * outage changes its start: when the schedule moves it, and at midnight, after which its first part is yesterday's.
     */
    fun active(
        now: Instant,
        places: List<PlaceDays>,
        dismissed: Set<DismissedCountdown> = emptySet(),
    ): List<Countdown> =
        places.filter { it.place.countdown }.mapNotNull { days ->
            val outage = AlarmPlanner.outagesOf(now, days).firstOrNull { it.end.toInstant(Kyiv.zone) > now } ?: return@mapNotNull null
            val start = outage.start.toInstant(Kyiv.zone)
            val putAway = dismissed.any { it.placeId == days.place.id && it.overlaps(outage) }
            if (now < start - Lead || putAway) null else Countdown(days.place.id, outage, started = now >= start)
        }

    /**
     * The [dismissed] countdowns with the times that their outages have in [places]: each takes those of the first
     * outage of its place that it overlaps and that has not ended by [now]. An outage that grows therefore stays put
     * away until its new end, and one that is split off from it is not put away with it. A dismissal without such an
     * outage keeps its times, and one whose place is gone or has its countdown switched off is left out.
     */
    fun follow(
        now: Instant,
        places: List<PlaceDays>,
        dismissed: Set<DismissedCountdown>,
    ): Set<DismissedCountdown> =
        dismissed
            .mapNotNull { old ->
                val days = places.firstOrNull { it.place.id == old.placeId && it.place.countdown } ?: return@mapNotNull null
                val outage = AlarmPlanner.outagesOf(now, days).firstOrNull { it.end.toInstant(Kyiv.zone) > now && old.overlaps(it) }
                if (outage == null) old else old.copy(start = outage.start, end = outage.end)
            }.toSet()

    private fun DismissedCountdown.overlaps(outage: Outage) = start < outage.end && outage.start < end

    /**
     * The first instant after [now] at which a countdown of [places] appears, turns to the end of its outage or goes, or
     * at which Kyiv's midnight passes while it is shown, because its text tells tomorrow's times from today's.
     */
    fun nextChange(
        now: Instant,
        places: List<PlaceDays>,
    ): Instant? {
        val midnight = kyivDate(now).plus(1, DateTimeUnit.DAY).atStartOfDayIn(Kyiv.zone)
        return places
            .filter { it.place.countdown }
            .flatMap { AlarmPlanner.outagesOf(now, it) }
            .flatMap {
                val start = it.start.toInstant(Kyiv.zone)
                val end = it.end.toInstant(Kyiv.zone)
                listOfNotNull(start - Lead, start, end, midnight.takeIf { start - Lead < midnight && midnight < end })
            }.filter { it > now }
            .minOrNull()
    }

    /** The first instant after [now] that is a whole number of [Tick]s into its hour. */
    fun nextTick(now: Instant): Instant {
        val tick = Tick.inWholeMilliseconds
        return Instant.fromEpochMilliseconds((now.toEpochMilliseconds() / tick + 1) * tick)
    }
}
