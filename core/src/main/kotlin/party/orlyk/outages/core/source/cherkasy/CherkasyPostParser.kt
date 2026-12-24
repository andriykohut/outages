package party.orlyk.outages.core.source.cherkasy

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SPAN
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.htmlLines
import party.orlyk.outages.core.source.outageHours

/**
 * Strict parser for the text of a schedule post of Черкасиобленерго.
 *
 * A post has one line per group, such as "1.1 08:00 - 10:00, 14:00 - 16:00", among lines of ordinary text. The first
 * post for a day lists every group. An update on the day itself lists only the hours still to come, so it leaves out
 * the groups whose outages are over.
 */
internal object CherkasyPostParser {
    private val MONTHS =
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

    /** A day as posts write it, without its year, such as "17 грудня". Compare a match with a date by [isDayOf]. */
    val DAY = Regex("""(?<!\d)(\d{1,2}) (${MONTHS.joinToString("|")})""", RegexOption.IGNORE_CASE)

    private val GROUP_LINE = Regex("""(\d\.\d) (${SPAN.pattern}(?:, ${SPAN.pattern})*)""")

    /** A group id anywhere in a line, but not a part of a date or a time. */
    private val GROUP_ID = Regex("""(?<!\d)(?<!\d[.,:/])[1-6][./][12](?![\d:])(?!\.\d)""")

    /** The words for a group, "черга", "підчерга" and "група", in any of their forms. */
    private val GROUP_WORD = Regex("чер[гз]|груп", RegexOption.IGNORE_CASE)

    /** Whether this match of [DAY] is the day and month of [date]. */
    fun MatchResult.isDayOf(date: LocalDate): Boolean =
        groupValues[1].toInt() == date.day && groupValues[2].lowercase() == MONTHS[date.month.ordinal]

    /**
     * Parses the HTML [content] of the post for [date] into a version with every group of [info]. A group that an
     * update published on that date leaves out has no outages.
     *
     * @throws ScheduleParseException if a line other than a group line has a group id or a range of hours in it, a
     * group is unknown or listed twice, its hours make no sense, the text names only other days than [date], no group
     * is listed, or a group is left out by a first post, by an update published before [date], or by one that speaks
     * of groups in a line that is not a group line.
     */
    fun parse(
        info: SourceInfo,
        date: LocalDate,
        publishedAt: LocalDateTime,
        isUpdate: Boolean,
        content: String,
    ): ScheduleVersion {
        val listed = mutableMapOf<String, List<TimeRange>>()
        val otherLines = mutableListOf<String>()
        for (line in htmlLines(content)) {
            val match = GROUP_LINE.matchEntire(line)
            if (match == null) {
                if (SPAN in line || GROUP_ID in line) fail(date, "unrecognised line \"$line\"")
                otherLines += line
                continue
            }
            val group = match.groupValues[1]
            if (group !in info.groups) fail(date, "unknown group in \"$line\"")
            val spans = SPAN.findAll(match.groupValues[2]).map { it.groupValues[1] to it.groupValues[2] }
            if (listed.put(group, outageHours(spans.toList(), "$date, group $group")) != null) fail(date, "group $group is listed twice")
        }
        val days = otherLines.flatMap { DAY.findAll(it) }
        if (days.isNotEmpty() && days.none { it.isDayOf(date) }) fail(date, "the text is for \"${days.first().value}\"")
        if (listed.isEmpty()) fail(date, "no group lines")
        val missing = info.groups - listed.keys
        if (missing.isNotEmpty()) {
            if (!isUpdate || publishedAt.date < date) fail(date, "missing groups: ${missing.joinToString()}")
            // Such a line can say that the hours of the missing groups have not changed.
            otherLines.firstOrNull { GROUP_WORD in it }?.let { fail(date, "missing groups and unrecognised line \"$it\"") }
        }
        return ScheduleVersion(info.id, date, publishedAt, info.groups.associateWith { listed[it].orEmpty() })
    }

    private fun fail(
        date: LocalDate,
        reason: String,
    ): Nothing = throw ScheduleParseException("$date: $reason")
}
