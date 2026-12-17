package party.orlyk.outages.core.diff

import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.formatRanges

/**
 * The outage ranges of [group] on [date] changing from [old] to [new].
 *
 * [old] is null when the group had no earlier published schedule for [date].
 */
data class GroupChange(
    val group: String,
    val date: LocalDate,
    val old: List<TimeRange>?,
    val new: List<TimeRange>,
)

/**
 * Lists the groups of [current] whose ranges differ from [previous], sorted by group id.
 *
 * With a null [previous] every group of [current] is listed with a null [GroupChange.old]; the same
 * holds for a group that [previous] does not contain. A group that only [previous] contains is not listed.
 *
 * @throws IllegalArgumentException if [previous] has a different source or date than [current].
 */
fun diff(
    previous: ScheduleVersion?,
    current: ScheduleVersion,
): List<GroupChange> {
    require(previous == null || (previous.sourceId == current.sourceId && previous.date == current.date)) {
        "Cannot diff ${previous?.sourceId} ${previous?.date} against ${current.sourceId} ${current.date}"
    }
    return current.groups.entries.sortedBy { it.key }.mapNotNull { (group, ranges) ->
        val old = previous?.groups?.get(group)
        if (old == ranges) null else GroupChange(group, current.date, old, ranges)
    }
}

/**
 * Formats the change for a notification: "16:30–20:00 → 17:00–20:30", where an empty side reads
 * "без відключень". A first publication ([GroupChange.old] is null) reads as the new ranges alone.
 */
fun GroupChange.describe(): String = if (old == null) new.formatRanges() else "${old.formatRanges()} → ${new.formatRanges()}"
