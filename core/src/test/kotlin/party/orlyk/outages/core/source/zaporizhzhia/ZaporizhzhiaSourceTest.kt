package party.orlyk.outages.core.source.zaporizhzhia

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.SourceRateLimitedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock
import kotlin.time.Instant

class ZaporizhzhiaSourceTest {
    private val requests = mutableListOf<HttpRequestData>()

    /** Half past midnight on 17 December in Kyiv, when the date in UTC is still the day before. */
    private val clock =
        object : Clock {
            override fun now() = Instant.parse("2026-12-16T22:30:00Z")
        }

    private fun source(
        siteUrl: String = ZaporizhzhiaSource.SITE_URL,
        status: HttpStatusCode = HttpStatusCode.OK,
    ): ZaporizhzhiaSource {
        val page = "<article id=\"post-1\"><h2>17 ГРУДНЯ ПО ЗАПОРІЗЬКІЙ ОБЛАСТІ ДІЯТИМУТЬ ГПВ</h2><p>1.1: 09:00 – 10:00</p></article>"
        val engine =
            MockEngine { request ->
                requests += request
                respond(page, status)
            }
        return ZaporizhzhiaSource(HttpClient(engine), "outages-server/test", clock, siteUrl)
    }

    @Test
    fun info() {
        assertEquals(
            SourceInfo(
                "zaporizhzhia",
                "Запоріжжяобленерго",
                "Запорізька область",
                listOf("1.1", "1.2", "2.1", "2.2", "3.1", "3.2", "4.1", "4.2", "5.1", "5.2", "6.1", "6.2"),
                setOf(Capability.SCHEDULE),
            ),
            source().info,
        )
    }

    @Test
    fun readsThePage() =
        runBlocking {
            val current = source().fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 17)), current.versions.map { it.date })
            assertEquals(emptyList(), current.parseFailures)
            val request = requests.single()
            assertEquals("https://www.zoe.com.ua/outage/", request.url.toString())
            assertEquals("outages-server/test", request.headers[HttpHeaders.UserAgent])
            assertEquals("text/html", request.headers[HttpHeaders.Accept])
        }

    @Test
    fun anotherAddressOfTheSite() =
        runBlocking {
            source(siteUrl = "https://zaporizhzhia.test:8443/").fetchCurrent()

            assertEquals("https://zaporizhzhia.test:8443/outage/", requests.single().url.toString())
        }

    @Test
    fun aFailedRequestFailsTheFetch() {
        assertFailsWith<SourceFetchException> { runBlocking { source(status = HttpStatusCode.BadGateway).fetchCurrent() } }
        assertFailsWith<SourceRateLimitedException> { runBlocking { source(status = HttpStatusCode.TooManyRequests).fetchCurrent() } }
    }
}
