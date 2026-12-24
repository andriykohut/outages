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
 * "1.1 07:00-10:30; 17:30-21:00". An update is another such message. The channel also has messages without a schedule,
 * among them those on emergency shutdowns.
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
     * A newest schedule that does not parse is a parse failure and is not replaced by an older one: when a group is
     * missing, unknown or listed twice, its hours make no sense, another line has a group or a range of hours in it,
     * or the weekday is not that of the date. So is a message in another form that has a group or a range of hours or calls
     * schedules off, unless a schedule for [today] is newer.
     *
     * @throws ScheduleParseException if the page has no messages with text, or a schedule has no publication time.
     */
    fun parse(
        info: SourceInfo,
        today: LocalDate,
        page: String,
    ): CurrentResult {
        val schedules = schedules(page)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = withoutDay(schedules, today).toMutableList()
        for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
            val newest = schedules.filter { it.date == date }.maxByOrNull { it.publishedAt } ?: continue
            try {
                versions += version(info, date, newest)
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        return CurrentResult(versions, failures)
    }

    private fun schedules(page: String): List<Schedule> {
        val starts = MESSAGE_START.findAll(page).map { it.range.first }.toList()
        val messages = starts.zip(starts.drop(1) + page.length) { start, end -> page.substring(start, end) }
        val texts = messages.mapNotNull { message -> TEXT.find(message)?.let { message to lines(it.groupValues[1]) } }
        if (texts.isEmpty()) throw ScheduleParseException("no messages with text on the page")
        return texts.mapNotNull { (message, lines) ->
            val days = lines.flatMap { FIRST.findAll(it) + UPDATE.findAll(it) }
            if (days.isEmpty() && lines.none { GROUP_START in it || SPAN in it || CALLED_OFF in it }) return@mapNotNull null
            val publishedAt = publishedAt(message)
            Schedule(lines, publishedAt, days.singleOrNull()?.let { DAY.find(it.value) }?.dayNear(publishedAt.date))
        }
    }

    private fun lines(text: String): List<String> = htmlLines(text).map { it.replace("&#39;", "'") }

    private fun publishedAt(message: String): LocalDateTime {
        val time = TIME.find(message)?.groupValues?.get(1) ?: throw ScheduleParseException("a schedule without a publication time")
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
