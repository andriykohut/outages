package party.orlyk.outages.core.source.zaporizhzhia

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.toKyivInstant
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.EmergencyAnnouncement
import party.orlyk.outages.core.source.MAX_DAYS_AHEAD
import party.orlyk.outages.core.source.MONTHS
import party.orlyk.outages.core.source.SPAN
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.htmlLines
import party.orlyk.outages.core.source.isDayOf
import party.orlyk.outages.core.source.outageHours
import party.orlyk.outages.core.source.withNotice
import party.orlyk.outages.core.source.without
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Strict parser for the page on which Запоріжжяобленерго publishes its schedules and announces emergency shutdowns, as
 * posts from the newest to the oldest. Some have a date that was set by hand and are not in their place, but the numbers
 * of the schedules for one day are in the order in which they came out. Only those from before 12 January 2026 are not.
 *
 * A post with a schedule is for one day and lists all its outages, those that are over too, so the newest one for a day
 * is the whole schedule and a group that it leaves out has no outages. A post can also be for the people of some places
 * only, and leaves the hours of everyone else as they were.
 *
 * The page does not show when a post came out. An update has the time of day in its title, and its day follows from the
 * order of the posts and from the days that they are for.
 */
internal object ZaporizhzhiaPageParser {
    private const val POST_START = "<article id=\"post-"
    private val DASH = Regex("&#821[12];|—")

    private const val DAY_PATTERN = """(?<!\d)(\d{1,2}) ?(\p{L}{5,9})(?!\p{L})"""
    private val DAY = Regex("""(?<!\d)(\d{1,2}) ?(${MONTHS.joinToString("|")})""", RegexOption.IGNORE_CASE)
    private val TIME = Regex("""(\d{1,2})[:-](\d{2}) ?\)$""")

    private const val HOURLY = """(?:графік(?:и|ів)? погодинних відключень(?: \(ГПВ\))?|ГПВ)"""
    private const val FOR_BUSINESS = """(?:графік(?:и|ів)? обмеження потужності(?: \(ГОП\))?(?: для промисловості та бізнесу)?|ГОП)"""
    private val ABOUT_SCHEDULE = Regex(HOURLY, RegexOption.IGNORE_CASE)

    /**
     * A line that says for the whole region and the whole day that there are no outages. It has only these words, so that one
     * for a district, or until some hour, is not taken for it.
     */
    private val CALLED_OFF =
        Regex(
            "(?=.{0,200}$HOURLY)" +
                "(?:(?:$HOURLY|$FOR_BUSINESS|та|а також|завтра|сьогодні|введення|застосування|по Запорізькій області|" +
                "(?:відповідно до команди|за командою|за інформацією|за вказівкою) НЕК [^ ,]{1,30}|" +
                """(?:на )?${DAY.pattern}|до кінця доби(?: \d{2}\.\d{2}\.\d{4})?),? ){1,20}""" +
                """(?:не заплановано|не заплановані|не прогнозується|скасовано|скасовані) ?[.!]?(?: ?\(оновлено (?:о )?\d{1,2}[:-]\d{2}\))?""",
            RegexOption.IGNORE_CASE,
        )

    /** A forecast has only the number of queues for each part of the day. */
    private val FORECAST = Regex("^прогноз", RegexOption.IGNORE_CASE)

    /** The first post for a day, or its forecast, which come out on the day before. */
    private val AHEAD = Regex("^прогноз|діятимуть|не заплан", RegexOption.IGNORE_CASE)

    private val FOR_PART = Regex("""\(для мешканців [^()]{1,300}\)""", RegexOption.IGNORE_CASE)
    private val HEADLINE =
        Regex(
            "(?:(?:оновлено|скорегований) ГПВ на $DAY_PATTERN(?: по Запорізькій області)?|" +
                "$DAY_PATTERN по Запорізькій області діятимуть ГПВ)" +
                """(?: ?${FOR_PART.pattern})?(?: ?\( ?(?:оновлено (?:о )?)?\d{1,2}[:-]\d{2} ?\))?""",
            RegexOption.IGNORE_CASE,
        )

    /** The line above the hours. In some posts the hours of the first group are in it too. */
    private val HEADING = Regex("^Години відсутності електропостачання .{0,100}на перемикання\\):? ?")
    private val ROW = Regex("""([1-6]\.[12]): ?(.+)""")
    private val HOURS = Regex("""${SPAN.pattern}(?:[,.;] ?${SPAN.pattern}){0,24}[,.;]?""")
    private const val NO_OUTAGES = "не вимикається"

    /** What only a line with hours should have. */
    private val ABOUT_HOURS = Regex("""(?<![\d.])\d\.\d(?![\d.])|${SPAN.pattern}""")

    /** What only a post for some places should have, or one that changes only some groups. */
    private val ABOUT_PART = Regex("""(?:для|решт\p{L}) (?:споживач|мешканц|жител)|район|громад|без змін|залиша""", RegexOption.IGNORE_CASE)

    /** The forecast for the next day, by the number of queues, and what else there is on the page. */
    private val OTHER_LINE = Regex("^(?:За прогнозом|Також на цій сторінці) ")

    /** The end of a sentence, or of its part before what is still in force. */
    private val SENTENCE_END = Regex("[.!]|(?=продовжу)", RegexOption.IGNORE_CASE)
    private val EMERGENCY_KINDS =
        mapOf(
            "ГАВ" to Regex("""(?<!\p{L})ГАВ|(?<!спеціальні |спеціальних )графік(?:и|ів) аварійних відключень""", RegexOption.IGNORE_CASE),
            "СГАВ" to Regex("""СГАВ|спеціальн(?:і|их) графік(?:и|ів) аварійних відключень""", RegexOption.IGNORE_CASE),
        )
    private val EMERGENCY_STARTS = Regex("запроваджен|застосован|введен|діють|продовжують діяти", RegexOption.IGNORE_CASE)
    private val EMERGENCY_ENDS = Regex("скасован", RegexOption.IGNORE_CASE)

    /** For the end of the shutdowns for only some queues. */
    private const val QUEUES = "черг"

    /** For shutdowns that are not for households. */
    private const val INDUSTRY = "для промислових споживачів"

    /** By how much the time in a title can be ahead of the clock. */
    private val MAX_LEAD = 15.minutes

    /** By how much the time in a title can be later than that in a post above it. The most was 2 hours and 6 minutes. */
    private val MAX_SLIP = 3.hours

    /** How far back a day without a year can be. Months can go by without a new schedule. */
    private const val MAX_DAYS_BACK = 300

    private class Post(
        val number: Int,
        val title: String,
        val lines: List<String>,
        val day: LocalDate?,
        val time: LocalTime?,
    ) {
        val part = FOR_PART.find(title)?.value
        private val isOther = FORECAST in title || EMERGENCY_KINDS.values.any { it in title }
        val isSchedule = (!isOther && ABOUT_SCHEDULE in title) || lines.any { ROW.matches(it) || CALLED_OFF.matches(it) }
    }

    /**
     * Returns the schedules of today and tomorrow on [page], by [now], with every group of [info], and with the notice of the
     * emergency shutdowns that are announced on it. One counts as published at the time of its newest post that has one, or
     * else at the start of the day before.
     *
     * The hours that only the newer posts for some places have are possible outages, because a group is the same in all
     * places. Of two posts for the same places the newer one counts. Without such posts the version marks no possible outages.
     *
     * A day whose newest post is not fully understood is a failure, and never replaced by an older post. So is a schedule
     * that does not tell its day, until there is a newer one for today.
     *
     * @throws SourceFetchException if there are no posts.
     */
    fun parse(
        info: SourceInfo,
        now: Instant,
        page: String,
    ): CurrentResult {
        val today = now.toLocalDateTime(Kyiv.zone).date
        val posts = posts(page, today)
        // The site always has older posts, so a page without any is a fault and not a time without schedules.
        if (posts.isEmpty()) throw SourceFetchException("Zaporizhzhiaoblenergo answered with a page that has no posts")
        val schedules = posts.filter { it.isSchedule }
        val latest = (now + MAX_LEAD).toLocalDateTime(Kyiv.zone)
        val announcements = announcements(posts, latest)

        val versions = mutableListOf<ScheduleVersion>()
        val failures =
            schedules
                .takeWhile { it.day == null || it.day > today || it.part != null }
                .filter { it.day == null }
                .mapTo(mutableListOf()) { ScheduleParseException("no single day in the post \"${it.title}\"") }
        for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
            val ofDay = schedules.filter { it.day == date }.sortedByDescending { it.number }
            try {
                val (groups, possible) = hours(info, ofDay) ?: continue
                val time = ofDay.firstNotNullOfOrNull { it.time }
                val at = time?.let { lastAt(it, minOf(latest, endOf(date))) } ?: date.minus(1, DateTimeUnit.DAY).atTime(0, 0)
                versions += ScheduleVersion(info.id, date, at, groups, possible = possible).withNotice(announcements)
            } catch (e: ScheduleParseException) {
                failures += ScheduleParseException("$date: ${e.message}")
            }
        }
        return CurrentResult(versions, failures)
    }

    private fun posts(
        page: String,
        today: LocalDate,
    ): List<Post> =
        page.split(POST_START).drop(1).mapNotNull { rest ->
            val number = rest.substringBefore('"').toIntOrNull() ?: return@mapNotNull null
            val post = DASH.replace(rest.substringBefore("</article>").substringAfter('>'), "–")
            val title = htmlLines(post.substringBefore("</h2>")).joinToString(" ")
            val lines = htmlLines(post.substringAfter("</h2>", missingDelimiterValue = "")).map { HEADING.replace(it, "") }
            Post(number, title, lines, day(title, lines, today), time(title))
        }

    /** The day that the title and the text name, or null if they name none or more than one. */
    private fun day(
        title: String,
        lines: List<String>,
        today: LocalDate,
    ): LocalDate? =
        (lines.filterNot { OTHER_LINE in it } + title)
            .flatMap { DAY.findAll(it) }
            .map { dayNear(it, today) }
            .distinct()
            .singleOrNull()

    private fun dayNear(
        match: MatchResult,
        today: LocalDate,
    ): LocalDate? = (-MAX_DAYS_AHEAD..MAX_DAYS_BACK).map { today.minus(it, DateTimeUnit.DAY) }.firstOrNull { match.isDayOf(it) }

    private fun time(title: String): LocalTime? {
        val (hour, minute) = TIME.find(title)?.destructured ?: return null
        return if (hour.toInt() < 24 && minute.toInt() < 60) LocalTime(hour.toInt(), minute.toInt()) else null
    }

    private fun endOf(date: LocalDate): LocalDateTime = date.atTime(LocalTime(23, 59, 59))

    /** Returns the last moment not after [latest] at which the clock shows [time]. */
    private fun lastAt(
        time: LocalTime,
        latest: LocalDateTime,
    ): LocalDateTime = (if (time <= latest.time) latest.date else latest.date.minus(1, DateTimeUnit.DAY)).atTime(time)

    /**
     * Returns the outages by the posts for one day, the [newestFirst], and the possible ones, which are null without a newer
     * post for some places. It returns null if no post is for the whole region.
     */
    private fun hours(
        info: SourceInfo,
        newestFirst: List<Post>,
    ): Pair<Map<String, List<TimeRange>>, Map<String, List<TimeRange>>?>? {
        val whole = hours(info, newestFirst.firstOrNull { it.part == null } ?: return null)
        val parts = newestFirst.takeWhile { it.part != null }.distinctBy { it.part }.map { hours(info, it) }
        if (parts.isEmpty()) return whole to null
        return whole to whole.mapValues { (group, ranges) -> parts.flatMap { it.getValue(group) }.without(ranges) }
    }

    private fun hours(
        info: SourceInfo,
        post: Post,
    ): Map<String, List<TimeRange>> {
        val listed = mutableMapOf<String, List<TimeRange>>()
        for (line in post.lines) {
            val row = ROW.matchEntire(line)
            if (row == null) {
                val isUnknown = ABOUT_HOURS in line || (ABOUT_PART in line && post.part == null)
                if (isUnknown && OTHER_LINE !in line) throw ScheduleParseException("unrecognised line \"$line\"")
                continue
            }
            val (group, text) = row.destructured
            if (listed.put(group, ranges(line, text)) != null) throw ScheduleParseException("group $group is listed twice")
        }
        if (listed.isEmpty()) {
            if ((post.lines + post.title).none(CALLED_OFF::matches)) {
                throw ScheduleParseException(
                    "no hours in \"${post.title}\"",
                )
            }
        } else if (!HEADLINE.matches(post.title)) {
            throw ScheduleParseException("unknown headline \"${post.title}\"")
        }
        return info.groups.associateWith { listed[it].orEmpty() }
    }

    private fun ranges(
        line: String,
        text: String,
    ): List<TimeRange> {
        if (text == NO_OUTAGES) return emptyList()
        if (!HOURS.matches(text)) throw ScheduleParseException("unrecognised line \"$line\"")
        return outageHours(SPAN.findAll(text).map { it.groupValues[1] to it.groupValues[2] }.toList(), "\"$line\"")
    }

    /**
     * What the posts say about emergency shutdowns, none of them later than [latest]. One in unknown words, without a time or
     * only for industry is left out.
     */
    private fun announcements(
        posts: List<Post>,
        latest: LocalDateTime,
    ): List<EmergencyAnnouncement> {
        var last = latest
        return posts.flatMap { post ->
            if (post.day != null) {
                last = minOf(last, endOf(if (AHEAD in post.title) post.day.minus(1, DateTimeUnit.DAY) else post.day))
            }
            val at = post.time?.let { lastAt(it, last) } ?: return@flatMap emptyList()
            last = minOf(last, (at.toKyivInstant() + MAX_SLIP).toLocalDateTime(Kyiv.zone))
            if (post.lines.any { INDUSTRY in it }) emptyList() else (post.lines + post.title).flatMap { announcements(it, at) }
        }
    }

    private fun announcements(
        line: String,
        at: LocalDateTime,
    ): List<EmergencyAnnouncement> =
        line.split(SENTENCE_END).flatMap { sentence ->
            val ends = EMERGENCY_ENDS in sentence
            val isKnown = if (ends) QUEUES !in sentence else EMERGENCY_STARTS in sentence
            EMERGENCY_KINDS.filterValues { isKnown && it in sentence }.keys.map { EmergencyAnnouncement(at, starts = !ends, kind = it) }
        }
}
