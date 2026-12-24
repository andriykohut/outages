package party.orlyk.outages.core.diff

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.formatRanges

/**
 * The outage ranges of [group] on [date] changing from [old] to [new].
 *
 * [old] is null when the group had no earlier published hours for [date], which includes a group that
 * was under emergency. [emergency] means emergency shutdowns replace the schedule; [new] is then empty
 * and says nothing about outages. [emergencyNoticeAt] is the new version's
 * [ScheduleVersion.emergencyNoticeAt]; when only the notice changed, [old] and [new] are equal.
 */
data class GroupChange(
    val group: String,
    val date: LocalDate,
    val old: List<TimeRange>?,
    val new: List<TimeRange>,
    val emergency: Boolean = false,
    val emergencyNoticeAt: LocalDateTime? = null,
)

/**
 * Lists the groups of [current] whose ranges differ from [previous] or that have come under emergency,
 * sorted by group id. A group under emergency in both is not listed. When [ScheduleVersion.emergencyNoticeAt]
 * differs, every group of [current] with hours is listed.
 *
 * With a null [previous] every group of [current], under emergency or not, is listed with a null
 * [GroupChange.old]; the same holds for a group that [previous] does not contain. A group that only
 * [previous] contains is not listed.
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
    val noticeChanged = previous?.emergencyNoticeAt != current.emergencyNoticeAt
    val hours =
        current.groups.mapNotNull { (group, ranges) ->
            val old = previous?.groups?.get(group)
            if (old == ranges && !noticeChanged) {
                null
            } else {
                GroupChange(group, current.date, old, ranges, emergencyNoticeAt = current.emergencyNoticeAt)
            }
        }
    val emergency =
        (current.emergency - previous?.emergency.orEmpty()).map { group ->
            GroupChange(group, current.date, previous?.groups?.get(group), emptyList(), emergency = true)
        }
    return (hours + emergency).sortedBy { it.group }
}

/**
 * Formats the change for a notification: "16:30–20:00 → 17:00–20:30", where an empty side reads
 * "без відключень" and the new side of an emergency reads "екстрені відключення". With a null
 * [GroupChange.old] the new side stands alone.
 */
fun GroupChange.describe(): String {
    val after = if (emergency) "екстрені відключення" else new.formatRanges()
    return if (old == null) after else "${old.formatRanges()} → $after"
}
