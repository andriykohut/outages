package party.orlyk.outages.notify

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.ChangeListener
import party.orlyk.outages.data.PlaceRepository
import kotlin.time.Clock

/** The parts of [ranges] from [fromMinute] of the day on: ranges before it are dropped and one that spans it is cut to start there. */
fun futurePart(
    ranges: List<TimeRange>,
    fromMinute: Int,
): List<TimeRange> = ranges.filter { it.end > fromMinute }.map { TimeRange(maxOf(it.start, fromMinute), it.end) }

/**
 * Turns the stored schedule changes into one alert per saved place of the changed group that has change alerts on.
 *
 * - A change to a past day is never announced, and a change to today only when the time that is still to come moved.
 * - A newly published day is announced when the day before it was already known; the first sync of a group fills the
 *   store without announcing anything.
 *
 * It only reads the places and posts, so it finishes in bounded time even where the caller cannot cancel it.
 */
@Inject
@ContributesIntoSet(AppScope::class)
class ChangeNotifier(
    private val places: PlaceRepository,
    private val notifier: Notifier,
    private val clock: Clock,
) : ChangeListener {
    override suspend fun onChange(changes: List<AppliedChange>) {
        if (changes.isEmpty()) return
        val now = clock.now().toLocalDateTime(Kyiv.zone)
        val nowMinute = now.hour * 60 + now.minute
        val alertPlaces = places.places().filter { it.changeAlerts }
        for (change in changes) {
            val schedule = change.schedule
            for (place in alertPlaces.filter { it.sourceId == schedule.sourceId && it.groupId == schedule.groupId }) {
                when (change) {
                    is AppliedChange.Changed -> {
                        if (change.movedUpcomingTime(now.date, nowMinute)) {
                            val old = if (schedule.date == now.date) change.old.filter { it.end > nowMinute } else change.old
                            val new = if (schedule.date == now.date) schedule.ranges.filter { it.end > nowMinute } else schedule.ranges
                            notifier.postChange(place, schedule.date, old, new)
                        }
                    }

                    is AppliedChange.FirstPublished -> {
                        if (change.previousDayKnown && schedule.date >= now.date) {
                            notifier.postPublished(place, schedule.date, schedule.ranges)
                        }
                    }
                }
            }
        }
    }
}

/** Whether a time that has yet to come moved: any change to a later day, but for [today] only the part after [nowMinute]. */
private fun AppliedChange.Changed.movedUpcomingTime(
    today: LocalDate,
    nowMinute: Int,
): Boolean =
    when {
        schedule.date > today -> true
        schedule.date == today -> futurePart(old, nowMinute) != futurePart(schedule.ranges, nowMinute)
        else -> false
    }
