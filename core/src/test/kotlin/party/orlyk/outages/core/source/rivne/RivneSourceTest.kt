package party.orlyk.outages.core.source.rivne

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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RivneSourceTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun source(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ): RivneSource {
        val engine =
            MockEngine { request ->
                requests += request
                respond(body, status, headersOf(HttpHeaders.ContentType, "text/html; charset=UTF-8"))
            }
        return RivneSource(HttpClient(engine), "outages-server/test")
    }

    private val page: String =
        checkNotNull(javaClass.getResourceAsStream("/rivne/2026-12-18.html")).use { it.readBytes().toString(Charsets.UTF_8) }

    @Test
    fun info() {
        assertEquals(
            SourceInfo("rivne", "Рівнеобленерго", "Рівненська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            RivneSource.INFO,
        )
        assertEquals(RivneSource.INFO, source(page).info)
    }

    @Test
    fun readsThePage() =
        runBlocking {
            val current = source(page).fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 18), LocalDate(2026, 12, 19)), current.versions.map { it.date })
            assertEquals(emptyList(), current.parseFailures)
            val request = requests.single()
            assertEquals("https://www.roe.vsei.ua/disconnections", request.url.toString())
            assertEquals("outages-server/test", request.headers[HttpHeaders.UserAgent])
            assertEquals("text/html", request.headers[HttpHeaders.Accept])
        }

    @Test
    fun aPageThatIsNotTheScheduleIsAParseFailure() =
        runBlocking {
            val current = source("<html>Just a moment...</html>").fetchCurrent()

            assertEquals(emptyList(), current.versions)
            assertEquals(1, current.parseFailures.size)
        }

    @Test
    fun serverErrorIsAFetchError() {
        assertFailsWith<SourceFetchException> {
            runBlocking { source("", HttpStatusCode.ServiceUnavailable).fetchCurrent() }
        }
    }
}
