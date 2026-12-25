package party.orlyk.outages.core.source.chernivtsi

import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.HALF_HOURS
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.dottedDate
import party.orlyk.outages.core.source.dottedDateTime
import party.orlyk.outages.core.source.halfHourRanges
import party.orlyk.outages.core.source.htmlLines

/**
 * Strict parser for the page on which Чернівціобленерго publishes its schedule.
 *
 * The page has the table of one day, with a row for each group and a cell for each half-hour: «З» with power, «В» without,
 * and «МЗ», "possibly with power", in which the operator switches between groups and gives power only if its limits allow.
 * Its announcements list the hours with power and leave «МЗ» out, so such a half-hour counts as a part of the outage.
 *
 * The site can hide the table of a day without outages. After the last day with a schedule the page keeps that day's table.
 */
internal object ChernivtsiPageParser {
    private const val TABLE_START = "<div id=\"gsv\""
    private const val ROW_START = "<div id=\"inf"

    /** The site's style sheet hides the table that comes after this element. */
    private const val HIDES_TABLE = "<div id=\"gsv_24h\">"

    private const val POWER = "<u>з</u>"
    private val CELL = Regex("$POWER|<o>в</o>|<s>мз</s>")
    private val OPENED = Regex("""Сторінку відкрито (\d{2}\.\d{2}\.\d{4}) о (\d{2}:\d{2})""")

    /** The line above the rows with the start of each half-hour. The last hour also has the midnight that ends the day. */
    private val TIME_LINE =
        (0..23).joinToString(" ") { hour ->
            val start = hour.toString().padStart(2, '0')
            if (hour < 23) "$start:00$start:30" else "$start:0000:00$start:30"
        }

    /** The most characters of the page that a message quotes. */
    private const val LONGEST_QUOTE = 200

    /**
     * Returns the schedule in the table of [page], or null if the table is of a day before the one on which the page was
     * opened. The page does not say when the schedule was published, so the version has the time at which the page was opened.
     *
     * @throws ScheduleParseException if the page has no such table or time, the table's groups are not exactly those of
     * [info] in order, it does not have the 48 half-hours of a day with a known cell for each, or the site hides a table
     * that has outages still to come.
     */
    fun parse(
        info: SourceInfo,
        page: String,
    ): ScheduleVersion? {
        val (day, time) = OPENED.find(page)?.destructured ?: fail("no time at which the page was opened")
        val openedAt = dottedDateTime("$day $time")
        val table = page.substringAfter(TABLE_START, missingDelimiterValue = "")
        if (table.isEmpty()) fail("no schedule table on the page")

        val names = htmlLines(table.substringAfter("<ul>").substringBefore("</ul>"))
        val date = dottedDate(names.firstOrNull().orEmpty())
        if (names.drop(1) != info.groups.map { "Група$it" }) fail("unexpected groups: ${quote(names.drop(1).joinToString())}")
        val times = htmlLines(table.substringAfter("</ul>").substringBefore("</p>"))
        if (times != listOf(TIME_LINE)) fail("unexpected half-hours: ${quote(times.joinToString())}")

        val rows = table.split(ROW_START).drop(1).map { it.substringBefore("</div>") }
        if (rows.size != info.groups.size) fail("${rows.size} rows for ${info.groups.size} groups")
        val hours = info.groups.zip(rows).associate { (group, row) -> group to hours(group, row) }

        if (date < openedAt.date) return null
        val minute = if (date == openedAt.date) openedAt.hour * 60 + openedAt.minute else 0
        if (HIDES_TABLE in page && hours.values.flatten().any { it.end > minute }) {
            fail("$date: the site hides a table with outages still to come")
        }
        return ScheduleVersion(info.id, date, openedAt, hours)
    }

    /** Returns the outages in [row], which is what follows [ROW_START] in the markup of the row. */
    private fun hours(
        group: String,
        row: String,
    ): List<TimeRange> {
        val start = "$group\" data-id=\"$group\">"
        if (!row.startsWith(start)) fail("the row of group $group is not in its place")
        val markup = row.removePrefix(start)
        val cells = CELL.findAll(markup).map { it.value }.toList()
        val unknown = CELL.replace(markup, "").trim()
        if (unknown.isNotEmpty()) fail("group $group: unknown cell \"${quote(unknown)}\"")
        if (cells.size != HALF_HOURS) fail("group $group: ${cells.size} cells for $HALF_HOURS half-hours")
        return halfHourRanges(cells.indices.filter { cells[it] != POWER })
    }

    private fun quote(text: String): String = text.take(LONGEST_QUOTE)

    private fun fail(reason: String): Nothing = throw ScheduleParseException(reason)
}
