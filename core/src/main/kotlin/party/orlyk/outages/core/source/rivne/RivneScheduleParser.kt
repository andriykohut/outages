package party.orlyk.outages.core.source.rivne

import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SPAN
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.between
import party.orlyk.outages.core.source.dottedDate
import party.orlyk.outages.core.source.dottedDateTime
import party.orlyk.outages.core.source.htmlLines
import party.orlyk.outages.core.source.outageHours

/**
 * Strict parser for the page on which Рівнеобленерго publishes its schedule.
 *
 * The page has one table with a column of outage hours for each group and a row for each date, and says once when it
 * was updated. A cell holds ranges of hours, or "Очікується" while the group waits for its schedule. A blank cell in a
 * row that has hours is a group without outages.
 */
internal object RivneScheduleParser {
    private const val TABLE_START = "id=\"fetched-data-container\""
    private const val TABLE_END = "</table>"
    private const val GROUPS_ROW = "Підчерга"
    private const val WAITING = "Очікується"

    private val UPDATED = Regex("""Оновлено: (\d{2}\.\d{2}\.\d{4} \d{2}:\d{2})""")

    /**
     * Parses [page] into one version for each row of the table. A group that waits for its schedule is left out, so a
     * date for which all of them wait is a version without groups.
     *
     * A row is a parse failure of its own, beside the versions of the others, if it does not have a date and a cell for
     * every group, or a cell is neither of the above or blank in a row without any hours.
     *
     * @throws ScheduleParseException if there is no such table, its groups are not exactly those of [info] in order,
     * it has no rows or two for one date, or the page does not name one time of its update.
     */
    fun parse(
        info: SourceInfo,
        page: String,
    ): CurrentResult {
        val rows = rows(page)
        val header = rows.indexOfFirst { it.first() == listOf(GROUPS_ROW) }
        if (header < 0) fail("no row of groups in the table")
        val groups = rows[header].drop(1).map { it.joinToString(" ") }
        if (groups != info.groups) fail("unexpected groups: ${groups.joinToString()}")

        val updates = UPDATED.findAll(page).toList()
        val updated = updates.singleOrNull() ?: fail("expected one \"Оновлено\" with a time, found ${updates.size}")
        val publishedAt = dottedDateTime(updated.groupValues[1])

        val days = rows.drop(header + 1)
        if (days.isEmpty()) fail("no days in the table")
        val dates = days.map { it.first().joinToString(" ") }
        if (dates.distinct() != dates) fail("a date has two rows: ${dates.joinToString()}")

        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        for ((date, row) in dates.zip(days)) {
            try {
                versions += version(info, publishedAt, date, row.drop(1))
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        return CurrentResult(versions, failures)
    }

    /** The table's rows as the text lines of each cell, without rows that have no cells. */
    private fun rows(page: String): List<List<List<String>>> {
        val start = page.indexOf(TABLE_START)
        val end = page.indexOf(TABLE_END, startIndex = start.coerceAtLeast(0))
        if (start < 0 || end < 0) fail("no schedule table on the page")
        return page
            .substring(start, end)
            .between("<tr", "</tr>")
            .map { row -> row.between("<td", "</td>").map(::cell) }
            .filter { it.isNotEmpty() }
    }

    /** The text lines in [markup], what follows "<td" up to the end of the cell. A cell without the end of that tag is not blank. */
    private fun cell(markup: String): List<String> = htmlLines(markup.substringAfter('>', missingDelimiterValue = "<td$markup"))

    private fun version(
        info: SourceInfo,
        publishedAt: LocalDateTime,
        date: String,
        cells: List<List<String>>,
    ): ScheduleVersion {
        val day = dottedDate(date)
        if (cells.size != info.groups.size) fail("$date: ${cells.size} cells for ${info.groups.size} groups")

        val hours = LinkedHashMap<String, List<TimeRange>>()
        for ((group, lines) in info.groups.zip(cells)) {
            if (lines != listOf(WAITING)) hours[group] = hours(lines, "$date, group $group")
        }
        if (hours.isNotEmpty() && hours.values.all { it.isEmpty() }) fail("$date: blank cells in a row without hours")
        return ScheduleVersion(info.id, day, publishedAt, hours)
    }

    private fun hours(
        lines: List<String>,
        where: String,
    ): List<TimeRange> {
        val spans =
            lines.map { line ->
                val (start, end) = SPAN.matchEntire(line)?.destructured ?: fail("$where: unrecognised cell \"$line\"")
                start to end
            }
        return outageHours(spans, where)
    }

    private fun fail(reason: String): Nothing = throw ScheduleParseException(reason)
}
