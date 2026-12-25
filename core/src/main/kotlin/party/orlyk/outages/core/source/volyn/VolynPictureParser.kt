package party.orlyk.outages.core.source.volyn

import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.PixelKind
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.readPng
import java.util.zip.CRC32

/**
 * Strict parser for the pictures in which Волиньобленерго publishes its schedules.
 *
 * A picture has two tables, for the hours before and after noon, with a row for each group and a cell for each half
 * hour. A cell is of the one colour or of the other, as the legend below the tables says. The operator's software draws
 * every picture in the same way, so all that differs is the day in the title «ГПВ на …», the time below it, the totals
 * beside it, and the cells.
 */
internal object VolynPictureParser {
    private const val WIDTH = 1750
    private const val HEIGHT = 2250
    private const val PIXEL_BYTES = 3

    private const val SLOTS = 48
    private const val SLOT_MINUTES = 30
    private const val SLOTS_IN_TABLE = 24

    /** The places of the cells, in pixels: the first column, the first rows of both tables, and the steps between cells. */
    private const val LEFT = 176
    private val TOPS = listOf(420, 1311)
    private const val COLUMN = 65
    private const val ROW = 60
    private const val CELL_WIDTH = 62
    private const val CELL_HEIGHT = 57

    private const val POWER = 0xB9C8D7
    private const val NO_POWER = 0x446E9B

    /**
     * The places of the title's words before the day and of the empty space after it. The space ends where the totals
     * can begin: their table grows to the left with the number of digits in it.
     */
    private val TITLE_ROWS = 150..204
    private val TITLE_COLUMNS = listOf(0..154, 380..600)

    /** The CRC-32 of the pixels in these places. */
    private const val TITLE_CHECKSUM = 2452360650L

    /** The first line of pixels below the title, the time and the totals. */
    private const val TABLES_TOP = 280

    /**
     * The CRC-32 of all pixels from [TABLES_TOP] on when the cells are black. It has the names of the hours and of the
     * groups and the legend in it, so a table with other hours, another order of groups or another meaning of the
     * colours is not read wrongly.
     */
    private const val TABLES_CHECKSUM = 1589401321L

    /**
     * Returns the hours without power by group. The rows of [picture], a PNG file, are for [groups] in this order.
     *
     * @throws ScheduleParseException if the title has other words, or if anything in the tables or the legend differs
     * but the colours of whole cells.
     */
    fun parse(
        groups: List<String>,
        picture: ByteArray,
    ): Map<String, List<TimeRange>> {
        val pixels = readPng(picture, PixelKind.RGB) { width, height -> width == WIDTH && height == HEIGHT }.pixels
        val title = CRC32()
        for (y in TITLE_ROWS) {
            for (x in TITLE_COLUMNS) title.update(pixels, (y * WIDTH + x.first) * PIXEL_BYTES, x.count() * PIXEL_BYTES)
        }
        if (title.value != TITLE_CHECKSUM) throw ScheduleParseException("the picture has an unknown title")
        val hours =
            groups.withIndex().associate { (row, group) ->
                val off =
                    (0 until SLOTS).filter { slot ->
                        when (takeCell(pixels, row, slot)) {
                            POWER -> false
                            NO_POWER -> true
                            else -> throw ScheduleParseException("group $group at ${time(slot)}: the cell has an unknown colour")
                        }
                    }
                group to ranges(off)
            }
        val tables = CRC32().apply { update(pixels, TABLES_TOP * WIDTH * PIXEL_BYTES, (HEIGHT - TABLES_TOP) * WIDTH * PIXEL_BYTES) }
        if (tables.value != TABLES_CHECKSUM) throw ScheduleParseException("the picture is not the known table")
        return hours
    }

    /** Makes the cell black and returns the colour it had, or null if it had more than one. */
    private fun takeCell(
        pixels: ByteArray,
        row: Int,
        slot: Int,
    ): Int? {
        val left = LEFT + slot % SLOTS_IN_TABLE * COLUMN
        val top = TOPS[slot / SLOTS_IN_TABLE] + row * ROW
        val colours = mutableSetOf<Int>()
        for (y in top until top + CELL_HEIGHT) {
            for (x in left until left + CELL_WIDTH) {
                val at = (y * WIDTH + x) * PIXEL_BYTES
                colours += (0 until PIXEL_BYTES).fold(0) { colour, i -> (colour shl 8) or (pixels[at + i].toInt() and 0xFF) }
                pixels.fill(0, at, at + PIXEL_BYTES)
            }
        }
        return colours.singleOrNull()
    }

    private fun ranges(slots: List<Int>): List<TimeRange> {
        val starts = slots.filter { it - 1 !in slots }
        val ends = slots.filter { it + 1 !in slots }
        return starts.zip(ends) { first, last -> TimeRange(first * SLOT_MINUTES, (last + 1) * SLOT_MINUTES) }
    }

    private fun time(slot: Int): String = "%02d:%02d".format(slot / 2, slot % 2 * SLOT_MINUTES)
}
