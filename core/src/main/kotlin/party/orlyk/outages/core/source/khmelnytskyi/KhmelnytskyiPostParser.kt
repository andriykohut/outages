package party.orlyk.outages.core.source.khmelnytskyi

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.DAY
import party.orlyk.outages.core.source.SPAN
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.dottedDate
import party.orlyk.outages.core.source.htmlLines
import party.orlyk.outages.core.source.isDayOf
import party.orlyk.outages.core.source.outageHours
import party.orlyk.outages.core.source.withPastHoursOf
import kotlin.time.Duration.Companion.hours

/**
 * Strict parser for a schedule post of Хмельницькобленерго.
 *
 * A post is for one day and holds every version of its schedule, the newest first. A version has a line that names the
 * day and, for an update, its time; a heading; and a line for each group that has outages, such as
 * "Підчерга 1.1 – 06:00-08:00; 11:00-14:00.". There are two kinds of lists:
 * - a whole schedule, in which a group that is not named has no outages. An update on the day itself often lists only
 *   the hours still to come;
 * - "Додаткові години", which adds hours to the version below it when it names a few groups. When it names all of them,
 *   it is a whole schedule too.
 */
internal object KhmelnytskyiPostParser {
    private const val POST_START = "<div class=\"post\">"
    private const val POST_END = "<div class=\"page__arrows-wrapper\">"
    private const val VERSION_START = "За розпорядженням НЕК «Укренерго»"
    private const val WHOLE_HEADING = "Години відсутності електроенергії"
    private const val ADDED_HEADING = "Додатков"

    /** The most groups a list of added hours names; one that names more, but not all, could mean either. */
    private const val MOST_ADDED_GROUPS = 6

    /** First versions come out in the evening before the day, so an update with an earlier time is from the day itself. */
    private val EARLIEST_FIRST_VERSION = LocalTime(15, 0)

    /**
     * How long before the time in its line an update can come out. The post for 15 November 2026 has an update that is of
     * 17:10 by its title and of 17:30 by its line.
     */
    private val LONGEST_LEAD = 1.hours

    private val UPDATED = Regex("""(\d{1,2}):(\d{2})(?:, (\d{2}\.\d{2}\.\d{4}))?\)""")
    private val DOTTED_DATE = Regex("""\d{2}\.\d{2}\.\d{4}""")
    private val GROUP_LINE = Regex("""Підчерга (\d\.\d)\.? ?[-–] ?(.+?)\.?""")
    private val HOURS = Regex("""${SPAN.pattern}(?:; ?${SPAN.pattern})*;?""")
    private val NO_OUTAGES = setOf("вимкнень немає", "без відключень")

    /** What only a group line should have, besides a range of hours. */
    private val ABOUT_GROUPS = Regex("""(?<![\d.])[1-6]\.[12](?![\d.])|підчерг|без змін""", RegexOption.IGNORE_CASE)

    private class Version(
        val firstLine: String,
        val heading: String?,
        val groups: Map<String, List<TimeRange>>,
    )

    /** When a version was made; [date] is null if its line gives only the time. */
    private class Made(
        val time: LocalTime,
        val date: LocalDate?,
    )

    /**
     * Parses [page], the post for [date] that was published on [postedOn], into the schedule after all its updates,
     * with every group of [info]. It counts as published when its newest update was made, or at the start of [postedOn]
     * if no version gives a time.
     *
     * The time of an update mostly comes without a date. It is then from [date] or the day before, but not from before
     * [postedOn], by the order of the versions, the hours it lists, and [now], the time of reading. An update can be
     * read a little before its time, so the result can count as published after [now].
     *
     * @throws ScheduleParseException if there is no such post or no version in it, a line comes before the first
     * version, a version is for another day, gives its time in an unknown form, has no groups or another number of them
     * than its heading allows, a group is unknown or listed twice, its hours make no sense, or another line can be
     * about groups or hours.
     */
    fun parse(
        info: SourceInfo,
        date: LocalDate,
        postedOn: LocalDate,
        now: LocalDateTime,
        page: String,
    ): ScheduleVersion {
        val versions = versions(info, date, page).asReversed()
        val times = times(date, postedOn, now, versions)
        var schedule = ScheduleVersion(info.id, date, postedOn.atTime(0, 0), emptyMap())
        for ((version, madeAt) in versions.zip(times)) {
            val publishedAt = madeAt ?: schedule.publishedAt
            schedule =
                if (isAddition(info, date, version)) {
                    if (schedule.groups.isEmpty()) fail(date, "added hours with no schedule below them")
                    val groups = schedule.groups.mapValues { (group, hours) -> joined(hours + version.groups[group].orEmpty()) }
                    schedule.copy(publishedAt = publishedAt, groups = groups)
                } else {
                    val listed = ScheduleVersion(info.id, date, publishedAt, info.groups.associateWith { version.groups[it].orEmpty() })
                    val leavesOutPastHours = madeAt != null && !version.hasHoursBefore(madeAt.time)
                    if (leavesOutPastHours) listed.withPastHoursOf(schedule) else listed
                }
        }
        return schedule
    }

    /** The versions in the order of the post, the newest first. */
    private fun versions(
        info: SourceInfo,
        date: LocalDate,
        page: String,
    ): List<Version> {
        val start = page.indexOf(POST_START)
        val end = page.indexOf(POST_END, startIndex = start.coerceAtLeast(0))
        if (start < 0 || end < 0) fail(date, "no post on the page")

        val versions = mutableListOf<MutableList<String>>()
        for (line in htmlLines(page.substring(start, end))) {
            when {
                line.startsWith(VERSION_START) -> versions += mutableListOf(line)
                versions.isNotEmpty() -> versions.last() += line
                else -> fail(date, "a line before the first version: \"$line\"")
            }
        }
        if (versions.isEmpty()) fail(date, "no schedule in the post")
        return versions.map { version(info, date, it) }
    }

    private fun version(
        info: SourceInfo,
        date: LocalDate,
        lines: List<String>,
    ): Version {
        val firstLine = lines.first()
        checkDay(date, firstLine)
        var heading: String? = null
        val groups = mutableMapOf<String, List<TimeRange>>()
        for (line in lines.drop(1)) {
            if (line.startsWith(WHOLE_HEADING) || line.startsWith(ADDED_HEADING)) {
                if (heading != null || groups.isNotEmpty()) fail(date, "a second heading \"$line\"")
                heading = line
                continue
            }
            val match = GROUP_LINE.matchEntire(line)
            if (match == null) {
                if (isAboutHours(line)) fail(date, "unrecognised line \"$line\"")
                continue
            }
            val group = match.groupValues[1]
            if (group !in info.groups) fail(date, "unknown group in \"$line\"")
            if (groups.put(group, hours(date, line, match.groupValues[2])) != null) fail(date, "group $group is listed twice")
        }
        if (groups.isEmpty()) fail(date, "no group lines after \"$firstLine\"")
        return Version(firstLine, heading, groups)
    }

    private fun isAboutHours(line: String): Boolean = ABOUT_GROUPS in line || SPAN in line

    private fun checkDay(
        date: LocalDate,
        firstLine: String,
    ) {
        val beforeTime = UPDATED.find(firstLine)?.let { firstLine.substring(0, it.range.first) } ?: firstLine
        val dotted = DOTTED_DATE.findAll(beforeTime).map { dottedDate(it.value) == date }
        val named = DAY.findAll(beforeTime).map { it.isDayOf(date) }
        val days = (dotted + named).toList()
        if (days.isEmpty() || false in days) fail(date, "a version for another day: \"$firstLine\"")
    }

    private fun hours(
        date: LocalDate,
        line: String,
        text: String,
    ): List<TimeRange> {
        if (text in NO_OUTAGES) return emptyList()
        if (!HOURS.matches(text)) fail(date, "unrecognised line \"$line\"")
        return outageHours(SPAN.findAll(text).map { it.groupValues[1] to it.groupValues[2] }.toList(), "$date, \"$line\"")
    }

    /** Whether [version] only adds hours to the one below it. */
    private fun isAddition(
        info: SourceInfo,
        date: LocalDate,
        version: Version,
    ): Boolean {
        val count = version.groups.size
        val isWhole = count == info.groups.size || version.heading?.startsWith(WHOLE_HEADING) == true
        if (isWhole) return false
        if (version.heading == null || count > MOST_ADDED_GROUPS) fail(date, "$count groups after \"${version.firstLine}\"")
        return true
    }

    /** When each of [versions], the oldest first, was made, or null for one that does not say. */
    private fun times(
        date: LocalDate,
        postedOn: LocalDate,
        now: LocalDateTime,
        versions: List<Version>,
    ): List<LocalDateTime?> {
        val dayBefore = date.minus(1, DateTimeUnit.DAY)
        val latest = now.toInstant(Kyiv.zone) + LONGEST_LEAD
        var previous: LocalDateTime? = null
        return versions.map { version ->
            val made = made(date, version.firstLine) ?: return@map null
            val before = previous
            val day =
                when {
                    made.date != null -> made.date
                    before != null -> if (made.time < before.time) date else before.date
                    postedOn >= date -> date
                    made.time >= EARLIEST_FIRST_VERSION && version.hasHoursBefore(made.time) -> dayBefore
                    date.atTime(made.time).toInstant(Kyiv.zone) > latest -> dayBefore
                    else -> date
                }
            if (day != date && day != dayBefore) fail(date, "an update of another day: \"${version.firstLine}\"")
            day.atTime(made.time).also { previous = it }
        }
    }

    private fun made(
        date: LocalDate,
        firstLine: String,
    ): Made? {
        val updated = UPDATED.find(firstLine)
        if (updated == null) {
            val withoutDays = firstLine.replace(DOTTED_DATE, "").replace(DAY, "")
            if (withoutDays.any { it.isDigit() }) fail(date, "unrecognised time: \"$firstLine\"")
            return null
        }
        val (hour, minute, day) = updated.destructured
        val time =
            try {
                LocalTime(hour.toInt(), minute.toInt())
            } catch (_: IllegalArgumentException) {
                fail(date, "no such time: \"$firstLine\"")
            }
        return Made(time, if (day.isEmpty()) null else dottedDate(day))
    }

    /** Whether this version lists an outage that was over at [time] of the day. */
    private fun Version.hasHoursBefore(time: LocalTime): Boolean {
        val minute = time.hour * 60 + time.minute
        return groups.values.any { hours -> hours.any { it.end <= minute } }
    }

    /** Returns [hours] in order, with those that overlap or touch as one. */
    private fun joined(hours: List<TimeRange>): List<TimeRange> {
        val joined = mutableListOf<TimeRange>()
        for (range in hours.sortedBy { it.start }) {
            val last = joined.lastOrNull()
            if (last != null && range.start <= last.end) {
                joined[joined.lastIndex] = TimeRange(last.start, maxOf(last.end, range.end))
            } else {
                joined += range
            }
        }
        return joined
    }

    private fun fail(
        date: LocalDate,
        reason: String,
    ): Nothing = throw ScheduleParseException("$date: $reason")
}
