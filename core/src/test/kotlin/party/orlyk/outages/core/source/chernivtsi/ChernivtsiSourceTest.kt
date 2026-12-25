package party.orlyk.outages.core.source.chernivtsi

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChernivtsiSourceTest {
    private val requests = mutableListOf<HttpRequestData>()

    /** A source whose site answers with [page], and with [next] for the next day. */
    private fun source(
        page: String,
        next: String = page,
        nextStatus: HttpStatusCode = HttpStatusCode.OK,
    ): ChernivtsiSource {
        val engine =
            MockEngine { request ->
                requests += request
                val headers = headersOf(HttpHeaders.ContentType, "text/html; charset=UTF-8")
                if (request.url.toString().endsWith("?next")) respond(next, nextStatus, headers) else respond(page, headers = headers)
            }
        return ChernivtsiSource(HttpClient(engine), "outages-server/test")
    }

    private val today = testPage("21.12.2026 о 21:27", "21.12.2026", hidden = false)
    private val tomorrow = testPage("21.12.2026 о 21:27", "22.12.2026", hidden = false, rows = SCHEDULE_OF_22_DECEMBER)

    @Test
    fun info() {
        assertEquals(
            SourceInfo(
                "chernivtsi",
                "Чернівціобленерго",
                "Чернівецька область",
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12"),
                setOf(Capability.SCHEDULE),
            ),
            ChernivtsiSource.INFO,
        )
        assertEquals(ChernivtsiSource.INFO, source(today).info)
    }

    @Test
    fun readsTodayAndTomorrow() =
        runBlocking {
            val current = source(today, tomorrow).fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 21), LocalDate(2026, 12, 22)), current.versions.map { it.date })
            assertEquals(emptyList(), current.parseFailures)
            assertEquals(
                listOf("https://oblenergo.cv.ua/shutdowns/", "https://oblenergo.cv.ua/shutdowns/?next"),
                requests.map { it.url.toString() },
            )
            assertEquals(listOf("outages-server/test"), requests.map { it.headers[HttpHeaders.UserAgent] }.distinct())
            assertEquals(listOf("text/html"), requests.map { it.headers[HttpHeaders.Accept] }.distinct())
        }

    /** Until the next day is published, its address gives the current one, which can have changed since the first request. */
    @Test
    fun ofADayGivenTwiceTheLaterAnswerCounts() =
        runBlocking {
            val changed = testPage("21.12.2026 о 21:28", "21.12.2026", hidden = false, rows = SCHEDULE_OF_22_DECEMBER)
            val version =
                source(today, changed)
                    .fetchCurrent()
                    .versions
                    .single()

            assertEquals(LocalDate(2026, 12, 21), version.date)
            assertEquals(listOf(TimeRange(840, 990)), version.groups["1"])
        }

    @Test
    fun tomorrowWithoutOutages() =
        runBlocking {
            val current = source(today, testPage("21.12.2026 о 21:27", "22.12.2026", hidden = true)).fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 21), LocalDate(2026, 12, 22)), current.versions.map { it.date })
            assertEquals(ChernivtsiSource.INFO.groups.associateWith { emptyList() }, current.versions.last().groups)
        }

    @Test
    fun tomorrowAfterDaysWithoutASchedule() =
        runBlocking {
            val tomorrow = testPage("25.12.2026 о 21:27", "26.12.2026", hidden = false, rows = SCHEDULE_OF_22_DECEMBER)
            val current = source(testPage(), tomorrow).fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 26)), current.versions.map { it.date })
            assertEquals(emptyList(), current.parseFailures)
        }

    @Test
    fun aPageThatDoesNotParseDoesNotHoldBackTheOther() =
        runBlocking {
            val current = source(today, "<html>Just a moment...</html>").fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 21)), current.versions.map { it.date })
            assertEquals(1, current.parseFailures.size)
        }

    @Test
    fun aServerErrorIsAFetchError() {
        assertFailsWith<SourceFetchException> {
            runBlocking { source(today, "", HttpStatusCode.ServiceUnavailable).fetchCurrent() }
        }
    }
}
