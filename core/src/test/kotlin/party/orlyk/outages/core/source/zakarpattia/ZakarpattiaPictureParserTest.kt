package party.orlyk.outages.core.source.zakarpattia

import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.PixelKind
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.png
import party.orlyk.outages.core.source.readPng
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val WIDTH = 2020
private const val HEIGHT = 530
internal const val WHITE = 0xFFFFFF
internal const val YELLOW = 0xFEFF00
private const val PURPLE = 0xB37ED8

/** The operator's schedule for 24 January 2026. */
internal val sample: ByteArray =
    checkNotNull(ZakarpattiaPictureParserTest::class.java.getResourceAsStream("/zakarpattia/2026-01-24.png")).use { it.readBytes() }

/** The sample as a drawing that can be changed. */
internal class Drawing {
    private val pixels = readPng(sample, PixelKind.RGBA) { _, _ -> true }.pixels

    fun paint(
        x: IntRange,
        y: IntRange,
        colour: Int,
    ) {
        for (row in y) {
            for (column in x) set(column, row, colour)
        }
    }

    /** Writes [day], such as "05.03.2027", into the title with the digits of the hours above the table. */
    fun writeDay(day: String) {
        val hours = listOf(202, 277, 353, 428, 503, 578, 654, 729, 804, 879)
        val places = listOf(1316, 1325, 1338, 1347, 1360, 1369, 1378, 1387)
        val header = pixels.copyOf()
        for ((digit, left) in day.filter { it.isDigit() }.toList().zip(places)) {
            for (y in 0..11) {
                for (x in 0..8) {
                    // The hours are written upwards.
                    val ink = header[((99 - x) * WIDTH + hours[digit.digitToInt()] + 11 + y) * 4].toInt() and 0xFF
                    set(left + x, 24 + y, ink * 0x010101)
                }
            }
        }
    }

    private fun set(
        x: Int,
        y: Int,
        colour: Int,
    ) {
        for (i in 0..2) pixels[(y * WIDTH + x) * 4 + i] = (colour shr (16 - 8 * i)).toByte()
    }

    fun png(): ByteArray =
        png(
            WIDTH,
            List(HEIGHT) { byteArrayOf(0) + pixels.copyOfRange(it * WIDTH * 4, (it + 1) * WIDTH * 4) },
            header = byteArrayOf(8, 6, 0, 0, 0),
        )
}

class ZakarpattiaPictureParserTest {
    private val drawing = Drawing()

    private fun parse() = ZakarpattiaPictureParser.parse(SIX_QUEUES, drawing.png())

    private fun assertRejected(reason: String) {
        val failure = assertFailsWith<ScheduleParseException> { parse() }
        assertTrue(reason in failure.message.orEmpty(), "message was: ${failure.message}")
    }

    @Test
    fun readsTheSample() {
        val night = TimeRange(0, 150)
        val dawn = TimeRange(150, 360)
        val morning = TimeRange(360, 570)
        val noon = TimeRange(570, 780)
        val afternoon = TimeRange(780, 990)
        val evening = TimeRange(990, 1230)
        val late = TimeRange(1230, 1440)

        val picture = ZakarpattiaPictureParser.parse(SIX_QUEUES, sample)

        assertEquals(LocalDate(2026, 1, 24), picture.day)
        assertEquals(
            mapOf(
                "1.1" to listOf(dawn, noon, evening),
                "1.2" to listOf(night, morning, afternoon, late),
                "2.1" to listOf(night, morning, afternoon, late),
                "2.2" to listOf(night, morning, afternoon, late),
                "3.1" to listOf(morning, afternoon, late),
                "3.2" to listOf(dawn, noon, evening),
                "4.1" to listOf(dawn, noon, evening),
                "4.2" to listOf(night, noon, evening),
                "5.1" to listOf(morning, afternoon, late),
                "5.2" to listOf(night, morning, afternoon, TimeRange(1230, 1320)),
                "6.1" to listOf(dawn, noon, evening),
                "6.2" to listOf(dawn, noon, evening),
            ),
            picture.hours,
        )
    }

    @Test
    fun readsTheFirstAndTheLastCell() {
        drawing.paint(204..240, 127..154, YELLOW)
        drawing.paint(1971..2007, 487..514, PURPLE)

        val hours = parse().hours

        assertEquals(TimeRange(0, 30), hours.getValue("1.1").first())
        assertEquals(TimeRange(1410, 1440), hours.getValue("6.2").last())
    }

    @Test
    fun readsEveryDigitOfTheDay() {
        for ((written, day) in listOf(
            "05.03.2027" to LocalDate(2027, 3, 5),
            "18.04.2027" to LocalDate(2027, 4, 18),
            "26.09.2030" to LocalDate(2030, 9, 26),
            "31.10.2028" to LocalDate(2028, 10, 31),
        )) {
            drawing.writeDay(written)
            assertEquals(day, parse().day, written)
        }
    }

    @Test
    fun rejectsADayThatDoesNotExist() {
        drawing.writeDay("31.02.2026")

        assertRejected("31.02.2026")
    }

    @Test
    fun rejectsADayThatIsNotWrittenInDigits() {
        drawing.paint(1325..1333, 24..35, WHITE)
        assertRejected("unknown day")

        // The top of the second digit, 4.
        drawing.writeDay("24.01.2026")
        drawing.paint(1325..1333, 24..26, WHITE)
        assertRejected("unknown day")
    }

    @Test
    fun rejectsTheColourOfAnotherQueue() {
        drawing.paint(204..240, 127..154, PURPLE)

        assertRejected("group 1.1 at 00:00")
    }

    @Test
    fun rejectsACellThatIsNotOfOneColour() {
        // The last pixel of the cell of 6.2 at 23:30.
        drawing.paint(2007..2007, 514..514, PURPLE)

        assertRejected("group 6.2 at 23:30")
    }

    @Test
    fun rejectsAnotherTitle() {
        // One pixel of the first letter.
        drawing.paint(804..804, 30..30, 0xFF0000)

        assertRejected("not the known table")
    }

    @Test
    fun rejectsATableThatChanged() {
        // One pixel in the label of an hour.
        drawing.paint(230..230, 80..80, 0xFF0000)

        assertRejected("not the known table")
    }

    @Test
    fun rejectsAnotherPicture() {
        assertFailsWith<ScheduleParseException> { ZakarpattiaPictureParser.parse(SIX_QUEUES, "<html></html>".toByteArray()) }
    }
}
