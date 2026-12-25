package party.orlyk.outages.core.source.sumy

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

private const val WHITE = -1
private const val GREY = 0xF1F1F1FF.toInt()
private const val PHOTO = 0x001F56FF

/** The operator's picture for 7 October 2026, with one dark blue in place of the photo behind the table to make the file small. */
internal val sample: ByteArray =
    checkNotNull(SumyPictureParserTest::class.java.getResourceAsStream("/sumy/2026-10-07.png")).use { it.readBytes() }

/** The sample without a day in its title, so that it can stand for any day. */
internal val sampleForAnyDay: ByteArray by lazy { Drawing().apply { paint(340..639, 55..129, PHOTO) }.png() }

/** The sample as a drawing that can be changed. */
private class Drawing {
    private val picture = readPng(sample, PixelKind.RGBA) { _, _ -> true }
    private val stride = picture.width * PixelKind.RGBA.bytes

    fun paint(
        x: IntRange,
        y: IntRange,
        colour: Int,
    ) {
        for (row in y) {
            for (column in x) {
                for (i in 0..3) picture.pixels[row * stride + column * 4 + i] = (colour shr (24 - 8 * i)).toByte()
            }
        }
    }

    /** Copies the part at [x] and [y] to where [toX] and [toY] are its left and its top. */
    fun copy(
        x: IntRange,
        y: IntRange,
        toX: Int,
        toY: Int,
    ) {
        val rows = y.map { picture.pixels.copyOfRange(it * stride + x.first * 4, it * stride + (x.last + 1) * 4) }
        rows.forEachIndexed { i, row -> row.copyInto(picture.pixels, (toY + i) * stride + toX * 4) }
    }

    /** The drawing as a file, with [more] empty lines of pixels below it. */
    fun png(more: Int = 0): ByteArray {
        val rows = List(picture.height) { byteArrayOf(0) + picture.pixels.copyOfRange(it * stride, (it + 1) * stride) }
        return png(picture.width, rows + List(more) { ByteArray(stride + 1) }, byteArrayOf(8, 6, 0, 0, 0))
    }
}

class SumyPictureParserTest {
    private val drawing = Drawing()

    private fun parse(
        picture: ByteArray,
        day: LocalDate = LocalDate(2026, 10, 7),
    ) = SumyPictureParser.parse(SIX_QUEUES, day, picture)

    private fun assertRejected(
        reason: String,
        picture: ByteArray = drawing.png(),
    ) {
        val failure = assertFailsWith<ScheduleParseException> { parse(picture) }
        assertTrue(reason in failure.message.orEmpty(), "message was: ${failure.message}")
    }

    @Test
    fun readsTheSample() {
        assertEquals(
            mapOf(
                "1.1" to listOf(TimeRange(720, 960), TimeRange(1080, 1200), TimeRange(1230, 1320)),
                "1.2" to listOf(TimeRange(600, 840), TimeRange(960, 1080)),
                "2.1" to listOf(TimeRange(480, 720), TimeRange(900, 960), TimeRange(1230, 1320)),
                "2.2" to listOf(TimeRange(360, 600)),
                "3.1" to listOf(TimeRange(420, 480)),
                "3.2" to emptyList(),
                "4.1" to listOf(TimeRange(0, 90)),
                "4.2" to listOf(TimeRange(1320, 1440)),
                "5.1" to listOf(TimeRange(1200, 1440)),
                "5.2" to listOf(TimeRange(1080, 1320)),
                "6.1" to listOf(TimeRange(960, 1200), TimeRange(1320, 1440)),
                "6.2" to listOf(TimeRange(840, 1080), TimeRange(1200, 1440)),
            ),
            parse(sample),
        )
    }

    @Test
    fun rejectsAnotherTitle() {
        drawing.paint(200..200, 90..90, WHITE)

        assertRejected("unknown title")
    }

    @Test
    fun rejectsAPictureForAnotherDay() {
        for (day in listOf(LocalDate(2026, 10, 8), LocalDate(2026, 11, 7), LocalDate(2027, 10, 7))) {
            val failure = assertFailsWith<ScheduleParseException> { parse(sample, day) }
            assertEquals("the picture is for another day, 07.10.2026", failure.message)
        }
    }

    @Test
    fun acceptsAnUnknownDigitInTheDay() {
        // One pixel below the bar of the 7.
        drawing.paint(380..380, 100..100, WHITE)

        assertEquals(parse(sample), parse(drawing.png()))
        assertFailsWith<ScheduleParseException> { parse(drawing.png(), LocalDate(2026, 11, 7)) }
    }

    @Test
    fun rejectsAnotherHeading() {
        drawing.paint(400..400, 180..180, WHITE)

        assertRejected("unknown heading")
    }

    @Test
    fun rejectsAnotherOrderOfGroups() {
        // The number of group 1.1 in the row of group 1.2.
        drawing.copy(60..179, 252..287, 60, 382)

        assertRejected("unknown rows")
    }

    @Test
    fun rejectsATableWithoutARow() {
        drawing.paint(60..179, 252..287, PHOTO)

        assertRejected("unknown rows")
    }

    @Test
    fun rejectsAnUnknownCharacter() {
        // One pixel within the first zero of "07:00" in the row of group 3.1.
        drawing.paint(239..239, 793..793, 0x000000FF)

        assertRejected("group 3.1: unknown times \"?7:00-08:00\"")
    }

    @Test
    fun rejectsALengthThatIsNotThatOfTheTimes() {
        // The 7 of "07:00" in the row of group 3.1 in place of the 8 of "08:00" in that of 2.1.
        drawing.copy(248..266, 770..810, 248, 509)

        assertRejected("group 2.1: the length \"4год.00хв.\" is not that of the times")
    }

    @Test
    fun acceptsAnUnknownNumberOfHoursInTheLength() {
        drawing.copy(248..266, 770..810, 248, 509)
        // The 4 of "4 год." gets another shape.
        drawing.paint(246..248, 577..579, 0x000000FF)

        assertEquals(TimeRange(420, 720), parse(drawing.png()).getValue("2.1").first())
    }

    @Test
    fun rejectsABoxWithOtherLines() {
        drawing.paint(214..428, 560..600, GREY)

        assertRejected("group 2.1: a box with 1 lines of text")
    }

    @Test
    fun rejectsOutagesOutOfOrder() {
        // The second box of group 1.1 in place of the first.
        drawing.copy(473..712, 236..345, 201, 236)

        assertRejected("group 1.1: \"18:00 - 20:00\" overlaps")
    }

    @Test
    fun rejectsABoxAfterAnEmptyPlace() {
        drawing.paint(473..712, 236..345, PHOTO)

        assertRejected("group 1.1: a box after an empty place")
    }

    @Test
    fun rejectsARowWithNothing() {
        drawing.paint(201..240, 890..940, PHOTO)

        assertRejected("group 3.2: neither a box nor an empty place")
    }

    @Test
    fun rejectsABoxOfAnotherColour() {
        drawing.paint(473..712, 627..735, 0xFF8080FF.toInt())

        assertRejected("group 2.2: neither a box nor an empty place")
    }

    @Test
    fun rejectsAHigherRow() {
        assertRejected("a row of unknown height", drawing.png(more = 100 - 62))
    }

    @Test
    fun rejectsAnotherPicture() {
        assertRejected("not a PNG", "<html></html>".toByteArray())
        assertRejected("unknown size", drawing.png(more = 100))
    }
}
