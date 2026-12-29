package party.orlyk.outages.history

import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange

/** What a version of a day's schedule says about one group. */
sealed interface GroupState {
    /** The hours without power. With [notice] the source also announced emergency shutdowns that they leave out. */
    data class Hours(
        val ranges: List<TimeRange>,
        val notice: Boolean,
    ) : GroupState

    /** Emergency shutdowns replace the schedule. */
    data object Emergency : GroupState

    /** There is no schedule for the group, such as after emergency shutdowns that are over. */
    data object Waiting : GroupState
}

/** At [publishedAt] the group's day changed from [old] to [new]. [old] is null for the first schedule of the day. */
data class GroupUpdate(
    val publishedAt: LocalDateTime,
    val old: GroupState?,
    val new: GroupState,
)

/**
 * The updates among [versions] of one day, given in the order of their publication, that changed something for [group];
 * the newest first. Changes of the hours in which an outage is only possible are left out.
 */
fun groupUpdates(
    versions: List<ScheduleVersion>,
    group: String,
): List<GroupUpdate> {
    val updates = mutableListOf<GroupUpdate>()
    for (version in versions) {
        val old = updates.lastOrNull()?.new
        val new = version.stateOf(group)
        if (new != old && (old != null || new != GroupState.Waiting)) updates += GroupUpdate(version.publishedAt, old, new)
    }
    return updates.reversed()
}

private fun ScheduleVersion.stateOf(group: String): GroupState {
    val ranges = groups[group]
    return when {
        ranges != null -> GroupState.Hours(ranges, notice = emergencyNoticeAt != null)
        group in emergency -> GroupState.Emergency
        else -> GroupState.Waiting
    }
}
