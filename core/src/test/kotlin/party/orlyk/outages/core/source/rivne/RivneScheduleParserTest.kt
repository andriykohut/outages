package party.orlyk.outages.core.source.rivne

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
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

    private fun parse(page: String): List<ScheduleVersion> = RivneScheduleParser.parse(RivneSource.INFO, page)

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
    fun aDayOfBlankCellsIsRejected() = assertRejected(page.replace(Regex("""\d\d:\d\d - \d\d:\d\d"""), " "), "26.11.2026")

    @Test
    fun aDayOfBlankAndWaitingCellsIsRejected() = assertRejected(page.replaceFirst("Очікується", ""), "27.11.2026")

    @Test
    fun aCellWithOtherTextIsRejected() = assertRejected(page.replaceFirst("Очікується", "Без змін"), "Без змін")

    @Test
    fun hoursThatMakeNoSenseAreRejected() = assertRejected(page.replaceFirst("11:00 - 14:00", "14:00 - 11:00"), "1.1")

    @Test
    fun otherGroupsAreRejected() = assertRejected(page.replacing(">6.2<", ">7.1<"), "7.1")

    @Test
    fun aRowWithoutACellForEveryGroupIsRejected() =
        assertRejected(page.replaceFirst(Regex("<td[^>]*><p[^>]*>Очікується</p></td>"), ""), "27.11.2026")

    @Test
    fun aDateThatDoesNotExistIsRejected() = assertRejected(page.replacing("27.11.2026", "31.11.2026"), "31.11.2026")

    @Test
    fun aRowWithoutADateIsRejected() = assertRejected(page.replacing("27.11.2026", "Завтра"), "Завтра")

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
}
