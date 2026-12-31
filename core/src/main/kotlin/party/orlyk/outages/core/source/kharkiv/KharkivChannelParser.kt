package party.orlyk.outages.core.source.kharkiv

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ChannelMessage
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.DAY
import party.orlyk.outages.core.source.EmergencyAnnouncement
import party.orlyk.outages.core.source.MAX_DAYS_AHEAD
import party.orlyk.outages.core.source.MINUTES_PER_DAY
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.channelMessages
import party.orlyk.outages.core.source.dayNear
import party.orlyk.outages.core.source.outageHours
import party.orlyk.outages.core.source.withNotice

/**
 * Strict parser for the public page of the Telegram channel in which Харківобленерго publishes its schedules.
 *
 * A schedule is one message for one day: an announcement that names the day, and a line for each group, such as
 * "1.1 07:00-10:30; 17:30-21:00", or "2.1 не вимикається" for a group without outages. An update is another such message.
 *
 * When the schedules are in force for a part of the day, the operator often lists only the groups that have outages.
 *
 * Emergency shutdowns are announced, and sometimes called off, in messages of their own, which leave the hours as they
 * are. The channel also has messages that only explain such shutdowns, so an announcement counts only in a known wording.
 */
internal object KharkivChannelParser {
    /** The weekdays from Monday on, as in "у четвер, 24 грудня". Friday has any of three apostrophes. */
    private val WEEKDAYS = listOf("понеділок", "вівторок", "середу", "четвер", "п['’ʼ]ятницю", "суботу", "неділю")

    /** The hours in which the schedules are in force. */
    private const val IN_FORCE = """з (\d{1,2}:\d{2}) до (\d{1,2}:\d{2})"""
    private val IN_FORCE_SPAN = Regex(IN_FORCE)
    private val FIRST =
        Regex(
            "(?:[ув] (${WEEKDAYS.joinToString("|")})|сьогодні), ${DAY.pattern}, $IN_FORCE(?: та $IN_FORCE)* " +
                ".*(?:будуть діяти|діють|діятимуть) графіки погодинних відключень",
            RegexOption.IGNORE_CASE,
        )
    private val UPDATE =
        Regex("""Оновлений графік погодинних відключень \(ГПВ\) у Харківській області на ${DAY.pattern}:""", RegexOption.IGNORE_CASE)

    private const val NOT_IN_FORCE = "(?:не (?:застосов|ді|буд)|скасов)"

    /** A range of hours. The operator types it with any dash, and once wrote "17:00:20:30". */
    private const val HOURS = """(\d{1,2}:\d{2}) ?[-–—:] ?(\d{1,2}:\d{2})"""
    private val SPAN = Regex(HOURS)
    private val GROUP_LINE = Regex("""(\d\.\d) (?:($HOURS(?:; ?$HOURS)*);?|не вимикається)""")
    private val GROUP_START = Regex("""^\d\.\d(?!\d)""")

    /**
     * A sentence that says that the schedules are not in force, such as "графіки погодинних відключень скасовано". The atomic
     * groups stop at the first of the words that they look for: with each of the later ones tried too, the time would grow
     * with the cube of the line's length.
     */
    private val CALLED_OFF =
        Regex(
            "(?>графік[^.!?]*?погодинних відключень|ГПВ)[^.!?]*$NOT_IN_FORCE|" +
                "$NOT_IN_FORCE(?:[^.!?]*ГПВ|(?>[^.!?]*?графік)[^.!?]*погодинних відключень)",
            RegexOption.IGNORE_CASE,
        )

    /**
     * What a sentence says of emergency shutdowns that are called off, which says nothing of the schedules. It has no word
     * about schedules in it, so "аварійні відключення та графіки погодинних відключень скасовано" is not one.
     */
    private val EMERGENCY_CALLED_OFF =
        Regex("""аварійні (?:відключення|обмеження)(?:(?!графік|погодинн|ГПВ)[^.!?])*?скасован[оі]""", RegexOption.IGNORE_CASE)

    /** The start of a sentence, with the symbols before its first word. */
    private const val SENTENCE_START = """(?:^|[.!?])[^\p{L}\d.!?]*"""

    /** The rest of a sentence that is not a question. */
    private const val STATEMENT_END = "[^.!?]*(?:[.!]|$)"

    /**
     * A sentence that announces emergency shutdowns. Its first words are part of the wording, because a sentence such as
     * "Якщо у вашому регіоні застосовано аварійні відключення, …" announces nothing.
     */
    private val EMERGENCY_STARTS =
        Regex(
            SENTENCE_START +
                "(?:на Харківщині застосовано (?:графіки )?аварійн(?:их|і) відключен(?:ь|ня)" +
                "|(?:у зв[^.!?]*, )?наразі застосовуються аварійні відключення)" + STATEMENT_END,
            RegexOption.IGNORE_CASE,
        )

    /** A sentence that says that they are over, not that they are still on ("не скасовано") or will end ("буде скасовано"). */
    private val EMERGENCY_ENDS =
        Regex(
            SENTENCE_START + "аварійні (?:відключення|обмеження)(?:(?! не | буд)[^.!?])*скасован[оі]" + STATEMENT_END,
            RegexOption.IGNORE_CASE,
        )

    /**
     * A message that is about a schedule; [date] is null if it does not tell one day near its publication in one of the
     * known forms.
     */
    private class Schedule(
        val lines: List<String>,
        val publishedAt: LocalDateTime,
        val date: LocalDate?,
    )

    /**
     * Parses the newest schedule on [page] for [today] and for the day after it, each into a version with every group
     * of [info]. A day without a message is left out.
     *
     * The version for [today] has the notice of emergency shutdowns that were announced on that day and not called off
     * since, with the time of the first such announcement. It is as new as the newest of the messages that it comes from.
     *
     * A newest schedule that does not parse is a parse failure and is not replaced by an older one: when a group is
     * missing, unknown or listed twice, its hours make no sense, another line has a group or a range of hours in it,
     * or the weekday is not that of the date. So is a message in another form that has a group or a range of hours or calls
     * schedules off, unless a schedule for [today] is newer.
     *
     * Only a list that [isShortList] accepts can lack groups; they have no outages.
     *
     * @throws ScheduleParseException if the page has no messages with text, or a schedule or an announcement has no
     * publication time.
     */
    fun parse(
        info: SourceInfo,
        today: LocalDate,
        page: String,
    ): CurrentResult {
        val messages = channelMessages("kharkivenergy", page)
        val schedules = schedules(messages)
        val emergencies = emergencies(messages)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = withoutDay(schedules, today).toMutableList()
        for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
            val newest = schedules.filter { it.date == date }.maxByOrNull { it.publishedAt } ?: continue
            try {
                val version = version(info, date, newest)
                versions += if (date == today) version.withNotice(emergencies) else version
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        return CurrentResult(versions, failures)
    }

    private fun schedules(messages: List<ChannelMessage>): List<Schedule> =
        messages.mapNotNull { message ->
            val days = message.lines.flatMap { FIRST.findAll(it) + UPDATE.findAll(it) }
            if (days.isEmpty() && message.lines.none { GROUP_START in it || SPAN in it || callsOffSchedules(it) }) return@mapNotNull null
            val publishedAt = message.publishedAt()
            Schedule(message.lines, publishedAt, days.singleOrNull()?.let { DAY.find(it.value) }?.dayNear(publishedAt.date))
        }

    private fun callsOffSchedules(line: String): Boolean = CALLED_OFF in EMERGENCY_CALLED_OFF.replace(line, "")

    /**
     * The announcements in [messages]. One that has both a start and an end counts as a start: a notice too many costs
     * less than a missing one.
     */
    private fun emergencies(messages: List<ChannelMessage>): List<EmergencyAnnouncement> =
        messages.mapNotNull { message ->
            val starts = message.lines.any { EMERGENCY_STARTS in it }
            if (starts || message.lines.any { EMERGENCY_ENDS in it }) EmergencyAnnouncement(message.publishedAt(), starts) else null
        }

    private fun withoutDay(
        schedules: List<Schedule>,
        today: LocalDate,
    ): List<ScheduleParseException> {
        val newestToday = schedules.filter { it.date == today }.maxOfOrNull { it.publishedAt }
        return schedules
            .filter { it.date == null && it.publishedAt.date.plus(MAX_DAYS_AHEAD, DateTimeUnit.DAY) >= today }
            .filter { newestToday == null || it.publishedAt > newestToday }
            .map {
                ScheduleParseException(
                    "the message of ${it.publishedAt} is about a schedule but does not tell its day in a known form",
                )
            }
    }

    private fun version(
        info: SourceInfo,
        date: LocalDate,
        schedule: Schedule,
    ): ScheduleVersion {
        val groups = mutableMapOf<String, List<TimeRange>>()
        var inForce = emptyList<TimeRange>()
        for (line in schedule.lines) {
            FIRST.find(line)?.let { headline ->
                checkDay(date, schedule.publishedAt.date, headline.groupValues[1])
                val spans = IN_FORCE_SPAN.findAll(headline.value).map { it.groupValues[1] to it.groupValues[2] }
                inForce = outageHours(spans.toList(), "$date, the hours in force")
            }
            val match = GROUP_LINE.matchEntire(line)
            if (match == null) {
                if (GROUP_START in line || SPAN in line) fail(date, "unrecognised line \"$line\"")
                continue
            }
            val group = match.groupValues[1]
            if (group !in info.groups) fail(date, "unknown group in \"$line\"")
            val spans = SPAN.findAll(match.groupValues[2]).map { it.groupValues[1] to it.groupValues[2] }
            if (groups.put(group, outageHours(spans.toList(), "$date, group $group")) != null) fail(date, "group $group is listed twice")
        }
        val missing = info.groups - groups.keys
        if (missing.isNotEmpty() && !isShortList(info, groups, inForce)) fail(date, "missing groups: ${missing.joinToString()}")
        return ScheduleVersion(info.id, date, schedule.publishedAt, info.groups.associateWith { groups[it].orEmpty() })
    }

    /**
     * Whether [groups] are all the groups with outages, and not a list that lacks one by mistake: they are at most half
     * of the operator's groups, and their outages fill the hours [inForce], a part of the day, without a gap or an excess.
     */
    private fun isShortList(
        info: SourceInfo,
        groups: Map<String, List<TimeRange>>,
        inForce: List<TimeRange>,
    ): Boolean {
        val minutes = minutes(inForce)
        return groups.size <= info.groups.size / 2 && minutes.size < MINUTES_PER_DAY && minutes == minutes(groups.values.flatten())
    }

    private fun minutes(ranges: List<TimeRange>): Set<Int> = ranges.flatMapTo(mutableSetOf()) { it.start until it.end }

    /** Checks the [weekday] in a headline, which is empty if the headline says "сьогодні". */
    private fun checkDay(
        date: LocalDate,
        publishedOn: LocalDate,
        weekday: String,
    ) {
        if (weekday.isEmpty()) {
            if (date != publishedOn) fail(date, "the text of $publishedOn says \"сьогодні\"")
            return
        }
        val expected = Regex(WEEKDAYS[date.dayOfWeek.ordinal], RegexOption.IGNORE_CASE)
        if (!expected.matches(weekday)) fail(date, "the text says \"$weekday\"")
    }

    private fun fail(
        date: LocalDate,
        reason: String,
    ): Nothing = throw ScheduleParseException("$date: $reason")
}
