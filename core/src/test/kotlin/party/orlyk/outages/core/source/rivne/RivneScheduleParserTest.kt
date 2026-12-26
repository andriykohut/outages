package party.orlyk.outages.core.source.rivne

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.readMalformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RivneScheduleParserTest {
    /** The page of 26 November: hours for that day, and the 27th still waiting for its schedule. */
    private val page = page("2026-11-26")

    private fun page(date: String): String =
        checkNotNull(javaClass.getResourceAsStream("/rivne/$date.html")) { "missing test resource $date" }
            .use { it.readBytes().toString(Charsets.UTF_8) }

    private fun parse(page: String): List<ScheduleVersion> {
        val result = RivneScheduleParser.parse(RivneSource.INFO, page)
        assertEquals(emptyList(), result.parseFailures)
        return result.versions
    }

    private fun String.replacing(
        old: String,
        new: String,
    ): String {
        check(old in this) { "\"$old\" is not in the page" }
        return replace(old, new)
    }

    private fun assertRejected(
        page: String,
        expectedInMessage: String,
    ) {
        val failure = assertFailsWith<ScheduleParseException>("accepted, expected: $expectedInMessage") { parse(page) }
        assertTrue(expectedInMessage in failure.message.orEmpty(), "message was: ${failure.message}")
    }

    /** Asserts that of the page's two days only the one of [remaining] November is read. */
    private fun assertDayRejected(
        page: String,
        expectedInMessage: String,
        remaining: Int,
    ) {
        val result = RivneScheduleParser.parse(RivneSource.INFO, page)
        assertEquals(listOf(LocalDate(2026, 11, remaining)), result.versions.map { it.date })
        val message = result.parseFailures.single().message
        assertTrue(expectedInMessage in message.orEmpty(), "message was: $message")
    }

    @Test
    fun aDayWithHoursAndADayThatWaits() {
        val (today, tomorrow) = parse(page)

        assertEquals("rivne", today.sourceId)
        assertEquals(LocalDate(2026, 11, 26), today.date)
        assertEquals(LocalDateTime(2026, 11, 26, 12, 0), today.publishedAt)
        assertEquals(SIX_QUEUES, today.groups.keys.toList())
        assertEquals(listOf(TimeRange(660, 840), TimeRange(1200, 1440)), today.groups["1.1"])
        assertEquals(listOf(TimeRange(840, 1020)), today.groups["6.2"])
        assertEquals(ScheduleVersion("rivne", LocalDate(2026, 11, 27), today.publishedAt, emptyMap()), tomorrow)
    }

    @Test
    fun twoDaysWithHours() {
        val versions = parse(page("2026-12-18"))

        assertEquals(listOf(LocalDate(2026, 12, 18), LocalDate(2026, 12, 19)), versions.map { it.date })
        assertTrue(versions.all { it.groups.size == 12 })
        assertEquals(listOf(TimeRange(960, 1200)), versions[1].groups["1.1"])
    }

    @Test
    fun aBlankCellAmongHoursIsNoOutages() {
        val groups = parse(page("2026-11-24"))[0].groups

        assertEquals(listOf(TimeRange(1320, 1440)), groups["1.1"])
        assertEquals(emptyList(), groups["3.1"])
        assertEquals(emptyList(), groups["3.2"])
    }

    @Test
    fun aDayThatWaitsHasNoGroups() {
        val version = parse(page("2026-12-24")).single()

        assertEquals(LocalDate(2026, 12, 24), version.date)
        assertEquals(emptyMap(), version.groups)
        assertEquals(emptySet(), version.emergency)
    }

    @Test
    fun aGroupThatWaitsIsLeftOut() {
        val groups = parse(page.replacing("11:00 - 14:00</p><p style=\"white-space:nowrap\">20:00 - 23:59", "Очікується"))[0].groups

        assertEquals(SIX_QUEUES - "1.1", groups.keys.toList())
    }

    @Test
    fun aDayOfBlankCellsIsRejected() =
        assertDayRejected(page.replace(Regex("""\d\d:\d\d - \d\d:\d\d"""), " "), "26.11.2026", remaining = 27)

    @Test
    fun aDayOfBlankAndWaitingCellsIsRejected() = assertDayRejected(page.replaceFirst("Очікується", ""), "27.11.2026", remaining = 26)

    @Test
    fun aCellWithOtherTextIsRejected() = assertDayRejected(page.replaceFirst("Очікується", "Без змін"), "Без змін", remaining = 26)

    @Test
    fun aCellWithABrokenTagIsNotABlankOne() =
        assertDayRejected(page.replaceFirst(Regex("<td[^>]*><p[^>]*>08:00 - 11:00</p></td>"), "<td </td>"), "<td", remaining = 27)

    @Test
    fun hoursThatMakeNoSenseAreRejected() = assertDayRejected(page.replaceFirst("11:00 - 14:00", "14:00 - 11:00"), "1.1", remaining = 27)

    @Test
    fun otherGroupsAreRejected() = assertRejected(page.replacing(">6.2<", ">7.1<"), "7.1")

    @Test
    fun aRowWithoutACellForEveryGroupIsRejected() =
        assertDayRejected(page.replaceFirst(Regex("<td[^>]*><p[^>]*>Очікується</p></td>"), ""), "27.11.2026", remaining = 26)

    @Test
    fun aDateThatDoesNotExistIsRejected() = assertDayRejected(page.replacing("27.11.2026", "31.11.2026"), "31.11.2026", remaining = 26)

    @Test
    fun aRowWithoutADateIsRejected() = assertDayRejected(page.replacing("27.11.2026", "Завтра"), "Завтра", remaining = 26)

    @Test
    fun aRepeatedDateIsRejected() = assertRejected(page.replacing("27.11.2026", "26.11.2026"), "26.11.2026")

    @Test
    fun aTableWithoutDaysIsRejected() {
        val rows = Regex("""<tr(?:(?!</tr>).)*\d\d\.11\.2026.*?</tr>""", RegexOption.DOT_MATCHES_ALL)

        assertRejected(page.replace(rows, ""), "no days")
    }

    @Test
    fun aPageWithoutOnePublicationTimeIsRejected() {
        assertRejected(page.replacing("Оновлено", "Дані"), "Оновлено")
        assertRejected("$page<br />Оновлено: 26.11.2026 12:30", "Оновлено")
    }

    @Test
    fun aPageWithoutTheTableIsRejected() = assertRejected("<html>Just a moment...</html>", "no schedule table")

    @Test
    fun rejectsAMalformedTableInTime() {
        val start = "<table id=\"fetched-data-container\">"
        for (fragment in listOf("<tr ", "<tr><td", "<td", "<td>")) {
            for (row in listOf("", "<tr>")) {
                assertFailsWith<ScheduleParseException>(row + fragment) {
                    readMalformed(fragment, before = start + row, after = "</tr></table>", read = ::parse)
                }
            }
        }
    }
}
