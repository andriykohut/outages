package party.orlyk.outages.core.source.loe

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ScheduleParseException

/**
 * Strict parser for the schedule documents Lvivoblenergo (LOE) publishes.
 *
 * A document is `<div><p>…</p>…</div>`. The text of its paragraphs, with `<b>` tags removed,
 * trimmed and without empty lines, must be exactly: the date line
 * ("Графік погодинних відключень на DD.MM.YYYY"), the publication line
 * ("Інформація станом на HH:MM DD.MM.YYYY"), then one line per group of [GROUPS] in any order,
 * each either "Група X.Y. Електроенергія є." or
 * "Група X.Y. Електроенергії немає з HH:MM до HH:MM[, з HH:MM до HH:MM…]." Anything else is
 * rejected rather than interpreted, except markup between paragraphs (`<div>`, a stray `</br>`),
 * which is ignored. A schedule dated before the day it was published or more than two days
 * after it is rejected too, because only a typo in the date produces one.
 */
object LoeScheduleParser {
    const val SOURCE_ID = "loe"

    /** The latest schedule date accepted, in days after the publication date; LOE's archive never exceeds 1. */
    private const val MAX_DAYS_AHEAD = 2

    /** The twelve LOE outage groups, "1.1" through "6.2". */
    val GROUPS: List<String> = (1..6).flatMap { listOf("$it.1", "$it.2") }

    private val PARAGRAPH = Regex("<p>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("<[^>]*>")
    private val BOLD_TAG = Regex("</?b>")
    private val DATE_LINE = Regex("""Графік погодинних відключень на (\d{2})\.(\d{2})\.(\d{4})""")
    private val PUBLISHED_LINE = Regex("""Інформація станом на (\d{2}):(\d{2}) (\d{2})\.(\d{2})\.(\d{4})""")
    private val POWER_ON_LINE = Regex("""Група (\d+\.\d+)\. Електроенергія є\.""")
    private val OUTAGE_LINE =
        Regex(
            """Група (\d+\.\d+)\. Електроенергії немає (з \d{2}:\d{2} до \d{2}:\d{2}(?:, з \d{2}:\d{2} до \d{2}:\d{2})*)\.""",
        )
    private val RANGE = Regex("""з (\d{2}):(\d{2}) до (\d{2}):(\d{2})""")

    /**
     * Parses one LOE schedule document into a [ScheduleVersion] with [SOURCE_ID] and all [GROUPS].
     *
     * Returns null when [rawHtml] is blank, which is how LOE represents a schedule that is not
     * published yet. A group with no outages maps to an empty list; ranges that touch
     * ("з 06:00 до 09:00, з 09:00 до 10:00") are kept as written, not merged.
     *
     * @throws ScheduleParseException for any other deviation from the format: an unrecognised
     * line or text outside the paragraphs, a missing, duplicate or unknown group, a time
     * that does not exist ("24:00" is valid only as a range end), an empty or reversed range,
     * ranges that overlap or are out of order, or a date before the publication date or more than
     * two days after it.
     */
    fun parse(rawHtml: String): ScheduleVersion? {
        if (rawHtml.isBlank()) return null

        val textOutsideParagraphs = TAG.replace(PARAGRAPH.replace(rawHtml, ""), "")
        if (textOutsideParagraphs.isNotBlank()) fail("text outside paragraphs", textOutsideParagraphs.trim())

        val lines =
            PARAGRAPH
                .findAll(rawHtml)
                .map { BOLD_TAG.replace(it.groupValues[1], "").trim() }
                .filter { it.isNotEmpty() }
                .toList()
        if (lines.size < 2) {
            throw ScheduleParseException("expected a date line and a publication line, found ${lines.size} lines")
        }

        val date = parseDate(lines[0])
        val publishedAt = parsePublishedAt(lines[1])
        if (date < publishedAt.date || date > publishedAt.date.plus(MAX_DAYS_AHEAD, DateTimeUnit.DAY)) {
            fail("date is not within $MAX_DAYS_AHEAD days after publication on ${publishedAt.date}", lines[0])
        }
        val groups = LinkedHashMap<String, List<TimeRange>>()
        for (line in lines.drop(2)) {
            val (group, ranges) = parseGroupLine(line)
            if (group !in GROUPS) fail("unknown group", line)
            if (groups.put(group, ranges) != null) fail("duplicate group", line)
        }
        val missing = GROUPS - groups.keys
        if (missing.isNotEmpty()) throw ScheduleParseException("missing groups: ${missing.joinToString()}")

        return ScheduleVersion(SOURCE_ID, date, publishedAt, groups)
    }

    private fun parseDate(line: String): LocalDate {
        val (day, month, year) = (DATE_LINE.matchEntire(line) ?: fail("expected the date line", line)).destructured
        return try {
            LocalDate(year.toInt(), month.toInt(), day.toInt())
        } catch (_: IllegalArgumentException) {
            fail("no such date", line)
        }
    }

    private fun parsePublishedAt(line: String): LocalDateTime {
        val (hour, minute, day, month, year) =
            (PUBLISHED_LINE.matchEntire(line) ?: fail("expected the publication line", line)).destructured
        return try {
            LocalDateTime(year.toInt(), month.toInt(), day.toInt(), hour.toInt(), minute.toInt())
        } catch (_: IllegalArgumentException) {
            fail("no such date and time", line)
        }
    }

    private fun parseGroupLine(line: String): Pair<String, List<TimeRange>> {
        POWER_ON_LINE.matchEntire(line)?.let { return it.groupValues[1] to emptyList() }
        val match = OUTAGE_LINE.matchEntire(line) ?: fail("unrecognised line", line)
        return match.groupValues[1] to parseRanges(match.groupValues[2], line)
    }

    private fun parseRanges(
        text: String,
        line: String,
    ): List<TimeRange> {
        val ranges = mutableListOf<TimeRange>()
        for (range in RANGE.findAll(text)) {
            val (startHour, startMinute, endHour, endMinute) = range.destructured
            val start = minuteOfDay(startHour, startMinute, line)
            val end = minuteOfDay(endHour, endMinute, line)
            if (start >= end) fail("range does not end after it starts", line)
            if (ranges.isNotEmpty() && start < ranges.last().end) fail("ranges overlap or are out of order", line)
            ranges += TimeRange(start, end)
        }
        return ranges
    }

    private fun minuteOfDay(
        hours: String,
        minutes: String,
        line: String,
    ): Int {
        val hour = hours.toInt()
        val minute = minutes.toInt()
        // "24:00" as a start is caught by the start >= end check in parseRanges.
        val exists = minute < 60 && (hour < 24 || (hour == 24 && minute == 0))
        if (!exists) fail("no such time $hours:$minutes", line)
        return hour * 60 + minute
    }

    private fun fail(
        reason: String,
        line: String,
    ): Nothing = throw ScheduleParseException("$reason: \"$line\"")
}
