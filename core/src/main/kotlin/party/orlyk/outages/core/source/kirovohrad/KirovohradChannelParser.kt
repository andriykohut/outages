package party.orlyk.outages.core.source.kirovohrad

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ChannelMessage
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.EmergencyAnnouncement
import party.orlyk.outages.core.source.MAX_DAYS_AHEAD
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.channelMessages
import party.orlyk.outages.core.source.dottedDate
import party.orlyk.outages.core.source.outageHours
import party.orlyk.outages.core.source.withNotice

/**
 * Strict parser for the public page of the Telegram channel in which Кіровоградобленерго publishes its schedules.
 *
 * A schedule is one message for one day: a line that names the day, and a line such as "Черга 1.1: 08-10, 16-18:30" for
 * each group with outages. An update is another such message with the whole day: it repeats the hours that are over, and
 * shortens an outage that has ended early. A message without groups can call the day's schedule off.
 *
 * Emergency shutdowns are of two kinds, ГАВ and СГАВ. Messages of their own announce them and say when they are over,
 * and leave the hours as they are.
 */
internal object KirovohradChannelParser {
    private const val CHANNEL = "SvitloKropyvnytskyiMisto"

    private const val DATE = """(\d{2}\.\d{2}\.\d{4})"""
    private const val OPERATOR = "НЕК (?:«|&quot;)Укренерго(?:»|&quot;)"
    private const val ORDER = "за розпорядженням $OPERATOR"

    /** The first line of some messages, which names the day too. */
    private val HEADER = Regex("""[^\p{L}\d]*$DATE - Графік погодинних відключень""", RegexOption.IGNORE_CASE)

    /** The line of a schedule that names its day, before or after the [ORDER]. */
    private val ANNOUNCEMENT =
        Regex(
            """(?:(?:На )?$DATE $ORDER|$ORDER $DATE) """ +
                """(?:буде діяти наступний графік|буде застосовано графік|внесено зміни до графіка) погодинних відключень \(ГПВ\)""" +
                """(?: станом на \d{2}:\d{2} \d{2}\.\d{2}\.\d{4})?:""",
            RegexOption.IGNORE_CASE,
        )

    /**
     * The line that calls the schedule of a day off, sometimes from a time on, as in "24.12.2026 з 17:00 графіки … (ГПВ)
     * скасовано". It is known as a whole, because more words can limit it to some hours or groups.
     */
    private val CALLED_OFF =
        Regex(
            """[^\p{L}\d]*(?:Повідомляємо, що )?(?:$ORDER )?$DATE(?: [зо] (\d{2}):(\d{2}))?(?: $ORDER| за наказом $OPERATOR)? """ +
                """(?:(?:застосування |дію )?графік[аи] погодинних відключень \(ГПВ\)|ГПВ та ГОП) """ +
                """(?:тимчасово )?(?:скасовано|не планується)(?: до (?:нового|окремого) розпорядження)?\.?""",
            RegexOption.IGNORE_CASE,
        )

    /** The first line of an outlook for a day, which can list groups. The day's schedule comes in a later message. */
    private val FORECAST = Regex("""^\P{L}*Попередній прогноз""", RegexOption.IGNORE_CASE)

    private const val HOURS = """(\d{1,2}(?::\d{2})?)-(\d{1,2}(?::\d{2})?)"""
    private val SPAN = Regex(HOURS)
    private val GROUP_LINE = Regex("""Черга (\d\.\d): (-|$HOURS(?:, $HOURS)*)""")

    /** A word for groups, but not "черговий", which means "on duty" or "another". */
    private val QUEUES = Regex("черг(?!ов)", RegexOption.IGNORE_CASE)

    /** Marks of a message about a schedule, so that one in a form not known above is reported and not missed. */
    private val GROUP = Regex("""Черг\p{L}* \d\.\d""", RegexOption.IGNORE_CASE)
    private const val NOT_IN_FORCE = "(?:не (?:застосов|план|ді|буд)|скасов)"
    private val ABOUT_CALLING_OFF = Regex("ГПВ[^.!?]*$NOT_IN_FORCE|$NOT_IN_FORCE[^.!?]*ГПВ", RegexOption.IGNORE_CASE)
    private const val SCHEDULE = "(?:ГПВ|погодинних відключень)"
    private val DATED_SCHEDULE = Regex("$DATE.*$SCHEDULE|$SCHEDULE.*$DATE", RegexOption.IGNORE_CASE)

    /**
     * An announcement about emergency shutdowns, which starts with its time, as in "16.11.26 в 16:27 …" or
     * "22.01.2026 з 08 год. 24 хв. …". Its group is the rest of the sentence.
     */
    private val EMERGENCY =
        Regex(
            """^[^\p{L}\d]*(?:\d{2}\.\d{2}\.\d{2}(?:\d{2})? )?[взуо] \d{1,2}(?:[:.]\d{2}(?: ?год\.)?| ?год\. ?\d{2} ?хв\.) ([^.!?]*)""",
            RegexOption.IGNORE_CASE,
        )

    /** The kind of the shutdowns, with their queues if only some are named, as in "ГАВ 4, 5 чергу". */
    private val EMERGENCY_KIND = Regex("""(?<!\p{L})С?ГАВ(?!\p{L})(?: [\d, ]+ чергу)?""")
    private val EMERGENCY_STARTS = Regex("(?<!не |буде )(?:введено в дію|застосовано|відключаємо)", RegexOption.IGNORE_CASE)
    private val EMERGENCY_ENDS = Regex("(?<!не |буде )(?:скасовано|відміна)", RegexOption.IGNORE_CASE)

    /**
     * A message that is about a schedule; [date] is null if it does not tell one day near its publication in one of the
     * known forms. [calledOffFrom] is the minute of the day from which there is no schedule, or null if the message
     * lists the hours.
     */
    private class Schedule(
        val lines: List<String>,
        val publishedAt: LocalDateTime,
        val date: LocalDate?,
        val calledOffFrom: Int?,
    )

    /**
     * Parses the newest schedule on [page] for [today] and for the day after it, each into a version with every group
     * of [info]. A group that the schedule does not list has no outages. A day without a message is left out.
     *
     * A schedule that was called off keeps its hours up to then. The version for [today] has the notice of emergency
     * shutdowns that were announced on that day and are not over.
     *
     * A newest schedule that does not parse is a parse failure and is not replaced by an older one: when it lists no
     * group, an unknown one or one twice, its hours make no sense, or another line has a range of hours or is about
     * groups. The same goes for one called off from a later time when the hours until then are not on [page].
     * So is a message in another form that names a group, gives a date for a schedule or calls schedules off, unless a
     * schedule for [today] is newer.
     *
     * @throws ScheduleParseException if the page has no messages with text, or a schedule or an announcement has no
     * publication time.
     */
    fun parse(
        info: SourceInfo,
        today: LocalDate,
        page: String,
    ): CurrentResult {
        val messages = channelMessages(CHANNEL, page)
        val schedules = messages.mapNotNull(::schedule).sortedBy { it.publishedAt }
        val emergencies = messages.mapNotNull(::emergency)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = withoutDay(schedules, today).toMutableList()
        for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
            val ofDay = schedules.filter { it.date == date }
            if (ofDay.isEmpty()) continue
            try {
                val version = ScheduleVersion(info.id, date, ofDay.last().publishedAt, hours(info, date, ofDay))
                versions += if (date == today) version.withNotice(emergencies) else version
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        return CurrentResult(versions, failures)
    }

    /** The schedule in [message], or null if it is about something else. */
    private fun schedule(message: ChannelMessage): Schedule? {
        val lines = message.lines
        if (lines.isEmpty() || FORECAST in lines.first()) return null
        val namesGroups = lines.any { GROUP in it }
        val aboutSchedules = lines.filter { DATED_SCHEDULE in it || ABOUT_CALLING_OFF in it }
        if (!namesGroups && aboutSchedules.isEmpty()) return null

        val publishedAt = message.publishedAt()
        val (headers, others) = aboutSchedules.partition { HEADER.matches(it) }

        fun date(day: String): LocalDate? {
            val days = headers.map { checkNotNull(HEADER.matchEntire(it)).groupValues[1] } + day
            return days.distinct().singleOrNull()?.let { dayNear(it, publishedAt.date) }
        }

        val list = lines.mapNotNull { ANNOUNCEMENT.matchEntire(it) }.singleOrNull()
        val end = others.singleOrNull()?.let { CALLED_OFF.matchEntire(it) }
        return when {
            list != null && lines.none { ABOUT_CALLING_OFF in it } -> {
                val (before, after) = list.destructured
                Schedule(lines, publishedAt, date(before + after), calledOffFrom = null)
            }

            end != null && !namesGroups -> {
                val (day, hour, minute) = end.destructured
                val date = date(day)
                val from = if (hour.isEmpty()) minuteOf(date ?: publishedAt.date, publishedAt) else hour.toInt() * 60 + minute.toInt()
                Schedule(lines, publishedAt, date, from)
            }

            else -> {
                Schedule(lines, publishedAt, date = null, calledOffFrom = null)
            }
        }
    }

    /** The minute of [date] at [time], or 0 if the day has not begun by then. */
    private fun minuteOf(
        date: LocalDate,
        time: LocalDateTime,
    ): Int = if (time.date < date) 0 else time.hour * 60 + time.minute

    /** The date that [text] writes, or null if it is not one from [published] to [MAX_DAYS_AHEAD] days after it. */
    private fun dayNear(
        text: String,
        published: LocalDate,
    ): LocalDate? =
        try {
            dottedDate(text).takeIf { published.daysUntil(it) in 0..MAX_DAYS_AHEAD }
        } catch (_: ScheduleParseException) {
            null
        }

    private fun withoutDay(
        schedules: List<Schedule>,
        today: LocalDate,
    ): List<ScheduleParseException> {
        val newestToday = schedules.lastOrNull { it.date == today }?.publishedAt
        return schedules
            .filter { it.date == null && it.publishedAt.date.plus(MAX_DAYS_AHEAD, DateTimeUnit.DAY) >= today }
            .filter { newestToday == null || it.publishedAt > newestToday }
            .map {
                ScheduleParseException(
                    "the message of ${it.publishedAt} is about a schedule but does not tell its day in a known form",
                )
            }
    }

    /** The hours of [date] by its [schedules], oldest first: the newest list, without what was called off after it. */
    private fun hours(
        info: SourceInfo,
        date: LocalDate,
        schedules: List<Schedule>,
    ): Map<String, List<TimeRange>> {
        val newestList = schedules.indexOfLast { it.calledOffFrom == null }
        val listed = if (newestList < 0) emptyMap() else listedHours(info, date, schedules[newestList].lines)
        val end = schedules.drop(newestList + 1).minOfOrNull { checkNotNull(it.calledOffFrom) }
        if (newestList < 0 && end != null && end > minuteOf(date, schedules.last().publishedAt)) {
            fail(date, "called off from a later time, and its hours until then are not on the page")
        }
        return info.groups.associateWith { group ->
            val ranges = listed[group].orEmpty()
            if (end == null) ranges else ranges.filter { it.start < end }.map { TimeRange(it.start, minOf(it.end, end)) }
        }
    }

    private fun listedHours(
        info: SourceInfo,
        date: LocalDate,
        lines: List<String>,
    ): Map<String, List<TimeRange>> {
        val groups = mutableMapOf<String, List<TimeRange>>()
        for (line in lines) {
            val match = GROUP_LINE.matchEntire(line)
            if (match == null) {
                if (SPAN in line || QUEUES in line) fail(date, "unrecognised line \"$line\"")
                continue
            }
            val group = match.groupValues[1]
            if (group !in info.groups) fail(date, "unknown group in \"$line\"")
            val spans = SPAN.findAll(match.groupValues[2]).map { clock(it.groupValues[1]) to clock(it.groupValues[2]) }
            if (groups.put(group, outageHours(spans.toList(), "$date, group $group")) != null) fail(date, "group $group is listed twice")
        }
        // Can also mean that no group has outages, but a list that moved into a picture looks the same.
        if (groups.isEmpty()) fail(date, "no groups in the schedule")
        return groups
    }

    /** "08" and "08:30" as "08:00" and "08:30". */
    private fun clock(text: String): String = if (':' in text) text else "$text:00"

    /** The announcement in [message], or null if it has none. One that has both a start and an end counts as a start. */
    private fun emergency(message: ChannelMessage): EmergencyAnnouncement? {
        val text =
            message.lines
                .firstNotNullOfOrNull { EMERGENCY.find(it) }
                ?.groupValues
                ?.get(1) ?: return null
        val kind = EMERGENCY_KIND.find(text)?.value ?: return null
        val starts = EMERGENCY_STARTS in text
        return if (starts || EMERGENCY_ENDS in text) EmergencyAnnouncement(message.publishedAt(), starts, kind) else null
    }

    private fun fail(
        date: LocalDate,
        reason: String,
    ): Nothing = throw ScheduleParseException("$date: $reason")
}
