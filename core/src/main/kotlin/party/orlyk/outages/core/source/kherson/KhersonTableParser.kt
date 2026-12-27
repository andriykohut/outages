package party.orlyk.outages.core.source.kherson

import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.MINUTES_PER_DAY
import party.orlyk.outages.core.source.PdfText
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.minuteOfDay
import party.orlyk.outages.core.source.ranges
import java.util.BitSet
import kotlin.math.abs

/**
 * Strict parser for the table of Херсонобленерго that says when each queue can be switched off, on any day.
 *
 * A row of the table is a queue. From left to right it has the hours, one range in a line, the number of the queue, its
 * parts, such as "2.1", and their addresses. The hours and the number are both in the middle of the row's height. A row that
 * goes on on the next page has its hours and its number there too.
 */
internal object KhersonTableParser {
    private val HOURS = Regex("""(\d{2}:\d{2})-(\d{2}:\d{2})""")
    private val QUEUE = Regex("""\d""")
    private val PART = Regex("""\d\.\d""")

    /** How far apart in points texts of one column, or in the middle of one row, can be. */
    private const val SLACK = 1.0

    /**
     * Returns the hours of each part in the table with the text [texts]. A range past midnight is at the start and at the end of
     * the day, because the table is the same for every day.
     *
     * @throws ScheduleParseException if hours are in an unknown form, or it is not certain which queue they belong to.
     */
    fun parse(texts: List<PdfText>): Map<String, List<TimeRange>> {
        val queues = column(texts, QUEUE)
        if (queues.isEmpty()) fail("no queues")
        val hours =
            texts
                .filter { it.x < queues.first().x - SLACK && it.text.any(Char::isDigit) }
                .groupBy { nearestQueue(it, queues) }
        val ofQueues = mutableMapOf<String, List<TimeRange>>()
        for (queue in queues) {
            val lines = hours[queue] ?: fail("no hours beside queue ${queue.text}")
            if (abs(lines.map { it.y }.average() - queue.y) > SLACK) fail("the hours beside queue ${queue.text} are not in its row")
            val ranges = ranges(lines)
            if (ofQueues.getOrPut(queue.text) { ranges } != ranges) fail("queue ${queue.text} has different hours in two places")
        }
        val parts = column(texts, PART).map { it.text }.distinct()
        ofQueues.keys.firstOrNull { queue -> parts.none { it.startsWith(queue) } }?.let { fail("queue $it without parts") }
        return parts.associateWith { ofQueues[it.take(1)] ?: fail("part $it without its queue") }
    }

    /** The texts that are [pattern] as a whole and stand in one column, the leftmost with such a text. */
    private fun column(
        texts: List<PdfText>,
        pattern: Regex,
    ): List<PdfText> {
        val matching = texts.filter { pattern.matches(it.text) }
        val left = matching.minOfOrNull { it.x } ?: return emptyList()
        return matching.filter { it.x - left < SLACK }
    }

    /** The one of [queues] whose number is nearest to the height of [line]. */
    private fun nearestQueue(
        line: PdfText,
        queues: List<PdfText>,
    ): PdfText =
        queues.filter { it.page == line.page }.minByOrNull { abs(it.y - line.y) }
            ?: fail("hours on page ${line.page + 1}, which has no queue")

    private fun ranges(lines: List<PdfText>): List<TimeRange> {
        val minutes = BitSet()
        for (line in lines) {
            val text = line.text.trim()
            val (from, to) = HOURS.matchEntire(text)?.destructured ?: fail("unknown hours \"$text\"")
            val start = minuteOfDay(from, "the table")
            val end = minuteOfDay(to, "the table")
            if (start == end) fail("\"$text\" is no time or a whole day")
            for ((first, last) in if (start < end) listOf(start to end) else listOf(start to MINUTES_PER_DAY, 0 to end)) {
                if (!minutes.get(first, last).isEmpty) fail("\"$text\" overlaps other hours of the queue")
                minutes.set(first, last)
            }
        }
        return ranges(minutes)
    }

    private fun fail(reason: String): Nothing = throw ScheduleParseException("the table: $reason")
}
