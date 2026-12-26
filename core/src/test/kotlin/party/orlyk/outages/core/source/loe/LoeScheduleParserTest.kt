package party.orlyk.outages.core.source.loe

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.readMalformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoeScheduleParserTest {
    private fun resource(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/loe/$name")) { "missing test resource $name" }
            .use { it.readBytes().toString(Charsets.UTF_8) }

    private val document = resource("today-2026-12-16.html")

    private val line11 = "<p>Група 1.1. Електроенергії немає з 12:30 до 16:30.</p>"
    private val line31 = "<p>Група 3.1. Електроенергії немає з 06:00 до 09:30, з 16:30 до 20:00.</p>"
    private val line32 = "<p>Група 3.2. Електроенергії немає з 12:30 до 17:00.</p>"
    private val line62 = "<p>Група 6.2. Електроенергії немає з 06:00 до 09:30, з 14:00 до 18:30.</p>"
    private val publishedLine = "<p><b>Інформація станом на 21:32 15.12.2026</b></p>"

    private fun String.replaceLine(
        old: String,
        new: String,
    ): String {
        require(old in this) { "document does not contain $old" }
        return replace(old, new)
    }

    private fun String.withLine11(text: String) = replaceLine(line11, "<p>$text</p>")

    private fun assertRejected(
        rawHtml: String,
        expectedInMessage: String? = null,
    ) {
        val failure = assertFailsWith<ScheduleParseException> { LoeScheduleParser.parse(rawHtml) }
        if (expectedInMessage != null) {
            assertTrue(expectedInMessage in failure.message.orEmpty(), "message was: ${failure.message}")
        }
    }

    @Test
    fun parsesRealDocument() {
        val v = LoeScheduleParser.parse(document)!!

        assertEquals("loe", v.sourceId)
        assertEquals(LocalDate(2026, 12, 16), v.date)
        assertEquals(LocalDateTime(2026, 12, 15, 21, 32), v.publishedAt)
        assertEquals(LoeScheduleParser.GROUPS, v.groups.keys.sorted())
        assertEquals(listOf(TimeRange(360, 570), TimeRange(990, 1200)), v.groups["3.1"])
        assertEquals(listOf(TimeRange(600, 750), TimeRange(1290, 1440)), v.groups["4.2"])
    }

    @Test
    fun powerOnLineMeansNoOutages() {
        val v = LoeScheduleParser.parse(document.withLine11("Група 1.1. Електроенергія є."))!!

        assertEquals(emptyList(), v.groups["1.1"])
    }

    @Test
    fun blankMeansNotPublished() {
        assertNull(LoeScheduleParser.parse(""))
        assertNull(LoeScheduleParser.parse("  "))
    }

    @Test
    fun rejectsUnknownLine() {
        val unknown = "Група 1.1. Відключення за ГАВ."

        assertRejected(document.withLine11(unknown), unknown)
    }

    @Test
    fun rejectsMissingGroup() = assertRejected(document.replaceLine(line62, ""), "6.2")

    @Test
    fun rejectsDuplicateGroup() = assertRejected(document.replaceLine(line32, line31), "3.1")

    @Test
    fun rejectsUnknownGroup() = assertRejected(document.withLine11("Група 7.1. Електроенергія є."), "7.1")

    @Test
    fun rejectsOverlap() {
        val overlapping = "Група 3.1. Електроенергії немає з 06:00 до 09:30, з 09:00 до 10:00."

        assertRejected(document.replaceLine(line31, "<p>$overlapping</p>"), overlapping)
    }

    @Test
    fun rejectsDescendingRanges() =
        assertRejected(document.withLine11("Група 1.1. Електроенергії немає з 16:30 до 20:00, з 06:00 до 09:30."))

    @Test
    fun rejectsEmptyAndReversedRanges() {
        for (range in listOf("з 10:00 до 10:00", "з 00:00 до 00:00", "з 12:00 до 10:00")) {
            assertRejected(document.withLine11("Група 1.1. Електроенергії немає $range."), range)
        }
    }

    @Test
    fun rejectsInvalidTimes() {
        for (range in listOf("з 25:00 до 26:00", "з 09:60 до 10:00", "з 09:00 до 24:30")) {
            assertRejected(document.withLine11("Група 1.1. Електроенергії немає $range."), range)
        }
    }

    @Test
    fun rejectsMidnightAsStart() = assertRejected(document.withLine11("Група 1.1. Електроенергії немає з 24:00 до 24:00."), "24:00")

    @Test
    fun rejectsMissingHeader() = assertRejected(document.replaceLine(publishedLine, ""), "Група 1.1.")

    @Test
    fun rejectsHeadersInWrongOrder() {
        val dateLine = "<p><b>Графік погодинних відключень на 16.12.2026</b></p>"

        assertRejected(document.replaceLine(dateLine, "").replaceLine(publishedLine, "$publishedLine\n$dateLine"))
    }

    @Test
    fun rejectsCalendarDatesThatDoNotExist() {
        assertRejected(document.replaceLine("на 16.12.2026", "на 31.02.2026"), "31.02.2026")
        assertRejected(document.replaceLine("станом на 21:32 15.12.2026", "станом на 24:00 15.12.2026"), "24:00 15.12.2026")
    }

    @Test
    fun rejectsDatesOutsideTwoDaysAfterPublication() {
        assertRejected(document.replaceLine("на 16.12.2026", "на 14.12.2026"), "14.12.2026")
        assertRejected(document.replaceLine("на 16.12.2026", "на 18.12.2026"), "18.12.2026")
        assertRejected(document.replaceLine("на 16.12.2026", "на 16.12.2027"), "16.12.2027")
    }

    @Test
    fun acceptsDatesFromPublicationDayToTwoDaysLater() {
        // The document was published on 15.12.2026.
        for (day in 15..17) {
            val v = LoeScheduleParser.parse(document.replaceLine("на 16.12.2026", "на $day.12.2026"))!!

            assertEquals(LocalDate(2026, 12, day), v.date)
        }
    }

    @Test
    fun rejectsExtraLine() = assertRejected(document.replace("</div>", "<p>Увага!</p></div>"), "Увага!")

    @Test
    fun rejectsTagsOtherThanBoldInsideParagraphs() = assertRejected(document.withLine11("Група 1.1. <i>Електроенергія є.</i>"), "<i>")

    @Test
    fun ignoresMarkupBetweenParagraphs() {
        val withStrayTags = document.replaceLine(publishedLine, "$publishedLine</br><br/>\n<br>")

        assertEquals(LoeScheduleParser.parse(document), LoeScheduleParser.parse(withStrayTags))
    }

    @Test
    fun rejectsContentOutsideParagraphs() {
        assertRejected(document.replace("</div>", "Увага!</div>"), "Увага!")
        assertRejected(document.replaceLine(publishedLine, "$publishedLine</br>Увага!"), "Увага!")
    }

    @Test
    fun parsesWholeArchive() {
        val archive = Json.decodeFromString<List<String>>(resource("archive-texts.json"))

        val rejected =
            archive.filter {
                try {
                    assertEquals(
                        LoeScheduleParser.GROUPS,
                        LoeScheduleParser
                            .parse(it)!!
                            .groups.keys
                            .sorted(),
                    )
                    false
                } catch (_: ScheduleParseException) {
                    true
                }
            }

        // The 12.08.2024 entry is a placeholder with zero-length ranges; it is the only one outside the format.
        assertEquals(1, rejected.size)
        assertTrue("на 12.08.2024" in rejected.single())
    }

    @Test
    fun rejectsAMalformedDocumentInTime() {
        for (fragment in listOf("<p>", "<")) {
            assertFailsWith<ScheduleParseException>(fragment) { readMalformed(fragment, read = LoeScheduleParser::parse) }
        }
    }
}
