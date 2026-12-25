package party.orlyk.outages.core.source.zakarpattia

import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.HALF_HOURS
import party.orlyk.outages.core.source.Picture
import party.orlyk.outages.core.source.PixelKind
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.dottedDate
import party.orlyk.outages.core.source.halfHourRanges
import party.orlyk.outages.core.source.halfHourStart
import party.orlyk.outages.core.source.readPng
import java.util.zip.CRC32
import kotlin.math.abs

/** The [day] that a picture names in its title, and the [hours] without power by group. */
internal class ZakarpattiaPicture(
    val day: LocalDate,
    val hours: Map<String, List<TimeRange>>,
)

/**
 * Strict parser for the pictures in which Закарпаттяобленерго publishes its schedules.
 *
 * A picture is a table with a row for each group and a cell for each half-hour, which has the colour of the group's own
 * label without power and is white with it. The title above it ends with the day, such as "24.01.2026р.". The operator's
 * software draws every picture in the same way, so all that differs is the digits of the day and the cells.
 */
internal object ZakarpattiaPictureParser {
    private const val WIDTH = 2020
    private const val HEIGHT = 530

    /** The top of the first row, and the steps from a queue to the next and from its first half to its second. */
    private const val TOP = 127
    private const val QUEUE = 66
    private const val HALF_QUEUE = 30
    private const val CELL_HEIGHT = 28

    /** A column within the labels of the groups, to the left of their text. */
    private const val LABEL = 110
    private const val WHITE = 0xFFFFFFFF.toInt()

    /** The places of the day's eight digits. */
    private val DIGITS_LEFT = listOf(1316, 1325, 1338, 1347, 1360, 1369, 1378, 1387)
    private const val DIGITS_TOP = 24
    private const val DIGIT_WIDTH = 9
    private const val DIGIT_HEIGHT = 12

    /** How much of its ink a digit can have in other rows than the same digit elsewhere. Different digits have at least 8%. */
    private const val MAX_DIFFERENCE_PERCENT = 3

    /**
     * The CRC-32 of all pixels when the cells and the day's digits are zero. It has the title's words and the names of the
     * hours and of the groups in it, so a table with other hours or another order of groups is not read wrongly.
     */
    private const val CHECKSUM = 3666380200L

    /**
     * Returns the schedule in [png], a PNG file whose rows are for [groups] in this order.
     *
     * @throws ScheduleParseException if anything differs from the known table but the day and the colours of whole cells.
     */
    fun parse(
        groups: List<String>,
        png: ByteArray,
    ): ZakarpattiaPicture {
        val picture = readPng(png, PixelKind.RGBA) { width, height -> width == WIDTH && height == HEIGHT }
        val hours =
            groups.withIndex().associate { (row, group) ->
                val label = picture.pixel(LABEL, top(row))
                val off =
                    (0 until HALF_HOURS).filter { slot ->
                        when (takeCell(picture, row, slot)) {
                            WHITE -> false
                            label -> true
                            else -> throw ScheduleParseException("group $group at ${halfHourStart(slot)}: the cell has an unknown colour")
                        }
                    }
                group to halfHourRanges(off)
            }
        val digits = DIGITS_LEFT.map { takeDigit(picture, it) }
        if (CRC32().apply { update(picture.pixels) }.value != CHECKSUM) throw ScheduleParseException("the picture is not the known table")
        return ZakarpattiaPicture(day(digits, picture), hours)
    }

    private fun top(row: Int): Int = TOP + row / 2 * QUEUE + row % 2 * HALF_QUEUE

    /** The line above the table's cells at which the half-hour in [slot] begins. The lines are 37.625 pixels apart. */
    private fun line(slot: Int): Int = 202 + (slot * 301 + 4) / 8

    /** Makes the cell zero and returns the colour it had, or null if it had more than one. */
    private fun takeCell(
        picture: Picture,
        row: Int,
        slot: Int,
    ): Int? {
        // Only the hours have lines between their cells, two pixels wide. The colour changes in the middle of the others.
        val columns = if (slot % 2 == 0) line(slot) + 2..line(slot + 1) else line(slot) + 1 until line(slot + 1)
        return picture.takeColour(columns, top(row) until top(row) + CELL_HEIGHT)
    }

    /** Makes the digit zero and returns the ink that each of its rows had. */
    private fun takeDigit(
        picture: Picture,
        left: Int,
    ): List<Int> {
        val columns = left until left + DIGIT_WIDTH
        val rows = DIGITS_TOP until DIGITS_TOP + DIGIT_HEIGHT
        val ink = rows.map { y -> columns.sumOf { x -> picture.ink(x, y) } }
        picture.takeColour(columns, rows)
        return ink
    }

    /**
     * Reads the day from the ink in the rows of its [digits].
     *
     * The edges of a digit are drawn differently in each place, because the digits are not a whole number of pixels apart.
     * The ink in a row stays the same. So the digits are compared by it with those in the names of the hours, which are
     * written upwards in the same font: "00:00" to "09:00" have every digit in the second place.
     */
    private fun day(
        digits: List<List<Int>>,
        picture: Picture,
    ): LocalDate {
        val known =
            (0..9).map { hour ->
                val left = line(hour * 2) + 11
                (left until left + DIGIT_HEIGHT).map { x -> (91..99).sumOf { y -> picture.ink(x, y) } }
            }
        val text =
            digits.joinToString("") { digit ->
                known.indices.singleOrNull { isSame(digit, known[it]) }?.toString()
                    ?: throw ScheduleParseException("the title has an unknown day")
            }
        return dottedDate("${text.substring(0, 2)}.${text.substring(2, 4)}.${text.substring(4)}")
    }

    private fun isSame(
        digit: List<Int>,
        known: List<Int>,
    ): Boolean {
        val difference = digit.zip(known) { a, b -> abs(a - b) }.sum()
        val ink = digit.zip(known) { a, b -> maxOf(a, b) }.sum()
        return difference * 100 <= ink * MAX_DIFFERENCE_PERCENT
    }

    /** How dark the pixel of black text on white is, from 0 to 255. Its first byte is red. */
    private fun Picture.ink(
        x: Int,
        y: Int,
    ): Int = 255 - (pixel(x, y) ushr 24)
}
