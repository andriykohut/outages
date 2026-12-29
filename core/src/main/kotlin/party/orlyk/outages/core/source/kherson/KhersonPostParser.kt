package party.orlyk.outages.core.source.kherson

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.minus
import kotlinx.datetime.number
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ChannelMessage
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.outageHours

/**
 * The outages that a message announced [at] that time for the same day: the [hours] of each group it names. The [problems] are
 * what is wrong with some of its groups, while the others count.
 */
internal class KhersonPost(
    val at: LocalDateTime,
    val hours: Map<String, List<TimeRange>>,
    val problems: List<ScheduleParseException>,
)

/**
 * Strict parser for the messages in which Kherson's council passes on the outages that Херсонобленерго is about to make.
 *
 * Such a message names queues with their parts and then a time, as in "черги 2 (підчерга 2.1, 2.2), черги 5 (підчерга 5.1).
 * Орієнтовний час відключення: з 12:00 до 15:00.", and can go on with other queues and their time.
 */
internal object KhersonPostParser {
    private const val QUOTE = "(?:«|»|&quot;)"
    private val INTRO =
        Regex(
            """[^\p{L}\d]*За інформацією АТ ${QUOTE}Херсонобленерго$QUOTE,? сьогодні, (\d{1,2})\.(\d{2}),? """ +
                "планується відключення електроенергії ",
        )
    private val TIME = Regex("""Орієнтовний час(?: відключення)?: (?:з ){1,2}(\d{1,2}:\d{2}) до (\d{1,2}:\d{2})""")
    private val QUEUE = Regex("""[Чч]ерг[аи] ?(\d) ?\((?:підчерг[аи] ?)?([^()]*)\)""")

    /**
     * A comma is a slip for the dot only after a part with a dot, because "1 (1,2)" can also mean 1.1 and 1.2, or before a 1,
     * because "2 (2,1)" as a list would be out of order.
     */
    private val PART = Regex("""\d\.\d|\d,1|(?<=\d\.\d, )\d,\d""")

    /** What can stand between queues, and at the end of the message. */
    private val JOINS = Regex("А також|та|[.,; ]")
    private val LINK = Regex("Детальніше - за посиланням(?:: https?://[^ ]+)?")

    /** Marks of a message about queues, so that one in a form not known above is reported and not missed. */
    private val ABOUT_QUEUES = Regex("""підчерг|черг[аиу]? ?\d|планується відключення електроенергії""", RegexOption.IGNORE_CASE)

    /**
     * Returns the outages in [message] for those of [groups] that it names, or null if it is about something else.
     *
     * Its date has to be that of its publication or of the day before, because the text of an earlier message is sometimes used
     * again with its date.
     *
     * @throws ScheduleParseException if the message is about queues and is not understood as a whole, or announces hours that were
     * over when it was published, which are probably meant for the next day.
     */
    fun parse(
        groups: List<String>,
        message: ChannelMessage,
    ): KhersonPost? {
        val text = message.lines.joinToString(" ")
        if (ABOUT_QUEUES !in text) return null
        val at = message.publishedAt()

        fun problem(reason: String) = ScheduleParseException("the message of $at: $reason")
        val intro = INTRO.matchAt(text, 0) ?: throw problem("it speaks of queues in an unknown form")
        val (day, month) = intro.destructured
        if (listOf(at.date, at.date.minus(1, DateTimeUnit.DAY)).none { it.day == day.toInt() && it.month.number == month.toInt() }) {
            throw problem("its date is $day.$month")
        }

        val hours = mutableMapOf<String, List<TimeRange>>()
        val problems = mutableListOf<ScheduleParseException>()
        var read = intro.range.last + 1
        for (time in TIME.findAll(text, read)) {
            val parts = parts(text.substring(read, time.range.first), ::problem)
            if (parts.isEmpty()) throw problem("no groups before a time")
            problems += parts.groupBy { it }.filterValues { it.size > 1 }.map { problem("${it.key} is there twice") }
            problems += parts.filter { it !in groups }.map { problem("unknown group $it") }
            val ranges = outageHours(listOf(time.groupValues[1] to time.groupValues[2]), "the message of $at")
            if (ranges.last().end <= at.hour * 60 + at.minute) throw problem("its hours are over")
            for (part in parts.toSet().filter { it in groups }) hours[part] = hours[part].orEmpty() + ranges
            read = time.range.last + 1
        }
        if (read == intro.range.last + 1) throw problem("no time")
        rejectWords(LINK.replace(text.substring(read), ""), ::problem)
        return KhersonPost(at, hours, problems)
    }

    /** The parts of the queues in [list], in its order. */
    private fun parts(
        list: String,
        problem: (String) -> ScheduleParseException,
    ): List<String> {
        rejectWords(QUEUE.replace(list, ""), problem)
        return QUEUE
            .findAll(list)
            .flatMap { match ->
                val (queue, named) = match.destructured
                val parts = PART.findAll(named).map { it.value.replace(',', '.') }.toList()
                val known = parts.isNotEmpty() && parts.all { it.startsWith(queue) } && JOINS.replace(PART.replace(named, ""), "").isEmpty()
                if (!known) throw problem("queue $queue with \"$named\"")
                parts
            }.toList()
    }

    private fun rejectWords(
        rest: String,
        problem: (String) -> ScheduleParseException,
    ) {
        if (JOINS.replace(rest, "").isNotEmpty()) throw problem("unknown words \"${rest.trim(' ', '.', ',', ';').take(100)}\"")
    }
}
