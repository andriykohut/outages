package party.orlyk.outages.core.source.kharkiv

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.SourceRateLimitedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock
import kotlin.time.Instant

class KharkivSourceTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.parse("2026-12-24T08:00:00Z")
        }

    private fun source(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ): KharkivSource {
        val engine =
            MockEngine { request ->
                requests += request
                respond(body, status, headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"))
            }
        return KharkivSource(HttpClient(engine), "outages-server/test", clock)
    }

    private val page: String =
        checkNotNull(javaClass.getResourceAsStream("/kharkiv/channel-2026-12-24.html")).use { it.readBytes().toString(Charsets.UTF_8) }

    @Test
    fun info() {
        assertEquals(
            SourceInfo("kharkiv", "Харківобленерго", "Харківська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            KharkivSource.INFO,
        )
        assertEquals(KharkivSource.INFO, source(page).info)
    }

    @Test
    fun readsTheChannel() =
        runBlocking {
            val current = source(page).fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 24)), current.versions.map { it.date })
            assertEquals(LocalDateTime(2026, 12, 24, 9, 32, 30), current.versions.single().emergencyNoticeAt)
            assertEquals(emptyList(), current.parseFailures)
            val request = requests.single()
            assertEquals("https://t.me/s/kharkivenergy", request.url.toString())
            assertEquals("outages-server/test", request.headers[HttpHeaders.UserAgent])
            assertEquals("text/html", request.headers[HttpHeaders.Accept])
        }

    @Test
    fun aPageThatIsNotTheChannelIsAParseFailure() =
        runBlocking {
            val current = source("<html>Just a moment...</html>").fetchCurrent()

            assertEquals(emptyList(), current.versions)
            assertEquals(1, current.parseFailures.size)
        }

    @Test
    fun errorsAreFetchErrors() {
        assertFailsWith<SourceRateLimitedException> {
            runBlocking { source("", HttpStatusCode.TooManyRequests).fetchCurrent() }
        }
        assertFailsWith<SourceFetchException> {
            runBlocking { source("", HttpStatusCode.InternalServerError).fetchCurrent() }
        }
    }
}
