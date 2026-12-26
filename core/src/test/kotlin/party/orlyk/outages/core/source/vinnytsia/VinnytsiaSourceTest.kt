package party.orlyk.outages.core.source.vinnytsia

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val FILE_URL = "http://files.test/vinnytsia.json"

class VinnytsiaSourceTest {
    private val readAt = Instant.parse("2026-12-26T13:45:11Z")
    private val clock =
        object : Clock {
            var time = readAt + 30.seconds

            override fun now() = time
        }
    private val requested = mutableListOf<Pair<String, String?>>()
    private var body = ""
    private var status = HttpStatusCode.OK

    private val engine =
        MockEngine { request ->
            requested += request.url.toString() to request.headers[HttpHeaders.UserAgent]
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }

    private val source = VinnytsiaSource(HttpClient(engine), "outages-server/test", clock, FILE_URL)

    /** A day of all groups: power on, but for the groups in [changed]. */
    private fun day(vararg changed: Pair<String, String>): String =
        SIX_QUEUES.joinToString(prefix = "{", postfix = "}") { group -> "\"$group\": ${changed.toMap()[group] ?: "[]"}" }

    private fun file(
        vararg days: Pair<String, String>,
        readAt: String = this.readAt.toString(),
    ): String = """{"readAt": "$readAt", "days": {${days.joinToString { (date, day) -> "\"$date\": $day" }}}}"""

    private fun fetch(text: String): CurrentResult {
        body = text
        return runBlocking { source.fetchCurrent() }
    }

    private fun versions(text: String): List<ScheduleVersion> {
        val current = fetch(text)
        assertEquals(emptyList(), current.parseFailures.map { it.message })
        return current.versions
    }

    private fun hours(ranges: String): List<TimeRange> =
        versions(file("2026-12-26" to day("3.1" to ranges))).single().groups.getValue("3.1")

    private fun assertRejected(
        reason: String,
        text: String,
    ) {
        val current = fetch(text)
        assertEquals(emptyList(), current.versions, reason)
        assertContains(
            current.parseFailures
                .single()
                .message
                .orEmpty(),
            reason,
        )
    }

    @Test
    fun info() {
        assertEquals(
            SourceInfo("vinnytsia", "Вінницяобленерго", "Вінницька область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            source.info,
        )
    }

    @Test
    fun publishedDays() {
        val today = day("3.1" to """["18:00-20:00"]""", "3.2" to """["18:00-20:00"]""")
        val tomorrow = day("1.1" to """["07:00-09:30", "22:00-24:00"]""")

        val versions = versions(file("2026-12-26" to today, "2026-12-27" to tomorrow))

        val none = SIX_QUEUES.associateWith { emptyList<TimeRange>() }
        val publishedAt = LocalDateTime(2026, 12, 26, 15, 45, 11)
        val evening = listOf(TimeRange(1080, 1200))
        assertEquals(
            listOf(
                ScheduleVersion("vinnytsia", LocalDate(2026, 12, 26), publishedAt, none + mapOf("3.1" to evening, "3.2" to evening)),
                ScheduleVersion(
                    "vinnytsia",
                    LocalDate(2026, 12, 27),
                    publishedAt,
                    none + mapOf("1.1" to listOf(TimeRange(420, 570), TimeRange(1320, 1440))),
                ),
            ),
            versions,
        )
        assertEquals(listOf<Pair<String, String?>>(FILE_URL to "outages-server/test"), requested)
    }

    @Test
    fun aDayThatIsNotInTheFileIsNotPublished() {
        assertEquals(emptyList(), versions(file()))
        assertEquals(listOf(LocalDate(2026, 12, 27)), versions(file("2026-12-27" to day())).map { it.date })
    }

    @Test
    fun hoursThatTouchAreOneOutage() {
        assertEquals(listOf(TimeRange(1080, 1200)), hours("""["18:00-19:00", "19:00-20:00"]"""))
    }

    @Test
    fun otherKeysAreIgnored() {
        assertEquals(emptyList(), versions("""{"version": 2, "readAt": "$readAt", "days": {}}"""))
    }

    @Test
    fun aDayWithoutExactlyTheGroupsIsRejected() {
        val day = day()

        assertRejected("2026-12-26: unexpected groups", file("2026-12-26" to day.replace("\"4.2\": [], ", "")))
        assertRejected("2026-12-26: unexpected groups", file("2026-12-26" to day.replace("\"4.2\"", "\"7.1\"")))
        assertRejected("2026-12-26: unexpected groups", file("2026-12-26" to "{}"))
    }

    @Test
    fun aBadDayRejectsTheWholeFile() {
        assertRejected("2026-12-27", file("2026-12-26" to day(), "2026-12-27" to "{}"))
    }

    @Test
    fun badHoursAreRejected() {
        fun file(ranges: String) = file("2026-12-26" to day("3.1" to ranges))

        assertRejected("2026-12-26, group 3.1: not a range: \"18-20\"", file("""["18-20"]"""))
        assertRejected("2026-12-26, group 3.1", file("""["20:00-18:00"]"""))
        assertRejected("2026-12-26, group 3.1", file("""["18:00-25:00"]"""))
        assertRejected("2026-12-26, group 3.1", file("""["18:00-20:00", "19:00-21:00"]"""))
    }

    @Test
    fun otherFormsAreRejected() {
        assertRejected("unexpected file", "<html></html>")
        assertRejected("unexpected file", "[]")
        assertRejected("unexpected file", """{"readAt": "$readAt"}""")
        assertRejected("unexpected file", file("26.12.2026" to day()))
        assertRejected("unexpected file", file("2026-12-26" to day("3.1" to "null")))
        assertRejected("unexpected file", file(readAt = "15:45"))
    }

    @Test
    fun onlyTodayAndTheNextTwoDaysAreAccepted() {
        assertEquals(1, versions(file("2026-12-28" to day())).size)
        assertRejected("2026-12-25: not a day", file("2026-12-25" to day()))
        assertRejected("2026-12-29: not a day", file("2026-12-29" to day()))
    }

    @Test
    fun todayIsTheDayOfTheReadingInKyiv() {
        clock.time = Instant.parse("2026-12-26T22:05:00Z")

        assertEquals(1, versions(file("2026-12-27" to day(), readAt = "2026-12-26T22:01:00Z")).size)
        assertRejected("2026-12-26: not a day", file("2026-12-26" to day(), readAt = "2026-12-26T22:01:00Z"))
    }

    @Test
    fun anOldFileIsAFetchFailure() {
        val text = file("2026-12-26" to day())

        clock.time = readAt + 20.minutes
        assertEquals(1, versions(text).size)
        clock.time = readAt + 20.minutes + 1.seconds
        assertContains(assertFailsWith<SourceFetchException> { fetch(text) }.message.orEmpty(), "2026-12-26T13:45:11Z")
    }

    @Test
    fun aFileFromTheFutureIsAFetchFailure() {
        val text = file("2026-12-26" to day())

        clock.time = readAt - 5.minutes
        assertEquals(1, versions(text).size)
        clock.time = readAt - 5.minutes - 1.seconds
        assertFailsWith<SourceFetchException> { fetch(text) }
    }

    @Test
    fun aMissingFileIsAFetchFailure() {
        status = HttpStatusCode.NotFound

        assertFailsWith<SourceFetchException> { fetch("") }
    }
}
