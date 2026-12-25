package party.orlyk.outages.core.source.ternopil

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TernopilScheduleParserTest {
    private val info = SourceInfo("test", "Оператор", "Область", listOf("6.1", "6.2"), setOf(Capability.SCHEDULE))
    private val quiet = testDay("6.2" to DAY_WITH_POWER)

    private fun days(answer: String): List<TernopilDay>? = TernopilScheduleParser.days(Json.parseToJsonElement(answer).jsonObject)

    /** Parses the days [first] of group 6.1 and [second] of group 6.2. */
    private fun parse(
        first: List<String>,
        second: List<String> = listOf(quiet),
    ): CurrentResult {
        val answers = mapOf("6.1" to first, "6.2" to second).mapValues { (_, days) -> days(testAnswer(*days.toTypedArray())).orEmpty() }
        return TernopilScheduleParser.parse(info, "", answers)
    }

    private fun hours(row: String): List<TimeRange>? {
        val result = parse(listOf(testDay("6.1" to row)))
        assertEquals(emptyList(), result.parseFailures)
        return result.versions.single().groups["6.1"]
    }

    private fun assertRejected(
        day: String,
        expectedInMessage: String,
        second: String = quiet,
    ) {
        val result = parse(listOf(day), listOf(second))
        assertEquals(emptyList(), result.versions, day)
        val message = result.parseFailures.single().message
        assertTrue(expectedInMessage in message.orEmpty(), "message was: $message")
    }

    /** The row of 15 December is `...............?######?.......?#########?.......`. */
    @Test
    fun aRealAnswer() {
        val south = info.copy(groups = listOf("6.1"))

        val result = TernopilScheduleParser.parse(south, "#Пд", mapOf("6.1" to checkNotNull(days(SAVED_ANSWER))))

        assertEquals(emptyList(), result.parseFailures)
        assertEquals(
            listOf(
                LocalDate(2026, 12, 15) to listOf(TimeRange(450, 690), TimeRange(900, 1230)),
                LocalDate(2026, 12, 16) to listOf(TimeRange(330, 660), TimeRange(870, 990)),
            ),
            result.versions.map { it.date to it.groups["6.1"] },
        )
        assertEquals(LocalDateTime(2026, 12, 15, 22, 48, 4), result.versions.first().publishedAt)
    }

    @Test
    fun switchingIsAPartOfTheOutage() {
        assertEquals(listOf(TimeRange(0, 90), TimeRange(1350, 1440)), hours("##?..........................................?##"))
        // Between two outages the operator can have an hour of it.
        assertEquals(listOf(TimeRange(330, 630)), hours("...........?##??####?..........................."))
        assertEquals(emptyList(), hours(DAY_WITH_POWER))
    }

    @Test
    fun aDayThatChangesWhileItIsReadHasTheLatestTime() {
        val early = testDay("6.1" to DAY_WITH_POWER)
        val late = testDay("6.2" to DAY_WITH_POWER, created = "2026-12-15T09:44:10Z")

        val version = parse(listOf(early), listOf(late)).versions.single()

        assertEquals(LocalDateTime(2026, 12, 15, 9, 44, 10), version.publishedAt)
    }

    /** The operator publishes tomorrow while the groups are read, or has given a part of the region other groups. */
    @Test
    fun aDayWithoutAGroupIsRejectedAlone() {
        val tomorrow = testDay("6.2" to DAY_WITH_POWER, date = "2026-12-16T00:00:00Z")
        val today = testDay("6.1" to DAY_WITH_POWER)
        for (first in listOf(listOf(today), listOf(today, testDay("6.1#Пд" to DAY_WITH_POWER, date = "2026-12-16T00:00:00Z")))) {
            val result = parse(first, listOf(tomorrow, quiet))

            assertEquals(listOf(LocalDate(2026, 12, 15)), result.versions.map { it.date })
            assertEquals("2026-12-16, group 6.1: not exactly one table", result.parseFailures.single().message)
        }
    }

    @Test
    fun daysInAnotherFormatAreRejected() {
        val good = testDay("6.1" to DAY_WITH_POWER)
        assertRejected(testDay("6.1" to DAY_WITH_POWER.replaceRange(20, 21, "2")), "unknown state \"2\" at 10:00")
        assertRejected(testDay("6.1" to DAY_WITH_POWER.drop(1)), "unexpected half-hours")
        assertRejected(good.replace("\"23:30\"", "\"24:00\""), "unexpected half-hours")
        assertRejected(good.replace("09:39:05Z", "soon"), "not a time")
        assertRejected("$good,$good", "not exactly one table")
        val evening = "2026-12-15T22:00:00Z"
        assertRejected(testDay("6.1" to DAY_WITH_POWER, date = evening), "not a day", testDay("6.2" to DAY_WITH_POWER, date = evening))
    }

    @Test
    fun answersWithoutDays() {
        assertNull(days(testAnswer(null)))
        assertEquals(emptyList(), days(testAnswer()))
    }

    @Test
    fun otherAnswersAreRejected() {
        for (answer in listOf("{}", """{"hydra:member":{}}""", """{"hydra:member":[{"id":72}]}""", testAnswer("""{"dataJson":[]}"""))) {
            assertFailsWith<ScheduleParseException>(answer) { days(answer) }
        }
    }
}
