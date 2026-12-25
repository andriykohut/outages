package party.orlyk.outages.core.source.volyn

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

private const val WIDTH = 1750
private const val HEIGHT = 2250
internal const val POWER = 0xB9C8D7
internal const val NO_POWER = 0x446E9B

internal val sample: ByteArray =
    checkNotNull(VolynPictureParserTest::class.java.getResourceAsStream("/volyn/2026-11-20.png")).use { it.readBytes() }

/** The sample as a drawing that can be changed. */
internal class Drawing {
    private val pixels = readPng(sample, PixelKind.RGB) { _, _ -> true }.pixels

    fun paint(
        x: IntRange,
        y: IntRange,
        colour: Int,
    ) {
        for (row in y) {
            for (column in x) {
                for (i in 0..2) pixels[(row * WIDTH + column) * 3 + i] = (colour shr (16 - 8 * i)).toByte()
            }
        }
    }

    fun png(): ByteArray = png(WIDTH, List(HEIGHT) { byteArrayOf(0) + pixels.copyOfRange(it * WIDTH * 3, (it + 1) * WIDTH * 3) })
}

class VolynPictureParserTest {
    private val drawing = Drawing()

    private fun assertRejected(reason: String) {
        val failure = assertFailsWith<ScheduleParseException> { VolynPictureParser.parse(SIX_QUEUES, drawing.png()) }
        assertTrue(reason in failure.message.orEmpty(), "message was: ${failure.message}")
    }

    @Test
    fun readsTheSample() {
        val before = TimeRange(570, 810)
        val morning = TimeRange(630, 810)
        val afternoon = TimeRange(810, 1020)
        val evening = TimeRange(1020, 1230)
        val night = TimeRange(1230, 1440)

        assertEquals(
            mapOf(
                "1.1" to listOf(morning, evening),
                "1.2" to listOf(morning, evening),
                "2.1" to listOf(afternoon, night),
                "2.2" to listOf(afternoon, night),
                "3.1" to listOf(afternoon),
                "3.2" to listOf(afternoon, night),
                "4.1" to listOf(afternoon, night),
                "4.2" to listOf(afternoon, night),
                "5.1" to listOf(before, evening),
                "5.2" to listOf(before, evening),
                "6.1" to listOf(before, TimeRange(1020, 1050)),
                "6.2" to listOf(before, evening),
            ),
            VolynPictureParser.parse(SIX_QUEUES, sample),
        )
    }

    @Test
    fun readsTheFirstAndTheLastCell() {
        drawing.paint(176..237, 420..476, NO_POWER)
        drawing.paint(1671..1732, 1971..2027, NO_POWER)

        val hours = VolynPictureParser.parse(SIX_QUEUES, drawing.png())

        assertEquals(TimeRange(0, 30), hours.getValue("1.1").first())
        assertEquals(TimeRange(1410, 1440), hours.getValue("6.2").last())
    }

    @Test
    fun theLogoTheTimesAndTheTotalsCanBeAnything() {
        drawing.paint(0 until WIDTH, 0..149, POWER)
        drawing.paint(155..379, 150..204, POWER)
        drawing.paint(601 until WIDTH, 150..204, POWER)
        drawing.paint(0 until WIDTH, 205..279, POWER)

        assertEquals(VolynPictureParser.parse(SIX_QUEUES, sample), VolynPictureParser.parse(SIX_QUEUES, drawing.png()))
    }

    @Test
    fun rejectsAnotherTitle() {
        // One pixel of the first letter.
        drawing.paint(20..20, 180..180, 0xFF0000)

        assertRejected("unknown title")
    }

    @Test
    fun rejectsWordsAfterTheDay() {
        drawing.paint(390..395, 180..190, NO_POWER)

        assertRejected("unknown title")
    }

    @Test
    fun rejectsAThirdColour() {
        drawing.paint(241..302, 480..536, 0xFFFF00)

        assertRejected("group 1.2 at 00:30")
    }

    @Test
    fun rejectsACellThatIsNotOfOneColour() {
        // The last pixel of the cell of 6.2 at 12:00.
        drawing.paint(237..237, 2027..2027, POWER)

        assertRejected("group 6.2 at 12:00")
    }

    @Test
    fun rejectsATableThatChanged() {
        // One pixel in the label of an hour.
        drawing.paint(200..200, 370..370, 0xFF0000)

        assertRejected("not the known table")
    }

    @Test
    fun rejectsOtherColoursInTheLegend() {
        drawing.paint(560..570, 2100..2110, NO_POWER)

        assertRejected("not the known table")
    }

    @Test
    fun rejectsAnotherPicture() {
        assertFailsWith<ScheduleParseException> { VolynPictureParser.parse(SIX_QUEUES, "<html></html>".toByteArray()) }
    }
}
