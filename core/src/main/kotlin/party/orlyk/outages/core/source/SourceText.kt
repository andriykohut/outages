package party.orlyk.outages.core.source

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.format.char
import kotlinx.datetime.plus
import party.orlyk.outages.core.model.TimeRange

/** The groups of an operator that has six queues of two halves each: "1.1", "1.2" and so on to "6.2". */
internal val SIX_QUEUES: List<String> = (1..6).flatMap { listOf("$it.1", "$it.2") }

/** A range of hours in an operator's text, such as "08:00 - 10:00"; its groups are the start and the end. */
internal val SPAN = Regex("""(\d{1,2}:\d{2}) ?[-–] ?(\d{1,2}:\d{2})""")

internal val MONTHS: List<String> =
    listOf(
        "січня",
        "лютого",
        "березня",
        "квітня",
        "травня",
        "червня",
        "липня",
        "серпня",
        "вересня",
        "жовтня",
        "листопада",
        "грудня",
    )

/**
 * A day as posts write it, without its year, such as "17 грудня". Compare a match with a date by [isDayOf], or get its
 * date by [dayNear].
 */
internal val DAY = Regex("""(?<!\d)(\d{1,2}) (${MONTHS.joinToString("|")})""", RegexOption.IGNORE_CASE)

/** The latest day a post can be for, in days after its publication. */
internal const val MAX_DAYS_AHEAD = 2

internal const val MINUTES_PER_DAY = 1440
private const val LAST_MINUTE = MINUTES_PER_DAY - 1

private val LINE_END = Regex("""<br\s*/?>|</(?:p|div|li|tr|td|h[1-6])\s*>""", RegexOption.IGNORE_CASE)

/** A tag, which has no "<" in it: a search that went past the next one would take quadratic time without a ">". */
internal val TAG = Regex("<[^<>]*>")
private val BLANKS = Regex("[\\s\u00a0]+")
private val DATE =
    LocalDate.Format {
        day()
        char('.')
        monthNumber()
        char('.')
        year()
    }
private val DATE_TIME =
    LocalDateTime.Format {
        date(DATE)
        char(' ')
        hour()
        char(':')
        minute()
    }
private val TIME = Regex("""(\d{1,2}):(\d{2})""")

/** The places in this text between each [start] and the first [end] after it, up to a [start] without an [end]. */
private fun String.placesBetween(
    start: String,
    end: String,
): List<IntRange> {
    val places = mutableListOf<IntRange>()
    var at = indexOf(start)
    while (at >= 0) {
        val from = at + start.length
        val to = indexOf(end, from)
        if (to < 0) break
        places += from until to
        at = indexOf(start, to + end.length)
    }
    return places
}

/**
 * Returns what is between each [start] in this text and the first [end] after it, as a pattern like `<p>(.*?)</p>` finds
 * it. Such a pattern reads the rest of the text again for each [start] without an [end], which takes minutes on a malformed
 * page of 1 MiB; the time of this search grows only with the size.
 */
internal fun String.between(
    start: String,
    end: String,
): List<String> = placesBetween(start, end).map { substring(it) }

/** Returns this text without each [start], the first [end] after it, and what is between them. */
internal fun String.without(
    start: String,
    end: String,
): String =
    buildString {
        var kept = 0
        for (place in placesBetween(start, end)) {
            append(this@without, kept, place.first - start.length)
            kept = place.last + 1 + end.length
        }
        append(this@without, kept, this@without.length)
    }

/**
 * Returns the text of the HTML fragment [markup] as lines without blank ones, each with single spaces.
 *
 * A line ends at `<br>` and at the end of a paragraph, `div`, list item, table row or cell, or heading; line breaks in
 * the markup itself are spaces. Other tags leave no gap, because editors split even a number with them. The only
 * entity decoded is `&nbsp;`.
 */
internal fun htmlLines(markup: String): List<String> =
    BLANKS
        .replace(markup.without("<!--", "-->").replace("&nbsp;", " "), " ")
        .replace(LINE_END, "\n")
        .replace(TAG, "")
        .lines()
        .map { BLANKS.replace(it, " ").trim() }
        .filter { it.isNotEmpty() }

/** Whether this match of [DAY] is the day and month of [date]. */
internal fun MatchResult.isDayOf(date: LocalDate): Boolean =
    groupValues[1].toInt() == date.day && groupValues[2].lowercase() == MONTHS[date.month.ordinal]

/** Returns the date of this match of [DAY] in a post of [published], or null if it is not within [MAX_DAYS_AHEAD] days after it. */
internal fun MatchResult.dayNear(published: LocalDate): LocalDate? =
    (0..MAX_DAYS_AHEAD).map { published.plus(it, DateTimeUnit.DAY) }.firstOrNull { isDayOf(it) }

/** Returns the date that [text] writes as "24.12.2026". Throws [ScheduleParseException] if it is not one. */
internal fun dottedDate(text: String): LocalDate =
    try {
        LocalDate.parse(text, DATE)
    } catch (_: IllegalArgumentException) {
        throw ScheduleParseException("not a date: \"$text\"")
    }

/** Returns the date and time that [text] writes as "24.12.2026 09:30". Throws [ScheduleParseException] if it is not one. */
internal fun dottedDateTime(text: String): LocalDateTime =
    try {
        LocalDateTime.parse(text, DATE_TIME)
    } catch (_: IllegalArgumentException) {
        throw ScheduleParseException("not a date and time: \"$text\"")
    }

/**
 * Returns the outages of one day from the start and end times in [spans]. An end of "24:00", "00:00" or "23:59" is
 * the end of the day, which operators write in all three ways. Ranges that touch are kept as given, not merged.
 *
 * @param where names the place in the document for the exception's message.
 * @throws ScheduleParseException for a time that does not exist, a range that does not end after it starts, ranges
 * that overlap or are out of order, or "00:00" to "00:00", which can mean the whole day or nothing.
 */
internal fun outageHours(
    spans: List<Pair<String, String>>,
    where: String,
): List<TimeRange> {
    val ranges = mutableListOf<TimeRange>()
    for ((from, to) in spans) {
        val start = minuteOfDay(from, where)
        val written = minuteOfDay(to, where)
        val end = if (written == LAST_MINUTE || (written == 0 && start > 0)) MINUTES_PER_DAY else written
        if (start >= end) throw ScheduleParseException("$where: \"$from - $to\" does not end after it starts")
        if (ranges.isNotEmpty() && start < ranges.last().end) {
            throw ScheduleParseException("$where: \"$from - $to\" overlaps the range before it or is out of order")
        }
        ranges += TimeRange(start, end)
    }
    return ranges
}

/**
 * Returns the minute of the day of the time in [text], such as "09:30", where "24:00" is 1440.
 *
 * @param where names the place in the document for the exception's message.
 * @throws ScheduleParseException if it is not a time.
 */
internal fun minuteOfDay(
    text: String,
    where: String,
): Int {
    val (hours, minutes) = TIME.matchEntire(text)?.destructured ?: throw ScheduleParseException("$where: not a time: \"$text\"")
    val minuteOfDay = hours.toInt() * 60 + minutes.toInt()
    if (minutes.toInt() > 59 || minuteOfDay > MINUTES_PER_DAY) throw ScheduleParseException("$where: no such time: \"$text\"")
    return minuteOfDay
}
