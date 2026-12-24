package party.orlyk.outages.ui.state

import android.content.res.Resources
import dev.zacsweers.metro.Inject
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.R
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.db.SourceSync
import party.orlyk.outages.status.PowerStatus
import party.orlyk.outages.status.powerStatus
import party.orlyk.outages.text.DayLabel
import party.orlyk.outages.text.StatusLines
import party.orlyk.outages.text.dayBarDescription
import party.orlyk.outages.text.formatTime
import party.orlyk.outages.text.rangesText
import party.orlyk.outages.text.sourceLine
import party.orlyk.outages.text.statusLines
import kotlin.time.Instant

/**
 * One day of a place as a screen shows it.
 *
 * [ranges] null means the day has no hours to show: its schedule is unknown, or emergency shutdowns replace it.
 * Screens then show [text], which says which of the two, where the day bar would be, because an empty bar means power
 * all day. [description] is what accessibility services read for the bar. [nowMinute] (minutes after midnight, Kyiv)
 * and [nowLabel] (such as "14:05") place the bar's marker of the present and are set only for today.
 */
data class DayView(
    val ranges: List<TimeRange>?,
    val text: String,
    val description: String,
    val nowMinute: Int?,
    val nowLabel: String?,
)

/**
 * A saved place with everything its card shows at one moment; [group] is the id of the place's outage group.
 *
 * [noticeTime], such as "09:32", is when the source announced emergency shutdowns that today's hours leave out. [lines]
 * then speak for the schedule only, and [status] is what the schedule says. It is null without such a notice, and on a
 * day without hours.
 */
data class PlaceCard(
    val placeId: Long,
    val name: String,
    val group: String,
    val sourceLine: String,
    val status: PowerStatus,
    val lines: StatusLines,
    val today: DayView,
    val tomorrow: DayView,
    val noticeTime: String? = null,
)

/** Builds the texts and states of place cards from stored schedules, so that each screen shows the same words. */
@Inject
class PlaceCardFactory(
    private val resources: Resources,
) {
    /**
     * The card of [days]' place at [now]. [sync] is the freshness of the place's source; null reads as never updated.
     * The source is named from [sources], and by its id when it is not in the list.
     * A place under emergency shutdowns today has [PowerStatus.Emergency], and one whose schedule for today is unknown
     * has [PowerStatus.Unknown].
     */
    fun card(
        days: PlaceDays,
        sync: SourceSync?,
        now: Instant,
        sources: List<SourceInfo>,
    ): PlaceCard {
        val place = days.place
        val sourceName = sources.firstOrNull { it.id == place.sourceId }?.name ?: place.sourceId
        val status = powerStatus(now, days.today, days.tomorrow, days.todayEmergency)
        val noticeAt = days.todayNoticeAt?.takeIf { days.today != null }
        return PlaceCard(
            placeId = place.id,
            name = place.name,
            group = place.groupId,
            sourceLine = resources.sourceLine(sourceName, sync?.checkedAt, now),
            status = status,
            lines = resources.statusLines(status, now, bySchedule = noticeAt != null),
            today = dayView(DayLabel.TODAY, days.today, now, days.todayEmergency),
            tomorrow = dayView(DayLabel.TOMORROW, days.tomorrow, now, days.tomorrowEmergency),
            noticeTime = noticeAt?.let { formatTime(it, it.date, resources) },
        )
    }

    /**
     * The view of [day] with the stored [ranges], or with a placeholder text when they are null (unknown). Under
     * [emergency] the view has no ranges, whatever [ranges] holds, and its text says that the schedule does not apply.
     */
    fun dayView(
        day: DayLabel,
        ranges: List<TimeRange>?,
        now: Instant,
        emergency: Boolean = false,
    ): DayView {
        val wallClock = now.toLocalDateTime(Kyiv.zone)
        val isToday = day == DayLabel.TODAY
        val nowMinute = if (isToday) wallClock.hour * 60 + wallClock.minute else null
        val nowLabel = if (isToday) formatTime(wallClock, wallClock.date, resources) else null
        if (emergency || ranges == null) {
            val placeholder =
                resources.getString(
                    when {
                        emergency -> R.string.day_emergency
                        isToday -> R.string.today_unknown
                        else -> R.string.tomorrow_unpublished
                    },
                )
            return DayView(null, placeholder, placeholder, nowMinute, nowLabel)
        }
        return DayView(ranges, resources.rangesText(ranges), resources.dayBarDescription(day, ranges), nowMinute, nowLabel)
    }
}
