package party.orlyk.outages.notify

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.ChangeListener
import party.orlyk.outages.data.GroupSchedule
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
 * - A day's first schedule is announced to the places that were saved before it was published. One that was out already
 *   when the user added the place is no news: the first sync of a place announces nothing. A place whose saving time is
 *   still to come was added while the device's clock was ahead, and counts as saved before.
 * - Emergency shutdowns are announced when they start today and when they replace hours that were stored for tomorrow.
 *   Tomorrow's are not announced when no hours were stored for it, nor again when that day begins.
 * - Today's schedule that applies again after emergency shutdowns is announced as such, and tomorrow's as that day's
 *   first schedule.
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
        val instant = clock.now()
        val now = instant.toLocalDateTime(Kyiv.zone)
        val nowMinute = now.hour * 60 + now.minute
        val alertPlaces = places.places().filter { it.changeAlerts }
        for (change in changes) {
            val schedule = change.schedule
            for (place in alertPlaces.filter { it.sourceId == schedule.sourceId && it.groupId == schedule.groupId }) {
                when (change) {
                    is AppliedChange.Changed -> {
                        val old = change.old
                        if (schedule.emergency) {
                            if (schedule.date >= now.date) notifier.postEmergency(place, schedule.date)
                        } else if (old == null) {
                            if (schedule.date == now.date) {
                                notifier.postScheduleBack(place, schedule.date, schedule.ranges.filter { it.end > nowMinute })
                            } else if (schedule.date > now.date) {
                                notifier.postPublished(place, schedule.date, schedule.ranges)
                            }
                        } else if (movedUpcomingTime(schedule, old, now.date, nowMinute)) {
                            val oldLeft = if (schedule.date == now.date) old.filter { it.end > nowMinute } else old
                            val new = if (schedule.date == now.date) schedule.ranges.filter { it.end > nowMinute } else schedule.ranges
                            notifier.postChange(place, schedule.date, oldLeft, new)
                        }
                    }

                    is AppliedChange.FirstPublished -> {
                        val savedBefore = place.createdAt > instant || schedule.publishedAt.toInstant(Kyiv.zone) > place.createdAt
                        if (!savedBefore) continue
                        if (schedule.emergency) {
                            if (schedule.date == now.date) notifier.postEmergency(place, schedule.date)
                        } else if (schedule.date >= now.date) {
                            notifier.postPublished(place, schedule.date, schedule.ranges)
                        }
                    }
                }
            }
        }
    }
}

/** Whether a time that has yet to come moved: any change to a later day, but for [today] only the part after [nowMinute]. */
private fun movedUpcomingTime(
    schedule: GroupSchedule,
    old: List<TimeRange>,
    today: LocalDate,
    nowMinute: Int,
): Boolean =
    when {
        schedule.date > today -> true
        schedule.date == today -> futurePart(old, nowMinute) != futurePart(schedule.ranges, nowMinute)
        else -> false
    }
