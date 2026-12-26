package party.orlyk.outages.core.source.zhytomyr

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

private const val FILE_URL = "http://files.test/zhytomyr.json"

class ZhytomyrSourceTest {
    private val readAt = Instant.parse("2026-12-26T13:45:11Z")
    private val today = LocalDate(2026, 12, 26)
    private val publishedAt = LocalDateTime(2026, 12, 26, 15, 45, 11)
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

    private val source = ZhytomyrSource(HttpClient(engine), "outages-server/test", clock, FILE_URL)

    /** A day of all groups: power on, but for the groups in [changed]. */
    private fun day(vararg changed: Pair<String, String>): String =
        SIX_QUEUES.joinToString(prefix = "{", postfix = "}") { group -> "\"$group\": ${changed.toMap()[group] ?: "[]"}" }

    private fun file(
        vararg days: Pair<String, String>,
        readAt: String = this.readAt.toString(),
        emergency: Boolean = false,
    ): String {
        val written = days.joinToString { (date, day) -> "\"$date\": $day" }
        return """{"readAt": "$readAt", "days": {$written}, "emergency": $emergency}"""
    }

    private fun fetch(text: String): CurrentResult {
        body = text
        return runBlocking { source.fetchCurrent() }
    }

    private fun versions(text: String): List<ScheduleVersion> {
        val current = fetch(text)
        assertEquals(emptyList(), current.parseFailures.map { it.message })
        return current.versions
    }

    private fun assertRejected(
        reason: String,
        text: String,
    ) {
        val current = fetch(text)
        assertEquals(emptyList(), current.versions, reason)
        assertContains(
            current.parseFailures
                .singleOrNull()
                ?.message
                .orEmpty(),
            reason,
        )
    }

    @Test
    fun info() {
        assertEquals(
            SourceInfo("zhytomyr", "Житомиробленерго", "Житомирська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            source.info,
        )
    }

    /** The file that the program made from the operator's page of that evening. */
    @Test
    fun savedFile() {
        val text = javaClass.getResource("/zhytomyr/2026-12-03.json")!!.readText()
        clock.time = Instant.parse("2026-12-03T20:00:00Z")

        val (today, tomorrow) = versions(text)

        assertEquals(LocalDate(2026, 12, 3), today.date)
        assertEquals(LocalDate(2026, 12, 4), tomorrow.date)
        assertEquals(LocalDateTime(2026, 12, 3, 21, 58), today.publishedAt)
        assertEquals(SIX_QUEUES.toSet(), today.groups.keys)
        assertEquals(
            listOf(TimeRange(0, 240), TimeRange(480, 720), TimeRange(960, 1140), TimeRange(1320, 1440)),
            today.groups["3.1"],
        )
        assertEquals(listOf(TimeRange(360, 600), TimeRange(720, 960)), tomorrow.groups["6.2"])
        assertEquals(listOf<Pair<String, String?>>(FILE_URL to "outages-server/test"), requested)
    }

    @Test
    fun emergencyShutdownsReplaceTodaysHours() {
        assertEquals(
            listOf(ScheduleVersion("zhytomyr", today, publishedAt, emptyMap(), emergency = SIX_QUEUES.toSet())),
            versions(file(emergency = true)),
        )
    }

    /** The version without groups ends an emergency that was stored before. */
    @Test
    fun withoutSchedulesInForceTodayHasNoHours() {
        assertEquals(listOf(ScheduleVersion("zhytomyr", today, publishedAt, emptyMap())), versions(file()))
    }

    @Test
    fun aGroupWithoutOutagesHasAnEmptyList() {
        val version = versions(file("2026-12-26" to day("3.1" to """["18:00-20:00", "23:30-24:00"]"""))).single()

        assertEquals(listOf(TimeRange(1080, 1200), TimeRange(1410, 1440)), version.groups["3.1"])
        assertEquals(emptyList(), version.groups["3.2"])
    }

    @Test
    fun otherKeysAreIgnored() {
        assertEquals(1, versions("""{"version": 2, "readAt": "$readAt", "days": {}, "emergency": false}""").size)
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
        assertRejected("unexpected file", """{"readAt": "$readAt", "days": {}}""")
        assertRejected("unexpected file", file("26.12.2026" to day()))
        assertRejected("unexpected file", file(readAt = "15:45"))
        assertRejected("hours during emergency shutdowns", file("2026-12-26" to day(), emergency = true))
    }

    @Test
    fun onlyTodayAndTheNextTwoDaysAreAccepted() {
        assertEquals(2, versions(file("2026-12-26" to day(), "2026-12-28" to day())).size)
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
