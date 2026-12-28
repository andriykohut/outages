package party.orlyk.outages.core.source.chernihiv

import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Picture
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.outageHours
import party.orlyk.outages.core.source.readJpegBrightness
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Strict parser for the pictures in which Чернігівобленерго publishes its schedules, as Telegram's page of the channel
 * has them.
 *
 * A picture has a title with the day, and twelve cards in rows of three. A card has the group's number, and below it a
 * line for each outage, such as "08:00 - 11:30", or the words "Відключень не прогнозується".
 *
 * Telegram compresses the pictures, so no two drawings of a digit have the same pixels. A digit is told by its strokes
 * instead: each of eight zones of it is dark or light, and all of them have to fit exactly one digit. A zone in between
 * fits none, so a digit that is not clear makes the picture unreadable and never gives a wrong hour.
 */
internal class ChernihivPictureParser private constructor(
    private val picture: Picture,
) {
    /** How bright a kind of text is, [ink], and what is behind it, [paper]. A pixel darker than [edge] belongs to a character. */
    private enum class Text(
        val ink: Int,
        val paper: Int,
        val edge: Double,
    ) {
        TIMES(0, 205, 0.3),
        DAY(45, 255, 0.25),

        /** White with a dark outline, which is what separates the digits. */
        LABEL(255, 0, 0.06),
    }

    private fun hours(
        groups: List<String>,
        day: LocalDate,
    ): Map<String, List<TimeRange>> {
        checkDay(day)
        return groups
            .mapIndexed { i, group ->
                val left = CARDS_LEFT[i % CARDS_LEFT.size]
                val top = CARDS_TOP[i / CARDS_LEFT.size]
                val label = label(left + 35..left + 94, top + 3..top + 30)
                if (label != group.replace(".", "")) throw ScheduleParseException("the card of group $group has another number")
                group to outages(group, left, top + 31..top + 129)
            }.toMap()
    }

    /**
     * Checks that the title does not name another day of the month than [day] does. Its characters can touch, so a title
     * that is not clear is accepted: the post tells the day too.
     */
    private fun checkDay(day: LocalDate) {
        val rows = lines(Text.DAY, DAY_COLUMNS, DAY_ROWS).maxByOrNull { it.count() } ?: return
        val digits =
            characters(Text.DAY, DAY_COLUMNS, rows)
                .flatMap { if (it.count() > MAX_DAY_DIGIT_WIDTH) split(it, rows) else listOf(it) }
                .take(2)
                .map { digit(Text.DAY, it, rows) }
        val printed = digits.joinToString("")
        if (null !in digits && printed.toInt() != day.day) throw ScheduleParseException("the picture is for another day, $printed")
    }

    /** Splits two digits that touch where there is the least ink between them. */
    private fun split(
        columns: IntRange,
        rows: IntRange,
    ): List<IntRange> {
        val gap = (columns.first + 6..columns.last - 6).maxBy { x -> rows.sumOf { y -> picture.pixel(x, y) } }
        return listOf(columns.first until gap, gap + 1..columns.last)
    }

    /** The digits of a group's number, without the point and the bits of light that the outline cuts off. */
    private fun label(
        columns: IntRange,
        rows: IntRange,
    ): String {
        val line = lines(Text.LABEL, columns, rows).maxByOrNull { it.count() } ?: return ""
        return characters(Text.LABEL, columns, line)
            .map { it to lines(Text.LABEL, it, line).let { parts -> parts.first().first..parts.last().last } }
            .filter { (_, height) -> height.count() >= line.count() * 0.8 }
            .joinToString("") { (character, height) -> digit(Text.LABEL, character, height)?.toString() ?: "?" }
    }

    private fun outages(
        group: String,
        left: Int,
        rows: IntRange,
    ): List<TimeRange> {
        val columns = left + 24..left + 127
        val lines = lines(Text.TIMES, columns, rows)
        // Text in another colour is lighter than the times, and would be left out without a sign of it.
        val besides = rows.filter { y -> lines.none { y in it.first - 2..it.last + 2 } }
        val isClean = besides.all { y -> isPaper(columns, y) } && rows.all { y -> isPaper(columns.last - 2..left + CARD_WIDTH - 1, y) }
        if (!isClean) throw ScheduleParseException("group $group has something besides times")
        if (isWithoutOutages(left + 5..left + 127, lines)) return emptyList()
        if (lines.isEmpty()) throw ScheduleParseException("group $group has an empty card")
        val spans =
            lines.map { line ->
                val times =
                    characters(Text.TIMES, columns, line).joinToString("") {
                        if (it.count() > MAX_TIME_DIGIT_WIDTH) touchingDigits(it, line) else character(it, line).toString()
                    }
                val span = TIMES.matchEntire(times) ?: throw ScheduleParseException("group $group: unknown times \"$times\"")
                span.groupValues[1] to span.groupValues[2]
            }
        return outageHours(spans, "group $group")
    }

    private fun isPaper(
        columns: IntRange,
        y: Int,
    ): Boolean = columns.all { x -> lightness(Text.TIMES, x, y) > PAPER }

    /** Whether the [lines] have the letters of [WITHOUT_OUTAGES], told by where each of them begins. */
    private fun isWithoutOutages(
        columns: IntRange,
        lines: List<IntRange>,
    ): Boolean {
        if (lines.size != WITHOUT_OUTAGES.size) return false
        return lines.zip(WITHOUT_OUTAGES).all { (line, expected) ->
            val letters = characters(Text.TIMES, columns, line).map { it.first }
            letters.size == expected.size && letters.zip(expected).all { (x, place) -> abs(x - letters.first() - place) <= 1 }
        }
    }

    /** The two digits of a time that touch in [columns], or [UNKNOWN] if they are not clear or not two. */
    private fun touchingDigits(
        columns: IntRange,
        rows: IntRange,
    ): String {
        val digits = characters(Text.TIMES, columns, rows, TOUCHING_EDGE)
        if (digits.size != 2) return UNKNOWN.toString()
        val (left, right) = digits

        // A gap is one or two columns wide, so one of them can stay with a digit, and its ink can make an 8 of a 9.
        fun read(
            digit: IntRange,
            withoutGap: IntRange,
        ): Char = character(digit, rows).takeIf { character(withoutGap, rows) in setOf(it, UNKNOWN) } ?: UNKNOWN
        return "${read(left, left.first until left.last)}${read(right, right.first + 1..right.last)}"
    }

    /** The character of a time in [columns] of a line of text that covers [rows], or [UNKNOWN]. */
    private fun character(
        columns: IntRange,
        rows: IntRange,
    ): Char {
        val parts = lines(Text.TIMES, columns, rows)
        val height = parts.last().last - parts.first().first + 1
        val lineHeight = rows.count()
        return when {
            parts.size == 2 && columns.count() <= lineHeight * 0.3 -> ':'
            parts.size == 1 && height <= lineHeight * 0.3 -> '-'
            parts.size == 1 && height >= lineHeight * 0.85 -> digit(Text.TIMES, columns, parts.single()) ?: UNKNOWN
            else -> UNKNOWN
        }
    }

    /** The digit that fills [columns] and [rows], or null if it is not clearly one. */
    private fun digit(
        text: Text,
        columns: IntRange,
        rows: IntRange,
    ): Char? {
        val scale = maxOf(1.0, rows.count() / DIGIT_HEIGHT)

        fun pixels(count: Int): Int = (count * scale).roundToInt()

        fun fromTop(rowsBelow: IntRange): IntRange = rows.first + pixels(rowsBelow.first) until rows.first + pixels(rowsBelow.last + 1)
        val leftEdge = columns.first until columns.first + pixels(2)
        val rightEdge = columns.last - pixels(2) + 1..columns.last
        val center = (columns.first + columns.last).let { it / 2..(it + 1) / 2 }
        val waist = darkest(text, center, fromTop(5..9))
        val upperCenter = lightestRow(text, center, fromTop(3..4))
        val lowerCenter = lightestRow(text, center, fromTop(9..11))
        if (columns.count() <= rows.count() * MAX_WIDTH_OF_ONE) {
            return if (waist < DARK && upperCenter < 0.5 && lowerCenter < 0.5) '1' else null
        }

        val bottom = rows.last + 1
        val zones =
            listOf(
                lightestRow(text, leftEdge, fromTop(3..5)),
                lightestRow(text, rightEdge, bottom - pixels(12) until bottom - pixels(9)),
                lightestRow(text, leftEdge, fromTop(8..10)),
                lightestRow(text, columns.last - pixels(3) + 1..columns.last, fromTop(9..11)),
                darkest(text, rightEdge, bottom - pixels(3) until bottom),
                waist,
                upperCenter,
                lowerCenter,
            )
        return DIGITS.entries.singleOrNull { (_, strokes) -> zones.indices.all { fits(zones[it], strokes[it]) } }?.key
    }

    private fun fits(
        zone: Double,
        stroke: Char,
    ): Boolean =
        when (stroke) {
            '#' -> zone < DARK
            '.' -> zone > LIGHT
            else -> true
        }

    /** How light the darkest pixel is in the one of [rows] where it is the lightest: a stroke along them is dark in every row. */
    private fun lightestRow(
        text: Text,
        columns: IntRange,
        rows: IntRange,
    ): Double = rows.maxOf { y -> columns.minOf { x -> lightness(text, x, y) } }

    private fun darkest(
        text: Text,
        columns: IntRange,
        rows: IntRange,
    ): Double = rows.minOf { y -> columns.minOf { x -> lightness(text, x, y) } }

    /** 0 for the colour of the [text] and 1 for what is behind it. */
    private fun lightness(
        text: Text,
        x: Int,
        y: Int,
    ): Double = (picture.pixel(x, y) - text.ink).toDouble() / (text.paper - text.ink)

    /** The rows among [rows] with any ink in [columns], those without a gap between them together. */
    private fun lines(
        text: Text,
        columns: IntRange,
        rows: IntRange,
    ): List<IntRange> = runs(rows) { y -> columns.any { x -> lightness(text, x, y) < text.edge } }

    /** The columns among [columns] with any ink, darker than [edge], in [rows], those without a gap between them together. */
    private fun characters(
        text: Text,
        columns: IntRange,
        rows: IntRange,
        edge: Double = text.edge,
    ): List<IntRange> = runs(columns) { x -> rows.any { y -> lightness(text, x, y) < edge } }

    private fun runs(
        range: IntRange,
        belongs: (Int) -> Boolean,
    ): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        for (i in range.filter(belongs)) {
            if (runs.lastOrNull()?.last == i - 1) runs[runs.lastIndex] = runs.last().first..i else runs += i..i
        }
        return runs
    }

    companion object {
        private const val WIDTH = 471
        private const val HEIGHT = 800

        /** The top left corners of the cards. A card is 133 pixels high. */
        private val CARDS_LEFT = listOf(19, 170, 321)
        private val CARDS_TOP = listOf(195, 343, 492, 640)
        private const val CARD_WIDTH = 131

        private val DAY_COLUMNS = 165..319
        private val DAY_ROWS = 42..79
        private const val MAX_DAY_DIGIT_WIDTH = 18

        /** On 62 pictures no character of a time was wider. Anything wider is digits that touch. */
        private const val MAX_TIME_DIGIT_WIDTH = 8

        /** The lightness from which a column is the gap between digits that touch. All strokes are darker, see [DARK]. */
        private const val TOUCHING_EDGE = 0.2

        private val TIMES = Regex("""(\d\d:\d\d)-(\d\d:\d\d)""")
        private const val UNKNOWN = '?'

        /**
         * Where each letter of the lines "Відключень", "не" and "прогнозується" begins, in pixels from the first one.
         * All other texts are unknown.
         */
        private val WITHOUT_OUTAGES =
            listOf(
                listOf(0, 8, 12, 23, 32, 42, 53, 62, 70, 78),
                listOf(0, 8),
                listOf(0, 8, 16, 25, 32, 41, 49, 57, 67, 75, 83, 91, 99),
            )

        /** The lightness from which there is nothing on a card. On 58 pictures its paper had at least 0.86. */
        private const val PAPER = 0.8

        /** The height of a digit in a time. The zones are measured on it, and are larger in larger digits. */
        private const val DIGIT_HEIGHT = 15.0
        private const val MAX_WIDTH_OF_ONE = 0.38

        /**
         * The lightness up to which a stroke is there, and from which it is missing. In 13,408 digits of 58 pictures the
         * strokes had at most 0.17 and the gaps at least 0.39.
         */
        private const val DARK = 0.24
        private const val LIGHT = 0.32

        /**
         * The strokes of each digit but the narrow 1: '#' for a dark zone, '.' for a light one, and '?' where the digit
         * can have either. The zones are the upper left and right strokes, the lower left and right ones, the right end of
         * the foot, the waist, and the space above and below the waist.
         */
        private val DIGITS =
            mapOf(
                '0' to "####?...",
                '2' to "?#?.##.?",
                '3' to ".#.###..",
                '4' to ".?##?##?",
                '5' to "#..###..",
                '6' to "#.####..",
                '7' to ".?.?.#?#",
                '8' to "######..",
                '9' to "##.###..",
            )

        /**
         * Returns the hours without power by group. The cards of [picture], a JPEG file, are for [groups] in this order.
         *
         * @throws ScheduleParseException if the picture is not one of a schedule, clearly names another day than [day], or
         * a card has another number, or anything but clear times in order or the words for a day without outages.
         */
        fun parse(
            groups: List<String>,
            day: LocalDate,
            picture: ByteArray,
        ): Map<String, List<TimeRange>> =
            ChernihivPictureParser(readJpegBrightness(picture) { width, height -> width == WIDTH && height == HEIGHT }).hours(groups, day)
    }
}
