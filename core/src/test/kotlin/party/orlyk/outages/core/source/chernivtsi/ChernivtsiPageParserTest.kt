package party.orlyk.outages.core.source.chernivtsi

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ScheduleParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChernivtsiPageParserTest {
    /** The page of 25 December: no schedule since the 23rd, whose table it still has, hidden. */
    private val quietPage = testPage()

    /** The page on the evening of 21 December with the schedule for the 22nd. */
    private val page = testPage(opened = "21.12.2026 о 21:27", date = "22.12.2026", hidden = false, rows = SCHEDULE_OF_22_DECEMBER)

    private fun parse(page: String): ScheduleVersion? = ChernivtsiPageParser.parse(ChernivtsiSource.INFO, page)

    private fun assertRejected(
        page: String,
        expectedInMessage: String,
    ) {
        val failure = assertFailsWith<ScheduleParseException>("accepted, expected: $expectedInMessage") { parse(page) }
        assertTrue(expectedInMessage in failure.message.orEmpty(), "message was: ${failure.message}")
    }

    /** The hours are those that the operator's channel gave for the day, which lists when there is power. */
    @Test
    fun aDayWithOutages() {
        val expected =
            mapOf(
                "1" to listOf(TimeRange(840, 990)),
                "2" to listOf(TimeRange(600, 750)),
                "3" to listOf(TimeRange(720, 870)),
                "4" to listOf(TimeRange(480, 630)),
                "5" to listOf(TimeRange(960, 1110)),
                "6" to listOf(TimeRange(600, 750)),
                "7" to emptyList(),
                "8" to listOf(TimeRange(960, 1110)),
                "9" to listOf(TimeRange(1080, 1230)),
                "10" to listOf(TimeRange(480, 630), TimeRange(1080, 1230)),
                "11" to listOf(TimeRange(720, 870)),
                "12" to listOf(TimeRange(840, 990)),
            )

        assertEquals(
            ScheduleVersion("chernivtsi", LocalDate(2026, 12, 22), LocalDateTime(2026, 12, 21, 21, 27), expected),
            parse(page),
        )
    }

    @Test
    fun outagesAtBothEndsOfTheDay() {
        val row = "в".repeat(5) + "м" + "з".repeat(37) + "в".repeat(5)
        val page = testPage("18.12.2026 о 21:55", "19.12.2026", hidden = false, rows = mapOf("8" to row))

        assertEquals(listOf(TimeRange(0, 180), TimeRange(1290, 1440)), parse(page)?.groups?.get("8"))
    }

    @Test
    fun anOldTableIsNoSchedule() {
        assertNull(parse(quietPage))
        assertNull(parse(testPage(opened = "23.12.2026 о 00:03", date = "22.12.2026", hidden = false, rows = SCHEDULE_OF_22_DECEMBER)))
    }

    /** The site hides the table of a day without outages. */
    @Test
    fun aHiddenTableIsADayWithoutOutages() {
        val version = assertNotNull(parse(testPage(opened = "23.12.2026 о 10:31")))

        assertEquals(LocalDate(2026, 12, 23), version.date)
        assertEquals(ChernivtsiSource.INFO.groups.associateWith { emptyList() }, version.groups)
    }

    @Test
    fun aHiddenTableWithOutagesIsRejected() {
        assertRejected(testPage("22.12.2026 о 07:00", "22.12.2026", hidden = true, rows = SCHEDULE_OF_22_DECEMBER), "hides")
        assertNull(parse(testPage("25.12.2026 о 14:01", "22.12.2026", hidden = true, rows = SCHEDULE_OF_22_DECEMBER)))
    }

    /** With this element the site hides only the link to today, which has no outages; the table is tomorrow's. */
    @Test
    fun aTableForTomorrowAfterADayWithoutOutages() {
        val afterQuietDay = page.replacing("<div id=\"gsv_t\"", "<div id=\"gsv_24h_v2\"></div><div id=\"gsv_t\"")

        assertEquals(parse(page), parse(afterQuietDay))
    }

    @Test
    fun aPageWithoutTheTableIsRejected() {
        assertRejected("<html>Just a moment...</html>", "opened")
        assertRejected(page.replacing("<div id=\"gsv\" ", "<div id=\"table\" "), "no schedule table")
        assertRejected(page.replacing("Сторінку відкрито", "Відкрито"), "opened")
    }

    @Test
    fun anotherDateOrGroupIsRejected() {
        assertRejected(page.replacing("<p>22.12.2026", "<p>22 грудня"), "not a date")
        assertRejected(page.substringBefore("<ul>") + "<ul></ul>", "not a date")
        assertRejected(page.replacing("Група<b>2</b>", "Група<b>1.2</b>"), "groups")
        assertRejected(page.replacing("<li id=\"grp12\" data-id=\"12\">Група<b>12</b></li>", ""), "groups")
    }

    @Test
    fun otherHoursAreRejected() {
        assertRejected(page.replacing("<u><b>03<em>:00</em></b><u>03<em>:30</em></u></u>", ""), "half-hours")
    }

    @Test
    fun anUnknownRowOrCellIsRejected() {
        assertRejected(page.replacing("<div id=\"inf12\" data-id=\"12\">", "<div id=\"inf13\" data-id=\"13\">"), "group 12")
        assertRejected(page.replacing("<div id=\"inf12\"", "<div id=\"row12\""), "11 rows")
        assertRejected(page.replacing(POWER.repeat(48), POWER.repeat(47)), "group 7: 47 cells")
        assertRejected(page.replacing(POWER.repeat(48), POWER.repeat(47) + "<u>в</u>"), "group 7: unknown cell \"<u>в</u>\"")
        assertRejected(page.replacing(POWER.repeat(48), POWER.repeat(47) + "<i>мв</i>"), "group 7: unknown cell \"<i>мв</i>\"")
    }

    private fun String.replacing(
        old: String,
        new: String,
    ): String {
        check(old in this) { "\"$old\" is not in the page" }
        return replace(old, new)
    }
}
