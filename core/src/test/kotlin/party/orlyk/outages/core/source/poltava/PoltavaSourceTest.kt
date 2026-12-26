package party.orlyk.outages.core.source.poltava

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.SourceRateLimitedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock
import kotlin.time.Instant

private const val TODAY = """{"date_in":"01-12-2026"}"""
private const val TOMORROW = """{"date_in":"02-12-2026"}"""

class PoltavaSourceTest {
    private val requests = mutableListOf<HttpRequestData>()

    /** Half past midnight in Kyiv, when the date in UTC is still the day before. */
    private val clock =
        object : Clock {
            override fun now() = Instant.parse("2026-11-30T22:30:00Z")
        }

    private fun day(request: HttpRequestData): String? = (request.body as? FormDataContent)?.formData?.get("seldate")

    /** A source whose site has [today] and [tomorrow], and whose channel has the page [channel]. */
    private fun source(
        today: String = FIRST_OF_DECEMBER,
        tomorrow: String = "",
        channel: String? = null,
        siteUrl: String = PoltavaSource.SITE_URL,
        status: (HttpRequestData) -> HttpStatusCode = { HttpStatusCode.OK },
    ): PoltavaSource {
        val engine =
            MockEngine { request ->
                requests += request
                val answer =
                    when (day(request)) {
                        TODAY -> today
                        TOMORROW -> tomorrow
                        else -> channel.orEmpty()
                    }
                respond(answer, status(request))
            }
        return PoltavaSource(HttpClient(engine), "outages-server/test", clock, siteUrl, readsChannel = channel != null)
    }

    @Test
    fun info() {
        assertEquals(
            SourceInfo(
                "poltava",
                "Полтаваобленерго",
                "Полтавська область",
                listOf("1.1", "1.2", "2.1", "2.2", "3.1", "3.2", "4.1", "4.2", "5.1", "5.2", "6.1", "6.2"),
                setOf(Capability.SCHEDULE),
            ),
            source().info,
        )
    }

    @Test
    fun asksForTodayAndTomorrow() =
        runBlocking {
            val current = source(tomorrow = withoutOutages("2 грудня 2026")).fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 1), LocalDate(2026, 12, 2)), current.versions.map { it.date })
            assertEquals(emptyList(), current.parseFailures)
            assertEquals(listOf(TODAY, TOMORROW), requests.map { day(it) })
            for (request in requests) {
                assertEquals(HttpMethod.Post, request.method)
                assertEquals("https://www.poe.pl.ua/customs/newgpv-info.php", request.url.toString())
                assertEquals("outages-server/test", request.headers[HttpHeaders.UserAgent])
                assertEquals("text/html", request.headers[HttpHeaders.Accept])
            }
        }

    @Test
    fun anotherAddressOfTheSite() =
        runBlocking {
            source(siteUrl = "https://www.poe.pl.ua:8443/").fetchCurrent()

            assertEquals(listOf("https://www.poe.pl.ua:8443/customs/newgpv-info.php"), requests.map { it.url.toString() }.distinct())
        }

    @Test
    fun aDayThatIsNotPublishedIsLeftOut() =
        runBlocking {
            assertEquals(listOf(LocalDate(2026, 12, 1)), source().fetchCurrent().versions.map { it.date })
            assertEquals(emptyList(), source(today = "").fetchCurrent().versions)
        }

    @Test
    fun aDayThatDoesNotParseDoesNotHoldBackTheOther() =
        runBlocking {
            val current = source(tomorrow = "<html>Error</html>").fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 1)), current.versions.map { it.date })
            assertEquals(listOf("2026-12-02: no day in \"<html>Error</html>\""), current.parseFailures.map { it.message })
        }

    @Test
    fun aFailedRequestFailsTheFetch() {
        assertFailsWith<SourceFetchException> {
            runBlocking { source { if (day(it) == TOMORROW) HttpStatusCode.BadGateway else HttpStatusCode.OK }.fetchCurrent() }
        }
        assertFailsWith<SourceRateLimitedException> {
            runBlocking { source { HttpStatusCode.TooManyRequests }.fetchCurrent() }
        }
    }

    @Test
    fun anAnnouncementIsTheNoticeOfToday() =
        runBlocking {
            val post = channelPost("2026-12-01T21:10:00+00:00", "В області застосовано ГАВ&#33;")
            val current = source(tomorrow = withoutOutages("2 грудня 2026"), channel = post).fetchCurrent()

            assertEquals(listOf(LocalDateTime(2026, 12, 1, 23, 10), null), current.versions.map { it.emergencyNoticeAt })
            assertEquals(LocalDateTime(2026, 12, 1, 23, 10), current.versions.first().publishedAt)
            assertEquals("https://t.me/s/poltavaOE", requests.last().url.toString())
            assertEquals("outages-server/test", requests.last().headers[HttpHeaders.UserAgent])
        }

    @Test
    fun theChannelIsNotReadWithoutAScheduleOfToday() =
        runBlocking {
            val current = source(today = "", tomorrow = withoutOutages("2 грудня 2026"), channel = "<html></html>").fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 2)), current.versions.map { it.date })
            assertEquals(listOf(TODAY, TOMORROW), requests.map { day(it) })
        }

    @Test
    fun withoutTheChannelThereAreNoHours() {
        val unreadable = runBlocking { source(channel = "<html></html>").fetchCurrent() }

        assertEquals(emptyList(), unreadable.versions)
        assertEquals(1, unreadable.parseFailures.size)
        assertFailsWith<SourceFetchException> {
            runBlocking { source(channel = "") { if (day(it) == null) HttpStatusCode.BadGateway else HttpStatusCode.OK }.fetchCurrent() }
        }
    }
}
