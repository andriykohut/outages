package party.orlyk.outages.server.api

import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.api.HistoryDay
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.source.withPastHoursOf

/**
 * What each day came to for [group], ascending by date: one entry for each of [readDays] and for each date that has a
 * version in [versions]. The versions of a date are in the order of their publication.
 *
 * The last version of a date decides whether the day has hours. Hours of an earlier one that had passed by then are among
 * them, because some operators empty a schedule once its outages are over.
 */
internal fun historyDays(
    versions: List<ScheduleVersion>,
    readDays: Set<LocalDate>,
    group: String,
): List<HistoryDay> {
    val byDate = versions.groupBy { it.date }
    return (readDays + byDate.keys).sorted().map { date -> historyDay(date, byDate[date].orEmpty(), group) }
}

private fun historyDay(
    date: LocalDate,
    versions: List<ScheduleVersion>,
    group: String,
): HistoryDay {
    val emergency = versions.any { group in it.emergency }
    val scheduled = versions.filter { group in it.groups }.reduceOrNull { earlier, version -> version.withPastHoursOf(earlier) }
    val last = versions.lastOrNull()
    if (scheduled == null || last == null || (emergency && group !in last.groups)) return HistoryDay(date, ranges = null, emergency)
    // A schedule that was withdrawn is one without any hours to come.
    val final = if (group in last.groups) scheduled else last.copy(groups = mapOf(group to emptyList())).withPastHoursOf(scheduled)
    return HistoryDay(date, final.groups.getValue(group), emergency)
}
