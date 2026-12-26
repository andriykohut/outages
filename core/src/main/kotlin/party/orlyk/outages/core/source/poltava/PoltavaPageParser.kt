package party.orlyk.outages.core.source.poltava

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.atTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.source.HALF_HOURS
import party.orlyk.outages.core.source.MONTHS
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.halfHourRanges
import party.orlyk.outages.core.source.halfHourStart

/**
 * Strict parser for the piece of a page with which the site of Полтаваобленерго answers for one day.
 *
 * It has a sentence that names the day, a table with a row for each group and a cell for each half-hour, and the time of
 * the last update. A cell has its state as a colour and, in its title, in words. Of a day without outages there is only a
 * sentence that says so. The answer for a day that is not published yet is empty.
 */
internal object PoltavaPageParser {
    private const val TABLE_START = "<table class=\"gpv-table\">"
    private const val ROW_START = "<td class=\"gpv-q\""

    /** The number of the cell's colour and its title. The lengths are limited so that a malformed page is still read quickly. */
    private val CELL = Regex("""<td class="gpv-c gpv-s(\d)[^"]{0,60}" title="([^"]{1,200})">""")
    private const val WRITTEN_DAY = """(\d{1,2}) (\p{L}{3,12}) (\d{4})"""
    private val DAY = Regex("$WRITTEN_DAY року")
    private val UPDATED = Regex("""Оновлено: $WRITTEN_DAY (\d{1,2}):(\d{2})""")
    private const val NO_OUTAGES =
        "застосування графіка погодинного відключення електроенергії у Полтавській області не прогнозується."

    /** The most characters of the page that a message quotes. */
    private const val LONGEST_QUOTE = 200

    /**
     * Returns the schedule of [date] in [answer], or null if it is not published yet.
     *
     * The half-hour of switching after an outage, in which "there may be no power", is a possible outage and not a part of
     * the outage: the operator leaves it out of the periods that it lists under the table and of the number of groups that
     * it announces for each hour.
     *
     * @throws ScheduleParseException if the answer is of another day, has no time of an update, or has neither the table nor
     * the sentence of a day without outages, or if the table's groups are not exactly those of [info] in order, each with a
     * known state for the 48 half-hours of a day.
     */
    fun parse(
        info: SourceInfo,
        date: LocalDate,
        answer: String,
    ): ScheduleVersion? {
        if (answer.isBlank()) return null
        val (day, month, year) = DAY.find(answer)?.destructured ?: fail(date, "no day in \"${quote(answer)}\"")
        if (date(day, month, year) != date) fail(date, "the answer is of $day $month $year")
        val updated = UPDATED.find(answer)?.groupValues ?: fail(date, "no time of an update")
        val publishedAt = dateTime(updated.drop(1))

        val table = answer.substringAfter(TABLE_START, missingDelimiterValue = "").substringBefore("</table>")
        if (table.isEmpty()) {
            if (NO_OUTAGES !in answer) fail(date, "neither a table nor a day without outages: \"${quote(answer)}\"")
            val none = info.groups.associateWith { emptyList<Nothing>() }
            return ScheduleVersion(info.id, date, publishedAt, groups = none, possible = none)
        }
        val rows = table.split(ROW_START).drop(1)
        val groups = rows.map { it.substringAfter('>').substringBefore('<').trim() }
        if (groups != info.groups) fail(date, "unexpected groups: ${quote(groups.joinToString())}")
        val states = groups.zip(rows).associate { (group, row) -> group to states(date, group, row) }
        return ScheduleVersion(
            info.id,
            date,
            publishedAt,
            groups = states.mapValues { (_, row) -> halfHourRanges(row.indices.filter { row[it] == HalfHour.OFF }) },
            possible = states.mapValues { (_, row) -> halfHourRanges(row.indices.filter { row[it] == HalfHour.SWITCHING }) },
        )
    }

    private fun states(
        date: LocalDate,
        group: String,
        row: String,
    ): List<HalfHour> {
        val cells = CELL.findAll(row).toList()
        if (cells.size != HALF_HOURS) fail(date, "group $group: ${cells.size} cells for $HALF_HOURS half-hours")
        return cells.mapIndexed { slot, cell ->
            val (colour, title) = cell.destructured
            val hours = "$group: ${halfHourStart(slot)}–${halfHourStart(slot + 1)}"
            HalfHour.entries.find { it.colour == colour && title == "$hours — ${it.words}" }
                ?: fail(date, "unknown cell of $hours: $colour, \"${quote(title)}\"")
        }
    }

    /** The day, month, year, hour and minute in [parts] as a time. */
    private fun dateTime(parts: List<String>): LocalDateTime {
        val (day, month, year, hour, minute) = parts
        return try {
            date(day, month, year).atTime(LocalTime(hour.toInt(), minute.toInt()))
        } catch (_: IllegalArgumentException) {
            throw ScheduleParseException("no such time: \"$hour:$minute\"")
        }
    }

    private fun date(
        day: String,
        month: String,
        year: String,
    ): LocalDate =
        try {
            LocalDate(year.toInt(), MONTHS.indexOf(month) + 1, day.toInt())
        } catch (_: IllegalArgumentException) {
            throw ScheduleParseException("no such day: \"$day $month $year\"")
        }

    private fun quote(text: String): String = text.trim().take(LONGEST_QUOTE)

    private fun fail(
        date: LocalDate,
        reason: String,
    ): Nothing = throw ScheduleParseException("$date: $reason")
}

/** The state of a half-hour: the number of its [colour] on the site and the [words] of the site's legend for it. */
private enum class HalfHour(
    val colour: String,
    val words: String,
) {
    ON("1", "«Увімкнено», електроенергія наявна"),
    OFF("2", "«Вимкнено», електроенергія відсутня"),
    SWITCHING("3", "Час, необхідний для перемикань. Електроенергії може не бути"),
}
