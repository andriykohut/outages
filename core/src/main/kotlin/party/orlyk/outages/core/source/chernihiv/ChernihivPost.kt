package party.orlyk.outages.core.source.chernihiv

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import party.orlyk.outages.core.source.ChannelMessage
import party.orlyk.outages.core.source.DAY
import party.orlyk.outages.core.source.EmergencyAnnouncement
import party.orlyk.outages.core.source.MINUTES_PER_DAY
import party.orlyk.outages.core.source.MONTHS
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.dayNear
import party.orlyk.outages.core.source.minuteOfDay

/**
 * A change of the schedule of [date] for [groups]. With both times they have an outage [from] one minute of the day
 * [until] another, which is on the day after if it is not later. With [from] alone their next outage begins then, and with
 * [until] alone the one before goes on until then. A change can be only for a [part] of the region.
 */
internal class ScheduleChange(
    val date: LocalDate,
    val groups: List<String>,
    val from: Int?,
    val until: Int?,
    val part: Boolean,
)

/** The [picture] with the whole schedule of [date], as a link, or null if the post does not have exactly one. */
internal class SchedulePicture(
    val date: LocalDate,
    val picture: String?,
)

/**
 * What a message in the channel of Чернігівобленерго, published [at] that time, says about schedules: a [schedule] in a
 * picture, or [changes] in words, and emergency shutdowns in either. [unread] tells what in it is about a schedule but in no
 * known form, or about a time that was over.
 */
internal class ChernihivPost(
    val at: LocalDateTime,
    val schedule: SchedulePicture?,
    val changes: List<ScheduleChange>,
    val announcement: EmergencyAnnouncement?,
    val unread: List<ScheduleParseException>,
)

/**
 * Parser for the messages of the Telegram channel of Чернігівобленерго.
 *
 * In the evening a message has a picture with the schedule of the next day. During the day others change it in words, one
 * sentence a line, such as "З 20:00 до 22:00 додатково відключається черга 3/2", or have a new picture of the whole day.
 *
 * The operator writes all of them in the same few ways, so the headline has to be one of these as a whole. Below it, each
 * line that has a number or tells of queues, districts or something called off has to be a known sentence.
 */
internal object ChernihivPostParser {
    /** What can stand around the words of a line: emojis, spaces and punctuation. */
    private const val EDGE = """[^\p{L}\d]*"""
    private const val HOURLY = """погодинних відключень \(ГПВ\)"""

    /** The name in quotation marks, which the page writes as `&quot;`. */
    private const val ORDER = """(?:(?:На жаль|Оскільки), )?за вказівкою НЕК \S{1,6}Укренерго\S{1,6}, """
    private val ANNOUNCED = Regex("""$EDGE(?:$ORDER)?${DAY.pattern} в області діятиме Графік $HOURLY$EDGE""", RegexOption.IGNORE_CASE)

    private val DAYS = """${DAY.pattern}|\d{1,2} (?:та|і|й) ${DAY.pattern}|${DAY.pattern} (?:та|і|й) ${DAY.pattern}"""
    private val CHANGED =
        Regex(
            """$EDGE$ORDER(?:на \p{L}+ відмінено дію Графіка аварійних відключень \(ГАВ\)\. Однак )?(?<today>сьогодні |тепер )?""" +
                """(?:уже |вже |знову )?маємо (?:іще |ще |додаткові |значні )?зміни у Графіку $HOURLY(?: на (?:$DAYS))?""" +
                """(?<part> для [\p{L}, -]+ район\p{L}+)?(?:${EDGE}Перевірте свій[\p{L} ]*)?$EDGE""",
            RegexOption.IGNORE_CASE,
        )
    private val TWO_DAYS = Regex("""(?<!\d)(\d{1,2}) (?:та|і|й) (\d{1,2}) (${MONTHS.joinToString("|")})""", RegexOption.IGNORE_CASE)

    private const val QUEUE = """([1-6])/([12])(?!\d)"""
    private val QUEUES = Regex(QUEUE)
    private val ABOUT_QUEUES = Regex("""черг|\d/\d""", RegexOption.IGNORE_CASE)

    private const val TIME = """(\d{1,2}:\d{2})"""
    private const val FOR_QUEUES = """(?:,? (?:для|у))?,? черг\p{L}* ($QUEUE(?:(?:,| та| і| й) $QUEUE)*)\.?"""

    /** The "З" at the start of a sentence is at times the digit 3. */
    private val OUTAGE = Regex("""$EDGE[З3] $TIME до $TIME (?:додатково )?відключ\p{L}+$FOR_QUEUES""", RegexOption.IGNORE_CASE)
    private val EARLIER_START =
        Regex("""$EDGE[З3] $TIME (?:починається |додатково )?відключ\p{L}+$FOR_QUEUES""", RegexOption.IGNORE_CASE)
    private val LATER_END = Regex("""${EDGE}До $TIME продовж\p{L}+,? відключ\p{L}+$FOR_QUEUES""", RegexOption.IGNORE_CASE)

    /** The lines below every schedule, which tell where to look up a queue and ask to save power. */
    private val FOOTER = Regex("""$EDGE(?:Нагадуємо, що перевірити інформацію|Як і раніше, дуже просимо) .*""", RegexOption.IGNORE_CASE)
    private val MEANINGFUL = Regex("""\d|черг|район|завтра|скасов|відмін""", RegexOption.IGNORE_CASE)

    /** Marks of a line that can tell for which day or districts the other lines are. */
    private val ABOUT_ALL_LINES = Regex("""район|завтра|${DAY.pattern}""", RegexOption.IGNORE_CASE)

    /** The kind of emergency shutdowns is their short name, ГАВ or СГАВ. */
    private const val KIND = """[^.!?]*\((С?ГАВ)\)"""
    private val EMERGENCY_STARTS = Regex("""(?<!не |буде |бути )(?:застосовано|введено) \d+ черг$KIND""", RegexOption.IGNORE_CASE)
    private val EMERGENCY_ENDS = Regex("""(?<!не |буде |бути )(?:відмінено|скасовано|припинено)$KIND""", RegexOption.IGNORE_CASE)

    /** Marks of a message about a schedule, so that one in a form not known above is reported and not missed. */
    private val ABOUT_SCHEDULES =
        Regex(
            """вказівкою|черг\p{L}* \d/\d|(?:діятиме|зміни \p{L}+) Графік\p{L}* погодинн|(?:скасован|відмінен).*(?:ГПВ|погодинн)|""" +
                """(?:ГПВ|погодинн).*(?:скасован|відмінен)""",
            RegexOption.IGNORE_CASE,
        )
    private val ABOUT_HOURS = Regex("ГПВ|погодинн", RegexOption.IGNORE_CASE)

    /** How many minutes after its start an outage can be announced. The most seen was 29. */
    private const val MAX_DELAY = 60
    private const val LONGEST_QUOTE = 200

    /**
     * Returns what [message] says about schedules, or null if it is about something else. If its headline or a line about all
     * the others is in no known form, everything in it but emergency shutdowns is [unread][ChernihivPost.unread].
     *
     * @throws ScheduleParseException if it is about schedules and has no publication time.
     */
    fun parse(message: ChannelMessage): ChernihivPost? {
        val lines = message.lines
        val starts = lines.firstNotNullOfOrNull { EMERGENCY_STARTS.find(it) }
        val emergency = starts ?: lines.firstNotNullOfOrNull { EMERGENCY_ENDS.find(it) }
        if (emergency == null && lines.none { ABOUT_SCHEDULES in it }) return null

        val at = message.publishedAt()
        val announcement = emergency?.let { EmergencyAnnouncement(at, starts = starts != null, kind = it.groupValues[1]) }

        fun post(
            schedule: SchedulePicture? = null,
            changes: List<ScheduleChange> = emptyList(),
            unread: List<String> = emptyList(),
        ) = ChernihivPost(at, schedule, changes, announcement, unread.map { ScheduleParseException("the message of $at: $it") })

        val headline = lines.firstOrNull { ANNOUNCED.matches(it) || CHANGED.matches(it) }
        if (headline == null) {
            val isRead = announcement != null && lines.none { ABOUT_HOURS in it }
            if (isRead) return post()
            val start = lines.joinToString(" ").take(LONGEST_QUOTE)
            return post(unread = listOf("about a schedule, but in no known form: \"$start\""))
        }
        val changed = CHANGED.matchEntire(headline)?.groups
        val dates = dates(headline, at)
        if (dates.isEmpty() && changed?.get("today") == null) return post(unread = listOf("does not tell the day of the schedule"))
        if (null in dates) return post(unread = listOf("the day of the schedule is not near"))
        val days = dates.filterNotNull().ifEmpty { listOf(at.date) }

        val part = changed?.get("part") != null
        val meaningful = lines.filter { it != headline && MEANINGFUL in it && !FOOTER.matches(it) }
        val changes = meaningful.associateWith { change(it, days, at, part) }
        val unread = changes.filterValues { it == null }.keys
        val reasons = unread.map { "unknown or over: \"$it\"" }
        return when {
            unread.any { ABOUT_ALL_LINES in it } -> {
                post(unread = reasons)
            }

            changed == null || meaningful.none { ABOUT_QUEUES in it } -> {
                post(SchedulePicture(days.first(), message.photos.singleOrNull()), unread = reasons)
            }

            else -> {
                post(changes = changes.values.filterNotNull(), unread = reasons)
            }
        }
    }

    /** The days that [headline] names, with null for one that is not near the publication. */
    private fun dates(
        headline: String,
        at: LocalDateTime,
    ): List<LocalDate?> = DAY.findAll(TWO_DAYS.replace(headline, "$1 $3, $2 $3")).map { it.dayNear(at.date) }.toList()

    /**
     * The change in [sentence], or null if it is in no known form or over [at] the publication. With several [dates] it is
     * for the first one on which it is not over.
     */
    private fun change(
        sentence: String,
        dates: List<LocalDate>,
        at: LocalDateTime,
        part: Boolean,
    ): ScheduleChange? {
        val outage = OUTAGE.matchEntire(sentence)
        val start = EARLIER_START.matchEntire(sentence)
        val end = LATER_END.matchEntire(sentence)
        return try {
            val from = (outage ?: start)?.let { minuteOfDay(it.groupValues[1], sentence) }
            val until =
                (outage?.groupValues?.get(2) ?: end?.groupValues?.get(1))?.let {
                    // An end at midnight is the end of the day.
                    minuteOfDay(it, sentence).takeIf { minute -> minute > 0 } ?: MINUTES_PER_DAY
                }
            val last =
                when {
                    from == null -> until ?: return null
                    until == null -> from + MAX_DELAY
                    until == from -> return null
                    until < from -> until + MINUTES_PER_DAY
                    else -> until
                }
            val date = dates.firstOrNull { it.daysUntil(at.date) * MINUTES_PER_DAY + at.hour * 60 + at.minute < last } ?: return null
            val groups = QUEUES.findAll(sentence).map { "${it.groupValues[1]}.${it.groupValues[2]}" }.toList()
            ScheduleChange(date, groups, from, until, part)
        } catch (_: ScheduleParseException) {
            null
        }
    }
}
