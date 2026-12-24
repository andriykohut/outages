package party.orlyk.outages.core.source.kirovohrad

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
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

class KirovohradSourceTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.parse("2026-12-24T19:00:00Z")
        }

    private fun source(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ): KirovohradSource {
        val engine =
            MockEngine { request ->
                requests += request
                respond(body, status, headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"))
            }
        return KirovohradSource(HttpClient(engine), "outages-server/test", clock)
    }

    private val page: String =
        checkNotNull(javaClass.getResourceAsStream("/kirovohrad/channel-2026-12-24.html")).use { it.readBytes().toString(Charsets.UTF_8) }

    @Test
    fun info() {
        assertEquals(
            SourceInfo("kirovohrad", "Кіровоградобленерго", "Кіровоградська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            KirovohradSource.INFO,
        )
        assertEquals(KirovohradSource.INFO, source(page).info)
    }

    @Test
    fun readsTheChannel() =
        runBlocking {
            val current = source(page).fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 24), LocalDate(2026, 12, 25)), current.versions.map { it.date })
            assertEquals(emptyList(), current.parseFailures)
            val request = requests.single()
            assertEquals("https://t.me/s/SvitloKropyvnytskyiMisto", request.url.toString())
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
