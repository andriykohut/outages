package party.orlyk.outages.core.source.kharkiv

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.DAY
import party.orlyk.outages.core.source.MAX_DAYS_AHEAD
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.dayNear
import party.orlyk.outages.core.source.htmlLines
import party.orlyk.outages.core.source.outageHours
import kotlin.time.Instant

/**
 * Strict parser for the public page of the Telegram channel in which Харківобленерго publishes its schedules.
 *
 * A schedule is one message for one day: an announcement that names the day, and a line for each group, such as
 * "1.1 07:00-10:30; 17:30-21:00". An update is another such message.
 *
 * Emergency shutdowns are announced, and sometimes called off, in messages of their own, which leave the hours as they
 * are. The channel also has messages that only explain such shutdowns, so an announcement counts only in a known wording.
 */
internal object KharkivChannelParser {
    private val MESSAGE_START = Regex("""data-post="kharkivenergy/\d+"""")
    private val TEXT = Regex("""js-message_text"[^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
    private val TIME = Regex("""<time datetime="([^"]+)" class="time"""")

    /** The weekdays from Monday on, as in "у четвер, 24 грудня". Friday has any of three apostrophes. */
    private val WEEKDAYS = listOf("понеділок", "вівторок", "середу", "четвер", "п['’ʼ]ятницю", "суботу", "неділю")
    private val FIRST =
        Regex(
            """[ув] (${WEEKDAYS.joinToString(
                "|",
            )}), ${DAY.pattern}, з \d{1,2}:\d{2} до 24:00 .*будуть діяти графіки погодинних відключень""",
            RegexOption.IGNORE_CASE,
        )
    private val UPDATE =
        Regex("""Оновлений графік погодинних відключень \(ГПВ\) у Харківській області на ${DAY.pattern}:""", RegexOption.IGNORE_CASE)

    private const val SCHEDULES = "(?:графік[^.!?]*погодинних відключень|ГПВ)"
    private const val NOT_IN_FORCE = "(?:не (?:застосов|ді|буд)|скасов)"

    /** A range of hours. The operator types it with any dash, and once wrote "17:00:20:30". */
    private const val HOURS = """(\d{1,2}:\d{2}) ?[-–—:] ?(\d{1,2}:\d{2})"""
    private val SPAN = Regex(HOURS)
    private val GROUP_LINE = Regex("""(\d\.\d) ($HOURS(?:; ?$HOURS)*);?""")
    private val GROUP_START = Regex("""^\d\.\d(?!\d)""")

    /** A sentence that says that the schedules are not in force, such as "графіки погодинних відключень скасовано". */
    private val CALLED_OFF =
        Regex("$SCHEDULES[^.!?]*$NOT_IN_FORCE|$NOT_IN_FORCE[^.!?]*$SCHEDULES", RegexOption.IGNORE_CASE)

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

    /** A message on the page: its [html], and the [lines] of its text. */
    private class Message(
        val html: String,
        val lines: List<String>,
    )

    /**
     * What the announcements of a day say after the last of them that changed anything, at [changedAt]: emergency
     * shutdowns announced at [since], or, when that is null, that they are over.
     */
    private class EmergencyNotice(
        val since: LocalDateTime?,
        val changedAt: LocalDateTime,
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
     * @throws ScheduleParseException if the page has no messages with text, or a schedule or an announcement has no
     * publication time.
     */
    fun parse(
        info: SourceInfo,
        today: LocalDate,
        page: String,
    ): CurrentResult {
        val messages = messages(page)
        val schedules = schedules(messages)
        val notice = emergencyNotice(messages, today)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = withoutDay(schedules, today).toMutableList()
        for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
            val newest = schedules.filter { it.date == date }.maxByOrNull { it.publishedAt } ?: continue
            try {
                val version = version(info, date, newest)
                versions += if (date == today && notice != null) version.with(notice) else version
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        return CurrentResult(versions, failures)
    }

    private fun messages(page: String): List<Message> {
        val starts = MESSAGE_START.findAll(page).map { it.range.first }.toList()
        val messages =
            starts
                .zip(starts.drop(1) + page.length) { start, end -> page.substring(start, end) }
                .mapNotNull { html -> TEXT.find(html)?.let { Message(html, lines(it.groupValues[1])) } }
        if (messages.isEmpty()) throw ScheduleParseException("no messages with text on the page")
        return messages
    }

    private fun schedules(messages: List<Message>): List<Schedule> =
        messages.mapNotNull { message ->
            val days = message.lines.flatMap { FIRST.findAll(it) + UPDATE.findAll(it) }
            if (days.isEmpty() && message.lines.none { GROUP_START in it || SPAN in it || CALLED_OFF in it }) return@mapNotNull null
            val publishedAt = publishedAt(message)
            Schedule(message.lines, publishedAt, days.singleOrNull()?.let { DAY.find(it.value) }?.dayNear(publishedAt.date))
        }

    /**
     * The notice that the announcements of [today] add up to, or null if they changed nothing. A message that has both
     * a start and an end counts as a start: a notice too many costs less than a missing one.
     */
    private fun emergencyNotice(
        messages: List<Message>,
        today: LocalDate,
    ): EmergencyNotice? {
        val announcements =
            messages.mapNotNull { message ->
                val starts = message.lines.any { EMERGENCY_STARTS in it }
                if (starts || message.lines.any { EMERGENCY_ENDS in it }) publishedAt(message) to starts else null
            }
        var notice: EmergencyNotice? = null
        for ((publishedAt, starts) in announcements.filter { it.first.date == today }.sortedBy { it.first }) {
            val isOn = notice?.since != null
            if (starts != isOn) notice = EmergencyNotice(publishedAt.takeIf { starts }, publishedAt)
        }
        return notice
    }

    private fun ScheduleVersion.with(notice: EmergencyNotice) =
        copy(publishedAt = maxOf(publishedAt, notice.changedAt), emergencyNoticeAt = notice.since)

    private fun lines(text: String): List<String> = htmlLines(text).map { it.replace("&#39;", "'").replace("&#33;", "!") }

    private fun publishedAt(message: Message): LocalDateTime {
        val time = TIME.find(message.html)?.groupValues?.get(1) ?: throw ScheduleParseException("a message without a publication time")
        return try {
            Instant.parse(time).toLocalDateTime(Kyiv.zone)
        } catch (_: IllegalArgumentException) {
            throw ScheduleParseException("not a publication time: \"$time\"")
        }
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
        for (line in schedule.lines) {
            FIRST.find(line)?.let { checkWeekday(date, it.groupValues[1]) }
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
        if (missing.isNotEmpty()) fail(date, "missing groups: ${missing.joinToString()}")
        return ScheduleVersion(info.id, date, schedule.publishedAt, groups)
    }

    private fun checkWeekday(
        date: LocalDate,
        weekday: String,
    ) {
        val expected = Regex(WEEKDAYS[date.dayOfWeek.ordinal], RegexOption.IGNORE_CASE)
        if (!expected.matches(weekday)) fail(date, "the text says \"$weekday\"")
    }

    private fun fail(
        date: LocalDate,
        reason: String,
    ): Nothing = throw ScheduleParseException("$date: $reason")
}
