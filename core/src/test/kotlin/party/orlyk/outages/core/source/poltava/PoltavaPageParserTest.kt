package party.orlyk.outages.core.source.poltava

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.minuteOfDay
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The operator's answer for 1 December 2026, without its style sheet, its script and the second table for phones. */
internal val FIRST_OF_DECEMBER: String =
    checkNotNull(PoltavaPageParserTest::class.java.getResource("/poltava/2026-12-01.html")).readText()

/** The operator's answer for a day without outages, as it was for 1 August 2026. */
internal fun withoutOutages(day: String): String =
    """
<div class="gpvinfodetail"> На <b style="color: red;">$day року</b> застосування графіка погодинного відключення електроенергії у Полтавській області не прогнозується.<div style="text-align: end;font-size: 10px;">Оновлено: 31 липня 2026 20:05</div></div>"""

class PoltavaPageParserTest {
    private val date = LocalDate(2026, 12, 1)

    private fun parse(
        answer: String,
        day: LocalDate = date,
    ) = PoltavaPageParser.parse(PoltavaSource.INFO, day, answer)

    private fun failure(answer: String): String = assertFailsWith<ScheduleParseException> { parse(answer) }.message.orEmpty()

    private fun hours(vararg spans: Pair<String, String>) =
        spans.map { (from, to) -> TimeRange(minuteOfDay(from, "test"), minuteOfDay(to, "test")) }

    @Test
    fun aRealAnswer() {
        val version = assertNotNull(parse(FIRST_OF_DECEMBER))

        assertEquals("poltava", version.sourceId)
        assertEquals(date, version.date)
        assertEquals(LocalDateTime(2026, 12, 1, 22, 8), version.publishedAt)
        assertEquals(PoltavaSource.INFO.groups, version.groups.keys.toList())
        assertEquals(
            hours("00:00" to "02:00", "07:00" to "09:30", "13:00" to "16:30", "19:00" to "21:00"),
            version.groups["1.1"],
        )
        assertEquals(
            hours("02:00" to "02:30", "09:30" to "10:00", "16:30" to "17:00", "21:00" to "21:30"),
            version.possible?.get("1.1"),
        )
    }

    /** The outages are the periods that the operator itself lists under the table. */
    @Test
    fun outagesAreThePeriodsUnderTheTable() {
        val listed =
            Regex("<li><b>([\\d.]+)</b> — (.*?)</li>").findAll(FIRST_OF_DECEMBER).associate { line ->
                val spans = Regex("(\\d\\d:\\d\\d)–(\\d\\d:\\d\\d)").findAll(line.groupValues[2])
                line.groupValues[1] to hours(*spans.map { it.groupValues[1] to it.groupValues[2] }.toList().toTypedArray())
            }

        assertEquals(12, listed.size)
        assertEquals(listed, parse(FIRST_OF_DECEMBER)?.groups)
    }

    /** The outage before it was on the day before. */
    @Test
    fun switchingAtMidnightIsAPossibleOutage() {
        val version = assertNotNull(parse(FIRST_OF_DECEMBER))

        assertEquals(hours("00:00" to "00:30"), version.possible?.get("6.1")?.take(1))
        assertTrue(
            version.groups
                .getValue("6.1")
                .first()
                .start > 30,
        )
    }

    /** On the current day the cells that are over have one more class, and the current one has a line in it. */
    @Test
    fun theMarksOfTheCurrentTimeDoNotMatter() {
        val marked =
            FIRST_OF_DECEMBER
                .replace(Regex("(gpv-c gpv-s\\d)( gpv-h)?(\" title=\"[\\d.]+: 0\\d:)"), "$1$2 gpv-past$3")
                .replace(Regex("(title=\"[\\d.]+: 10:00[^>]*>)"), "$1<span class=\"gpv-line\" style=\"left:73%\"></span>")

        assertEquals(parse(FIRST_OF_DECEMBER), parse(marked))
        assertTrue("gpv-past" in marked && "gpv-line" in marked)
    }

    /** A phone in Arabic formats numbers with other digits. */
    @Test
    fun theLanguageOfThePhoneDoesNotMatter() {
        val expected = parse(FIRST_OF_DECEMBER)
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ar-EG"))
        try {
            assertEquals(expected, parse(FIRST_OF_DECEMBER))
        } finally {
            Locale.setDefault(locale)
        }
    }

    @Test
    fun aDayWithoutOutages() {
        val version = assertNotNull(parse(withoutOutages("1 серпня 2026"), LocalDate(2026, 8, 1)))

        val none = PoltavaSource.INFO.groups.associateWith { emptyList<TimeRange>() }
        assertEquals(LocalDateTime(2026, 7, 31, 20, 5), version.publishedAt)
        assertEquals(none, version.groups)
        assertEquals(none, version.possible)
    }

    @Test
    fun aDayThatIsNotPublishedYet() {
        assertNull(parse(""))
        assertNull(parse("\n"))
    }

    @Test
    fun anotherDayIsRejected() {
        assertEquals(
            "2026-12-01: the answer is of 2 грудня 2026",
            failure(FIRST_OF_DECEMBER.replace("1 грудня 2026 року", "2 грудня 2026 року")),
        )
        assertEquals(
            "no such day: \"31 листопада 2026\"",
            failure(FIRST_OF_DECEMBER.replace("1 грудня 2026 року", "31 листопада 2026 року")),
        )
        assertEquals("no such day: \"1 груднь 2026\"", failure(FIRST_OF_DECEMBER.replace("1 грудня 2026 року", "1 груднь 2026 року")))
        assertEquals("2026-12-01: no day in \"<html>Error</html>\"", failure("<html>Error</html>"))
    }

    @Test
    fun anUnknownTimeOfTheUpdateIsRejected() {
        assertEquals("2026-12-01: no time of an update", failure(FIRST_OF_DECEMBER.replace("Оновлено:", "Змінено:")))
        assertEquals("no such time: \"25:08\"", failure(FIRST_OF_DECEMBER.replace("2026 22:08", "2026 25:08")))
    }

    @Test
    fun aDayWithNeitherTableNorSentenceIsRejected() {
        val message = failure(withoutOutages("1 грудня 2026").replace("не прогнозується", "буде опубліковано пізніше"))

        assertTrue(message.startsWith("2026-12-01: neither a table nor a day without outages"), message)
    }

    @Test
    fun otherGroupsAreRejected() {
        assertTrue("unexpected groups: 7.1, 1.2" in failure(FIRST_OF_DECEMBER.replace(">1.1</td>", ">7.1</td>")))
        val row = FIRST_OF_DECEMBER.substringAfter("<tbody>").substringBefore("</tr>") + "</tr>"
        assertTrue("unexpected groups: 1.2, 2.1" in failure(FIRST_OF_DECEMBER.replace(row, "")))
    }

    @Test
    fun unknownCellsAreRejected() {
        val cell = "title=\"1.1: 02:00–02:30 — Час, необхідний для перемикань. Електроенергії може не бути\""
        assertTrue(cell in FIRST_OF_DECEMBER)

        assertEquals(
            "2026-12-01: unknown cell of 1.1: 02:00–02:30: 3, \"1.1: 02:00–02:30 — Резерв\"",
            failure(FIRST_OF_DECEMBER.replace(cell, "title=\"1.1: 02:00–02:30 — Резерв\"")),
        )
        assertTrue("unknown cell of 1.1: 02:00–02:30" in failure(FIRST_OF_DECEMBER.replace(cell, cell.replace("02:30", "03:00"))))
        assertEquals("2026-12-01: group 1.1: 47 cells for 48 half-hours", failure(FIRST_OF_DECEMBER.replace(cell, "")))
    }

    /** The colour and the words of a cell have to say the same. */
    @Test
    fun aColourWithOtherWordsIsRejected() {
        val first = "gpv-s2 gpv-h\" title=\"1.1: 00:00"
        assertTrue(first in FIRST_OF_DECEMBER)

        assertTrue("unknown cell of 1.1: 00:00–00:30: 1" in failure(FIRST_OF_DECEMBER.replace(first, first.replace("s2", "s1"))))
    }
}
