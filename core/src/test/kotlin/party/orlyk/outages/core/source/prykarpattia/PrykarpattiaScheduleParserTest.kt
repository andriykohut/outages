package party.orlyk.outages.core.source.prykarpattia

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PrykarpattiaScheduleParserTest {
    private val today = "17.12.2026"
    private val tomorrow = "18.12.2026"

    private fun range(
        from: String,
        to: String,
        status: Int = 1,
    ) = """{"shutdownHours":"$from-$to","from":"$from","to":"$to","status":$status}"""

    private fun day(
        group: String,
        date: String = today,
        ranges: String = "",
        approved: String? = "17.12.2026 09:39",
        queues: String = """{"$group":[$ranges]}""",
    ) = """{"eventDate":"$date","queues":$queues,"createdAt":"16.12.2026 21:20","scheduleApprovedSince":${approved?.let { "\"$it\"" }}}"""

    /** The answers for all groups: [changed] for the groups it names, and today without outages for the others. */
    private fun answers(vararg changed: Pair<String, String>): Map<String, JsonArray> {
        val days = SIX_QUEUES.associateWith { day(it) } + changed
        return days.mapValues { Json.parseToJsonElement("[${it.value}]").jsonArray }
    }

    private fun parse(vararg changed: Pair<String, String>): List<ScheduleVersion> =
        PrykarpattiaScheduleParser.parse(PrykarpattiaSource.INFO, answers(*changed))

    private fun assertRejected(
        days: String,
        expectedInMessage: String,
    ) {
        val failure = assertFailsWith<ScheduleParseException>("$days was accepted") { parse("2.1" to days) }
        assertTrue(expectedInMessage in failure.message.orEmpty(), "message was: ${failure.message}")
    }

    @Test
    fun hoursOfADay() {
        val ranges = listOf(range("10:00", "12:00"), range("14:30", "18:00"), range("22:00", "00:00")).joinToString()

        val version = parse("2.1" to day("2.1", ranges = ranges)).single()

        assertEquals("prykarpattia", version.sourceId)
        assertEquals(LocalDate(2026, 12, 17), version.date)
        assertEquals(LocalDateTime(2026, 12, 17, 9, 39), version.publishedAt)
        assertEquals(SIX_QUEUES, version.groups.keys.toList())
        assertEquals(listOf(TimeRange(600, 720), TimeRange(870, 1080), TimeRange(1320, 1440)), version.groups["2.1"])
        assertEquals(emptyList(), version.groups["1.1"])
    }

    @Test
    fun everyDateHasItsOwnPublicationTime() {
        val both = SIX_QUEUES.map { it to "${day(it, tomorrow, approved = null)},${day(it)}" }

        val versions = parse(*both.toTypedArray())

        assertEquals(
            listOf(
                LocalDate(2026, 12, 17) to LocalDateTime(2026, 12, 17, 9, 39),
                // Without an approval time the time of creation counts.
                LocalDate(2026, 12, 18) to LocalDateTime(2026, 12, 16, 21, 20),
            ),
            versions.map { it.date to it.publishedAt },
        )
    }

    @Test
    fun aScheduleThatChangesWhileItIsReadHasTheLatestTime() {
        val version = parse("6.2" to day("6.2", ranges = range("10:00", "12:00"), approved = "17.12.2026 11:05")).single()

        assertEquals(LocalDateTime(2026, 12, 17, 11, 5), version.publishedAt)
        assertEquals(12, version.groups.size)
    }

    @Test
    fun aGroupWithoutADateIsLeftOutOfThatDate() {
        val both = (SIX_QUEUES - "3.2").map { it to "${day(it)},${day(it, tomorrow)}" }

        val versions = parse(*both.toTypedArray())

        assertEquals(SIX_QUEUES, versions[0].groups.keys.toList())
        assertEquals(SIX_QUEUES - "3.2", versions[1].groups.keys.toList())
    }

    @Test
    fun otherDocumentsAreRejected() {
        assertRejected(day("2.2"), "2.1")
        assertRejected(day("2.1", queues = """{"2.1":[],"2.2":[]}"""), "2.1")
        assertRejected(day("2.1", queues = """{}"""), "2.1")
        assertRejected(day("2.1", ranges = range("10:00", "12:00", status = 2)), "status 2")
        assertRejected(day("2.1", date = "2026-12-17"), "2026-12-17")
        assertRejected(day("2.1", date = "31.11.2026"), "31.11.2026")
        assertRejected(day("2.1", approved = "09:39"), "09:39")
        assertRejected(day("2.1", ranges = range("10", "12:00")), "2.1")
        assertRejected(day("2.1", ranges = range("12:00", "10:00")), "2.1")
        assertRejected("${day("2.1")},${day("2.1")}", "17.12.2026")
        assertRejected("""{"message":"moved"}""", "2.1")
    }
}
