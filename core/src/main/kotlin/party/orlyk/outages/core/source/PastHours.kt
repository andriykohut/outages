package party.orlyk.outages.core.source

import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange

/**
 * Returns this version with the hours that [earlier], the version before it of the same date, has until this one's
 * publication. An update published on its day lists only the hours still to come.
 *
 * An outage of [earlier] that was going on at the publication and is not listed any more ends at that minute. One that
 * overlaps an outage listed here is left out, because the update has corrected it. A version published before its date
 * is returned unchanged, and one published after its date keeps every hour of [earlier] that it does not correct.
 */
fun ScheduleVersion.withPastHoursOf(earlier: ScheduleVersion): ScheduleVersion {
    if (publishedAt.date < date) return this
    val now = if (publishedAt.date > date) MINUTES_PER_DAY else publishedAt.hour * 60 + publishedAt.minute
    return copy(
        groups =
            groups.mapValues { (group, listed) ->
                val past =
                    earlier.groups[group]
                        .orEmpty()
                        .filter { old -> old.start < now && listed.none { it.start < old.end && old.start < it.end } }
                        .map { TimeRange(it.start, minOf(it.end, now)) }
                (past + listed).sortedBy { it.start }
            },
    )
}
