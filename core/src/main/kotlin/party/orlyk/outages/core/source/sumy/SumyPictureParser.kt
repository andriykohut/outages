package party.orlyk.outages.core.source.sumy

import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Picture
import party.orlyk.outages.core.source.PixelKind
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.outageHours
import party.orlyk.outages.core.source.readPng
import java.util.zip.CRC32
import kotlin.math.abs

/**
 * Strict parser for the pictures in which Сумиобленерго publishes its schedules.
 *
 * A picture is a table on a dark photo, with a row for each group: its number, and a light box for each outage, with
 * its times, such as "08:00 - 12:00", and below them its length, "4 год. 00 хв.". A row without outages has a dash and
 * is lower. The width depends on the longest row.
 *
 * The operator's software draws the same text in the same pixels every time. So nothing is recognised by likeness: each
 * character, label and heading has to be one of the known shapes, which are compared by their checksums.
 */
internal class SumyPictureParser private constructor(
    private val picture: Picture,
) {
    private fun hours(
        groups: List<String>,
        day: LocalDate,
    ): Map<String, List<TimeRange>> {
        if (checksum(TITLE_COLUMNS, TITLE_ROWS, ::isWhite) != TITLE) throw ScheduleParseException("the picture has an unknown title")
        checkDay(day)
        if (checksum(HEADING_COLUMNS, HEADING_ROWS, ::isWhite) != HEADING) {
            throw ScheduleParseException("the table has an unknown heading")
        }
        val labels = linesOfText(LABEL_COLUMNS, HEADING_ROWS.last until picture.height, ::isWhite).filter { it.count() == LABEL_HEIGHT }
        if (labels.map { checksum(LABEL_COLUMNS, it, ::isWhite) } != LABELS) throw ScheduleParseException("the table has unknown rows")

        val hours = groups.zip(labels) { group, label -> group to hours(group, label.first) }.toMap()
        // Boxes in a second line would make their row higher.
        val height = HEIGHT - hours.values.count { it.isEmpty() } * THREE_DASHES_LOWER / 3
        if (abs(picture.height - height) > ROUNDING) throw ScheduleParseException("the table has a row of unknown height")
        return hours
    }

    /**
     * Checks that the title does not name another day than [day]. Not every digit was seen in every place of the title
     * when the shapes were collected, so one with an unknown shape is accepted.
     */
    private fun checkDay(day: LocalDate) {
        val (year, month, dayOfMonth) = day.toString().split('-')
        val expected = "$dayOfMonth.$month.$year"
        val printed = linesOfText(DAY_COLUMNS, TITLE_ROWS, ::isWhite).joinToString("") { text(DAY_COLUMNS, it, ::isWhite) }
        if (printed.length == expected.length && printed.indices.any { printed[it] != expected[it] && printed[it] != UNKNOWN }) {
            throw ScheduleParseException("the picture is for another day, $printed")
        }
    }

    /** Reads the row of [group], whose label begins at the line of pixels [top]. */
    private fun hours(
        group: String,
        top: Int,
    ): List<TimeRange> {
        val spans = mutableListOf<Pair<String, String>>()
        val lengths = mutableListOf<String>()
        for ((place, left) in (BOXES_LEFT..picture.width - BOX_WIDTH step BOX_STEP).withIndex()) {
            val fill = pixel(left + 7, top + 50)
            if (fill in BOX_COLOURS) {
                if (spans.size < place) throw ScheduleParseException("group $group: a box after an empty place")
                val (times, length) = textInBox(group, left, top, fill)
                val span = TIMES.matchEntire(times) ?: throw ScheduleParseException("group $group: unknown times \"$times\"")
                spans += span.groupValues[1] to span.groupValues[2]
                lengths += length
                continue
            }
            val columns = left until left + BOX_WIDTH
            val drawn = linesOfText(columns, top - 14..top + 33, ::isLight).map { checksum(columns, it, ::isLight) }
            val expected = if (place == 0) listOf(DASH) else emptyList()
            if (drawn != expected) throw ScheduleParseException("group $group: neither a box nor an empty place")
        }
        return outageHours(spans, "group $group").onEachIndexed { i, outage -> checkLength(group, outage, lengths[i]) }
    }

    /** Returns the two lines of text in a box of the colour [fill], without spaces. */
    private fun textInBox(
        group: String,
        left: Int,
        top: Int,
        fill: Int,
    ): List<String> {
        val columns = left + 13..left + 227
        val isInk = { pixel: Int -> red(pixel) * 2 < red(fill) }
        val lines = linesOfText(columns, top - 12..top + 87, isInk)
        if (lines.size != 2) throw ScheduleParseException("group $group: a box with ${lines.size} lines of text")
        return lines.map { text(columns, it, isInk) }
    }

    /**
     * Checks the length printed below the times. The number of hours can be a character that is not known: no outage was
     * longer than four hours when the shapes were collected.
     */
    private fun checkLength(
        group: String,
        outage: TimeRange,
        printed: String,
    ) {
        val minutes = outage.end - outage.start
        val expected = "${minutes / 60}год.${(minutes % 60).toString().padStart(2, '0')}хв."
        if (printed != expected && printed != expected.replaceRange(0, 1, UNKNOWN.toString())) {
            throw ScheduleParseException("group $group: the length \"$printed\" is not that of the times")
        }
    }

    /** The characters in the line of text that covers [rows], without spaces and with [UNKNOWN] for an unknown shape. */
    private fun text(
        columns: IntRange,
        rows: IntRange,
        drawn: (Int) -> Boolean,
    ): String =
        runs(columns) { x -> rows.any { y -> drawn(pixel(x, y)) } }
            .joinToString("") { (CHARACTERS[checksum(it, rows, drawn)] ?: UNKNOWN).toString() }

    /** The lines of pixels among [rows] that have any [drawn] pixel in [columns], those without a gap between them together. */
    private fun linesOfText(
        columns: IntRange,
        rows: IntRange,
        drawn: (Int) -> Boolean,
    ): List<IntRange> = runs(rows) { y -> columns.any { x -> drawn(pixel(x, y)) } }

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

    /** The CRC-32 of which pixels are [drawn], column by column. */
    private fun checksum(
        columns: IntRange,
        rows: IntRange,
        drawn: (Int) -> Boolean,
    ): Long {
        val checksum = CRC32()
        for (x in columns) {
            for (y in rows) checksum.update(if (drawn(pixel(x, y))) 1 else 0)
        }
        return checksum.value
    }

    /** The pixel as four bytes: red, green, blue, and 255 because all are opaque. */
    private fun pixel(
        x: Int,
        y: Int,
    ): Int {
        if (x >= picture.width || y !in 0 until picture.height) throw ScheduleParseException("the picture ends within the table")
        val at = (y * picture.width + x) * PixelKind.RGBA.bytes
        return (0 until PixelKind.RGBA.bytes).fold(0) { pixel, i -> (pixel shl 8) or (picture.pixels[at + i].toInt() and 0xFF) }
    }

    private fun red(pixel: Int): Int = pixel ushr 24

    /** The edges of white letters are mixed with the photo behind them, but what they cover as a whole is white. */
    private fun isWhite(pixel: Int): Boolean = pixel == -1

    /** Whether the pixel cannot be of the photo, which is dark blue around the boxes. */
    private fun isLight(pixel: Int): Boolean = red(pixel) > 64

    companion object {
        private val WIDTHS = 652..2500

        /** The height when every group has outages, and how much lower three rows with dashes make it. */
        private const val HEIGHT = 1862
        private const val THREE_DASHES_LOWER = 113
        private const val ROUNDING = 2
        private val HEIGHTS = 1400..HEIGHT

        /** The title's words before the day. */
        private val TITLE_COLUMNS = 150..339
        private val TITLE_ROWS = 55..129
        private const val TITLE = 0x6E0D7DC8L
        private val DAY_COLUMNS = 340..639

        /** "Підчерга" and "Діапазони відключень". */
        private val HEADING_COLUMNS = 45..539
        private val HEADING_ROWS = 165..214
        private const val HEADING = 0x6C2A102EL

        /** The groups' numbers, from "1.1" to "6.2". */
        private val LABEL_COLUMNS = 60..179
        private const val LABEL_HEIGHT = 36
        private val LABELS =
            listOf(
                *arrayOf(0x4C9FA52BL, 0x1D5F957BL, 0xA90090E3L, 0xF8C0A0B3L, 0xE903DE6CL, 0xB8C3EE3CL),
                *arrayOf(0xA996AEB0L, 0xF8569EE0L, 0xF036E6A0L, 0xA1F6D6F0L, 0x759A725EL, 0x245A420EL),
            )

        private const val BOXES_LEFT = 201
        private const val BOX_STEP = 272
        private const val BOX_WIDTH = 240

        /** Grey for the first half of a queue and yellow for the second. */
        private val BOX_COLOURS = listOf(0xF1F1F1FF.toInt(), 0xFFF9CDFF.toInt())
        private const val DASH = 0x7B171948L

        private val TIMES = Regex("""(\d\d:\d\d)-(\d\d:\d\d)""")
        private const val UNKNOWN = '?'

        /** The shapes of each character in the title's day and in a box. A shape depends a little on the place in the line. */
        private val CHARACTERS: Map<Long, Char> =
            mapOf(
                '0' to
                    listOf(
                        0x044765E6L,
                        0x13C3FA46L,
                        0x61898980L,
                        0x7DD1CB40L,
                        0xBE44C146L,
                        0xC09AB072L,
                        0x698CB4E9L,
                        0x6F0FBCD5L,
                        0xC7F762D9L,
                    ),
                '1' to listOf(0x055DEBF1L, 0x476F550DL, 0x5493F1E8L, 0xCE75928EL, 0x1AB74F3EL, 0xC2A21C1DL, 0xE3F4B523L),
                '2' to listOf(0x2ED9F9D6L, 0x7350B660L, 0xE9D41203L, 0xEFE2433EL, 0x524FC0DAL, 0x78265255L, 0xCC4ECD7DL),
                '3' to listOf(0x4F0F7D6AL, 0x518AB8B6L, 0x7A0FBF77L, 0xBD232589L, 0xC7761C1DL, 0xC7AD0B87L, 0x47E79341L, 0x9CF9764DL),
                '4' to listOf(0x0EB50EAAL, 0x3D760E6BL, 0x86D0E0BFL, 0xD7A15B29L),
                '5' to listOf(0x63665DE5L, 0x9E45D0F5L, 0x88547710L),
                '6' to listOf(0xC2B47182L, 0xE0F7581AL, 0x2966007AL),
                '7' to listOf(0x603771B7L, 0x999D5E3CL, 0xA1C51C7FL),
                '8' to listOf(0x310B7AF5L, 0x36A2779FL, 0x899AD0C8L),
                '9' to listOf(0x75D3AC5AL, 0x9883D78FL, 0xD10652FEL),
                ':' to listOf(0x4120D181L),
                '-' to listOf(0x3EC28BE1L),
                '.' to listOf(0x557E1E52L, 0x90546569L, 0x99D41ECCL, 0x84F2FF98L, 0x9DEDCB92L),
                'г' to listOf(0x9C56324EL),
                'о' to listOf(0x953335FBL, 0xD937E61FL),
                'д' to listOf(0x69FD6861L, 0x82B5BA36L),
                'х' to listOf(0x91F1ACD0L, 0xF3150D5FL),
                'в' to listOf(0x58440216L, 0x83FE449DL),
            ).flatMap { (character, shapes) -> shapes.map { it to character } }.toMap()

        /**
         * Returns the hours without power on [day] by group. The rows of [picture], a PNG file, are for [groups] in this
         * order.
         *
         * @throws ScheduleParseException if the picture has another title, day, heading or rows, or a row has anything but
         * boxes with times in order and their right lengths, or a dash.
         */
        fun parse(
            groups: List<String>,
            day: LocalDate,
            picture: ByteArray,
        ): Map<String, List<TimeRange>> =
            SumyPictureParser(readPng(picture, PixelKind.RGBA) { width, height -> width in WIDTHS && height in HEIGHTS }).hours(groups, day)
    }
}
