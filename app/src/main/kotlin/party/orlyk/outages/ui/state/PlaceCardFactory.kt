package party.orlyk.outages.ui.state

import android.content.res.Resources
import dev.zacsweers.metro.Inject
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.R
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.db.SourceSync
import party.orlyk.outages.status.PowerStatus
import party.orlyk.outages.status.powerStatus
import party.orlyk.outages.sync.Sources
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
 * [ranges] null means the schedule for the day is unknown. Screens then show [text], which says so, where the day bar
 * would be, because an empty bar means power all day. [description] is what accessibility services read for the bar.
 * [nowMinute] (minutes after midnight, Kyiv) and [nowLabel] (such as "14:05") place the bar's marker of the present
 * and are set only for today.
 */
data class DayView(
    val ranges: List<TimeRange>?,
    val text: String,
    val description: String,
    val nowMinute: Int?,
    val nowLabel: String?,
)

/** A saved place with everything its card shows at one moment; [group] is the id of the place's outage group. */
data class PlaceCard(
    val placeId: Long,
    val name: String,
    val group: String,
    val sourceLine: String,
    val status: PowerStatus,
    val lines: StatusLines,
    val today: DayView,
    val tomorrow: DayView,
)

/** Builds the texts and states of place cards from stored schedules, so that each screen shows the same words. */
@Inject
class PlaceCardFactory(
    private val resources: Resources,
) {
    /**
     * The card of [days]' place at [now]. [sync] is the freshness of the place's source; null reads as never updated.
     * A place whose schedule for today is unknown has [PowerStatus.Unknown].
     */
    fun card(
        days: PlaceDays,
        sync: SourceSync?,
        now: Instant,
    ): PlaceCard {
        val place = days.place
        val sourceName = Sources.info(place.sourceId)?.name ?: place.sourceId
        val status = powerStatus(now, days.today, days.tomorrow)
        return PlaceCard(
            placeId = place.id,
            name = place.name,
            group = place.groupId,
            sourceLine = resources.sourceLine(sourceName, sync?.checkedAt, now),
            status = status,
            lines = resources.statusLines(status, now),
            today = dayView(DayLabel.TODAY, days.today, now),
            tomorrow = dayView(DayLabel.TOMORROW, days.tomorrow, now),
        )
    }

    /** The view of [day] with the stored [ranges], or with a placeholder text when they are null (unknown). */
    fun dayView(
        day: DayLabel,
        ranges: List<TimeRange>?,
        now: Instant,
    ): DayView {
        val wallClock = now.toLocalDateTime(Kyiv.zone)
        val isToday = day == DayLabel.TODAY
        val nowMinute = if (isToday) wallClock.hour * 60 + wallClock.minute else null
        val nowLabel = if (isToday) formatTime(wallClock, wallClock.date, resources) else null
        if (ranges == null) {
            val unknown = resources.getString(if (isToday) R.string.today_unknown else R.string.tomorrow_unpublished)
            return DayView(null, unknown, unknown, nowMinute, nowLabel)
        }
        return DayView(ranges, resources.rangesText(ranges), resources.dayBarDescription(day, ranges), nowMinute, nowLabel)
    }
}
