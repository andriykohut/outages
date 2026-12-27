package party.orlyk.outages.core.source.kherson

import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.PdfText
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.readPdfText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KhersonTableParserTest {
    private val hours =
        mapOf(
            "1" to listOf("00:00-03:00 ", "09:00-12:00 ", "18:00-21:00"),
            "2" to listOf("03:00-06:00 ", "12:00-15:00 ", "21:00-00:00"),
            "3" to listOf("06:00-09:00 ", "15:00-18:00"),
        )

    /** The row of [queue] with its [lines] of hours, a line of 7 points each, around the height [y]. */
    private fun row(
        queue: String,
        y: Double,
        lines: List<String> = hours.getValue(queue),
        parts: List<String> = listOf("$queue.1", "$queue.2"),
        page: Int = 0,
    ): List<PdfText> =
        listOf(PdfText(page, 65.2, y, queue)) +
            parts.mapIndexed { i, part -> PdfText(page, 77.4, y + 30 - 20 * i, part) } +
            lines.mapIndexed { i, line -> PdfText(page, 21.7, y + 7 * ((lines.size - 1) / 2.0 - i), line) } +
            PdfText(page, 90.8, y, "2") +
            PdfText(page, 90.8, y - 7, "вул. Перекопська 7, 9-12")

    private val header =
        listOf(
            PdfText(0, 417.6, 568.5, "Г Р А Ф І К"),
            PdfText(0, 63.1, 545.3, "№  черги"),
            PdfText(0, 15.0, 548.7, "Орієнтовний час "),
            PdfText(0, 21.9, 541.8, "відключень"),
        )

    private fun table(vararg rows: List<PdfText>) = header + rows.toList().flatten()

    private fun assertRejected(
        reason: String,
        texts: List<PdfText>,
    ) = assertEquals("the table: $reason", assertFailsWith<ScheduleParseException> { KhersonTableParser.parse(texts) }.message)

    @Test
    fun readsTheOperatorsTable() {
        val file = checkNotNull(javaClass.getResourceAsStream("/kherson/table-2026-12-21.pdf")).use { it.readBytes() }

        val first = listOf(TimeRange(0, 180), TimeRange(540, 720), TimeRange(1080, 1260))
        val second = listOf(TimeRange(180, 360), TimeRange(720, 900), TimeRange(1260, 1440))
        val third = listOf(TimeRange(360, 540), TimeRange(900, 1080))
        val ofQueues = listOf(first, second, third, first, second, third)
        assertEquals(
            (1..6).flatMap { queue -> (1..3).map { "$queue.$it" to ofQueues[queue - 1] } }.toMap(),
            KhersonTableParser.parse(readPdfText(file)),
        )
    }

    @Test
    fun hoursPastMidnightAreAtBothEndsOfTheDay() {
        val table = table(row("1", 500.0, listOf("04:00-07:00 ", "22:00-01:00")))

        assertEquals(listOf(TimeRange(0, 60), TimeRange(240, 420), TimeRange(1320, 1440)), KhersonTableParser.parse(table)["1.1"])
    }

    @Test
    fun aQueueCanGoOnOnTheNextPage() {
        val table = table(row("1", 100.0, parts = listOf("1.1")), row("1", 500.0, parts = listOf("1.2"), page = 1))

        assertEquals(setOf("1.1", "1.2"), KhersonTableParser.parse(table).keys)
        assertRejected(
            "queue 1 has different hours in two places",
            table(row("1", 100.0), row("1", 500.0, listOf("00:00-03:00"), page = 1)),
        )
    }

    @Test
    fun rejectsHoursThatAreNotBesideTheirQueue() {
        val shifted = row("1", 500.0).map { if (it.text == "1") it.copy(y = 510.0) else it }
        assertRejected("the hours beside queue 1 are not in its row", table(shifted))
        assertRejected("no hours beside queue 2", table(row("1", 500.0), row("2", 400.0, lines = emptyList())))
    }

    @Test
    fun rejectsHoursInAnotherForm() {
        assertRejected("unknown hours \"9.00-12.00\"", table(row("1", 500.0, listOf("9.00-12.00"))))
        assertRejected("no such time: \"25:00\"", table(row("1", 500.0, listOf("25:00-26:00"))))
        assertRejected("\"09:00-09:00\" is no time or a whole day", table(row("1", 500.0, listOf("09:00-09:00"))))
        assertRejected("\"10:00-13:00\" overlaps other hours of the queue", table(row("1", 500.0, listOf("09:00-12:00", "10:00-13:00"))))
    }

    @Test
    fun rejectsPartsWithoutAQueueAndTheOtherWayRound() {
        assertRejected("part 2.1 without its queue", table(row("1", 500.0, parts = listOf("1.1", "2.1"))))
        assertRejected("queue 2 without parts", table(row("1", 500.0), row("2", 400.0, parts = emptyList())))
        assertRejected("no queues", header)
    }
}
