package party.orlyk.outages.core.source

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.TimeRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SourceTextTest {
    private fun assertRejected(vararg spans: Pair<String, String>) {
        val failure = assertFailsWith<ScheduleParseException>("${spans.toList()} was accepted") { outageHours(spans.toList(), "group 1.1") }
        assertTrue("group 1.1" in failure.message.orEmpty(), "message was: ${failure.message}")
    }

    @Test
    fun sixQueuesOfTwo() {
        assertEquals(
            listOf("1.1", "1.2", "2.1", "2.2", "3.1", "3.2", "4.1", "4.2", "5.1", "5.2", "6.1", "6.2"),
            SIX_QUEUES,
        )
    }

    @Test
    fun linesJoinTextThatTagsSplitAndDropWhatIsNotText() {
        assertEquals(
            listOf("1.1 08:00 - 10:00", "1.2"),
            htmlLines("<p>1.1 0<span>8:00</span>&nbsp;- 10:00</p><!-- <p>x</p> --><p>&nbsp;</p>1.2<br>"),
        )
    }

    @Test
    fun blockTagsAndLineBreaksEndALine() {
        assertEquals(
            listOf("a", "b", "c", "d", "e", "f", "g", "h"),
            htmlLines("<div>a</div><ul><li>b</li></ul><tr><td>c</td><td>d</td></tr><h2>e</h2>f<br/>g<BR />h"),
        )
    }

    @Test
    fun lineBreaksInTheMarkupAreSpaces() {
        assertEquals(listOf("a b", "c"), htmlLines("<p>a\n  b</p>\n<p>\u00a0c\t</p>"))
    }

    @Test
    fun datesWithDots() {
        assertEquals(LocalDate(2026, 12, 4), dottedDate("04.12.2026"))
        assertEquals(LocalDateTime(2026, 12, 4, 9, 30), dottedDateTime("04.12.2026 09:30"))
        for (text in listOf("31.11.2026", "2026-12-04", "4.12.2026", "04.12.2026 09:30", "")) {
            assertFailsWith<ScheduleParseException>(text) { dottedDate(text) }
        }
        for (text in listOf("04.12.2026 24:00", "04.12.2026", "09:30", "04.12.2026 09:30:00")) {
            assertFailsWith<ScheduleParseException>(text) { dottedDateTime(text) }
        }
    }

    @Test
    fun aDayWithoutAYearIsTheOneNearItsPublication() {
        fun near(
            text: String,
            published: LocalDate,
        ) = checkNotNull(DAY.find(text)).dayNear(published)

        assertEquals(LocalDate(2026, 12, 24), near("на 24 грудня", LocalDate(2026, 12, 24)))
        assertEquals(LocalDate(2026, 12, 24), near("на 24 Грудня", LocalDate(2026, 12, 22)))
        assertEquals(LocalDate(2027, 1, 1), near("на 1 січня", LocalDate(2026, 12, 31)))
        assertEquals(null, near("на 24 грудня", LocalDate(2026, 12, 21)))
        assertEquals(null, near("на 24 грудня", LocalDate(2026, 12, 25)))
    }

    @Test
    fun midnightIsTheEndOfTheDayHoweverItIsWritten() {
        for (end in listOf("24:00", "00:00", "23:59")) {
            assertEquals(listOf(TimeRange(1320, 1440)), outageHours(listOf("22:00" to end), "x"), end)
        }
    }

    @Test
    fun rangesThatTouchAreKeptAsGiven() {
        assertEquals(
            listOf(TimeRange(480, 600), TimeRange(600, 660)),
            outageHours(listOf("8:00" to "10:00", "10:00" to "11:00"), "x"),
        )
    }

    @Test
    fun rejectsHoursThatMakeNoSense() {
        assertRejected("00:00" to "00:00")
        assertRejected("10:00" to "10:00")
        assertRejected("12:00" to "10:00")
        assertRejected("25:00" to "26:00")
        assertRejected("10:60" to "11:00")
        assertRejected("24:00" to "24:00")
        assertRejected("10" to "12:00")
        assertRejected("10:00" to "12:00", "11:00" to "13:00")
        assertRejected("14:00" to "16:00", "10:00" to "12:00")
    }

    @Test
    fun findsWhatIsBetweenAStartAndTheFirstEndAfterIt() {
        assertEquals(listOf("a", "", "<p>b\n"), "x<p>a</p></p><p></p>y<p><p>b\n</p>".between("<p>", "</p>"))
        assertEquals(listOf("a"), "<p>a</p><p>b".between("<p>", "</p>"))
        assertEquals(emptyList(), "</p>a<p>".between("<p>", "</p>"))
        assertEquals(emptyList(), "".between("<p>", "</p>"))
    }

    @Test
    fun removesAStartWithItsEndAndWhatIsBetweenThem() {
        assertEquals("x</p>y", "x<p>a</p></p><p></p>y<p><p>b\n</p>".without("<p>", "</p>"))
        assertEquals("x<p>b", "<p>a</p>x<p>b".without("<p>", "</p>"))
        assertEquals("</p>a<p>", "</p>a<p>".without("<p>", "</p>"))
        assertEquals("", "".without("<p>", "</p>"))
    }

    @Test
    fun readsMalformedMarkupInTime() {
        for (fragment in listOf("<", "<!--", "<br", "</p ")) {
            assertEquals(1, readMalformed(fragment, read = ::htmlLines).size, fragment)
        }
    }
}
