package party.orlyk.outages.core.source.cherkasy

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.DAY
import party.orlyk.outages.core.source.SPAN
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.htmlLines
import party.orlyk.outages.core.source.isDayOf
import party.orlyk.outages.core.source.outageHours

/**
 * Strict parser for the text of a schedule post of Черкасиобленерго.
 *
 * A post has one line per group, such as "1.1 08:00 - 10:00, 14:00 - 16:00", among lines of ordinary text. The first
 * post for a day lists every group, unless the schedule begins later in the day: then it can leave out groups without
 * outages. An update on the day itself lists only the hours still to come, so it leaves out the groups whose outages
 * are over.
 */
internal object CherkasyPostParser {
    private val GROUP_LINE = Regex("""(\d\.\d) (${SPAN.pattern}(?:, ${SPAN.pattern})*)""")

    /** A group id anywhere in a line, but not a part of a date or a time. */
    private val GROUP_ID = Regex("""(?<!\d)(?<!\d[.,:/])[1-6][./][12](?![\d:])(?!\.\d)""")

    /** The part of a day that a schedule is for, such as "25 грудня з 14:00 до 24:00": [DAY], the start and the end. */
    private val PART_OF_DAY = Regex("""${DAY.pattern} з (\d{1,2}:\d{2}) до (\d{1,2}:\d{2})""", RegexOption.IGNORE_CASE)

    /** The words for a group, "черга", "підчерга" and "група", in any of their forms. */
    private val GROUP_WORD = Regex("чер[гз]|груп", RegexOption.IGNORE_CASE)

    /**
     * Parses the HTML [content] of the post for [date] into a version with every group of [info]. A group has no outages
     * if it is left out by an update published on that date, or by a post that names one part of the day, beginning
     * after midnight, with all listed hours in it.
     *
     * @throws ScheduleParseException if a line other than a group line has a group id or a range of hours in it, a
     * group is unknown or listed twice, its hours make no sense, the text names only other days than [date], no group
     * is listed, or a group is left out by any other post or by one that speaks of groups in a line that is not a group
     * line.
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
            val isForHoursToCome = isUpdate && publishedAt.date >= date
            if (!isForHoursToCome && !isForLaterPartOfDay(date, otherLines, listed.values.flatten())) {
                fail(date, "missing groups: ${missing.joinToString()}")
            }
            // Such a line can say that the hours of the missing groups have not changed.
            otherLines.firstOrNull { GROUP_WORD in it }?.let { fail(date, "missing groups and unrecognised line \"$it\"") }
        }
        return ScheduleVersion(info.id, date, publishedAt, info.groups.associateWith { listed[it].orEmpty() })
    }

    /** Whether [lines] name one part of [date] that begins after midnight, and all [hours] are in it. */
    private fun isForLaterPartOfDay(
        date: LocalDate,
        lines: List<String>,
        hours: List<TimeRange>,
    ): Boolean {
        val named = lines.flatMap { PART_OF_DAY.findAll(it) }.filter { it.isDayOf(date) }
        val (_, _, start, end) = named.singleOrNull()?.destructured ?: return false
        val part = outageHours(listOf(start to end), "$date, part of the day").single()
        return part.start > 0 && hours.all { it.start >= part.start && it.end <= part.end }
    }

    private fun fail(
        date: LocalDate,
        reason: String,
    ): Nothing = throw ScheduleParseException("$date: $reason")
}
