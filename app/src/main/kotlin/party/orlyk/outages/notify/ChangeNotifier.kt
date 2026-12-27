package party.orlyk.outages.notify

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.toKyivInstant
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.ChangeListener
import party.orlyk.outages.data.GroupSchedule
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.db.Place
import party.orlyk.outages.sync.SourceList
import kotlin.time.Clock
import kotlin.time.Instant

/** The parts of [ranges] from [fromMinute] of the day on: ranges before it are dropped and one that spans it is cut to start there. */
fun futurePart(
    ranges: List<TimeRange>,
    fromMinute: Int,
): List<TimeRange> = ranges.filter { it.end > fromMinute }.map { TimeRange(maxOf(it.start, fromMinute), it.end) }

/**
 * Turns the stored schedule changes into alerts for the saved places of the changed group that have change alerts on.
 *
 * - A change to a past day is never announced, and a change to today only when the time that is still to come moved.
 * - A day's first schedule is announced to the places that were saved before it was published. One that was out already
 *   when the user added the place is no news: the first sync of a place announces nothing. A place whose saving time is
 *   still to come was added while the device's clock was ahead, and counts as saved before. Nor is it news that a day has
 *   no outages when its source [announces them late][SourceInfo.announcesLate].
 * - Emergency shutdowns are announced when they start today and when they replace hours that were stored for tomorrow.
 *   Tomorrow's are not announced when no hours were stored for it, nor again when that day begins.
 * - Today's schedule that applies again after emergency shutdowns is announced as such, and tomorrow's as that day's
 *   first schedule.
 * - A notice of emergency shutdowns, which leaves the hours as they are, is announced for today when it starts, next to
 *   an alert about the hours if those changed too, and only to the places that were saved before the source announced it.
 *   Its end is not announced.
 *
 * It only reads the places and the stored list of sources and posts, so it finishes in bounded time even where the caller cannot cancel it.
 */
@Inject
@ContributesIntoSet(AppScope::class)
class ChangeNotifier(
    private val places: PlaceRepository,
    private val notifier: Notifier,
    private val sources: SourceList,
    private val clock: Clock,
) : ChangeListener {
    override suspend fun onChange(changes: List<AppliedChange>) {
        if (changes.isEmpty()) return
        val instant = clock.now()
        val now = instant.toLocalDateTime(Kyiv.zone)
        val nowMinute = now.hour * 60 + now.minute
        val alertPlaces = places.places().filter { it.changeAlerts }
        val late = sources.current().filter { it.announcesLate }.map { it.id }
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
                            notifier.postChange(place, schedule.date, oldLeft, new, announcesLate = schedule.sourceId in late)
                        }
                    }

                    is AppliedChange.FirstPublished -> {
                        if (place.savedBefore(schedule.publishedAt, instant)) {
                            if (schedule.emergency) {
                                if (schedule.date == now.date) notifier.postEmergency(place, schedule.date)
                            } else if (schedule.date >= now.date && (schedule.ranges.isNotEmpty() || schedule.sourceId !in late)) {
                                notifier.postPublished(place, schedule.date, schedule.ranges)
                            }
                        }
                    }
                }
                val noticeStarted =
                    when (change) {
                        is AppliedChange.Changed -> change.noticeStarted
                        is AppliedChange.FirstPublished -> true
                    }
                val announcedAt = schedule.emergencyNoticeAt
                if (noticeStarted && announcedAt != null && schedule.date == now.date && place.savedBefore(announcedAt, instant)) {
                    notifier.postNotice(place, schedule.date, announcedAt)
                }
            }
        }
    }
}

/** Whether this place was saved before [time] in Kyiv. One saved after [now] was added while the clock was ahead, and counts. */
private fun Place.savedBefore(
    time: LocalDateTime,
    now: Instant,
): Boolean = createdAt > now || time.toKyivInstant() > createdAt

/** Whether a time that has yet to come moved: any change to a later day, but for [today] only the part after [nowMinute]. */
private fun movedUpcomingTime(
    schedule: GroupSchedule,
    old: List<TimeRange>,
    today: LocalDate,
    nowMinute: Int,
): Boolean =
    when {
        schedule.date > today -> old != schedule.ranges
        schedule.date == today -> futurePart(old, nowMinute) != futurePart(schedule.ranges, nowMinute)
        else -> false
    }
