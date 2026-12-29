package party.orlyk.outages.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Test
import party.orlyk.outages.core.api.ApiJson
import party.orlyk.outages.core.api.HistoryDay
import party.orlyk.outages.core.api.HistoryResponse
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.scheduleBody
import party.orlyk.outages.testing.version
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

class ServerApiTest {
    private val userAgent = "outages-android/0.1.0 (+https://github.com/o/r)"
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun api(handler: MockRequestHandler) = ServerApi(HttpClient(MockEngine(handler)), "https://server.test", userAgent)

    private val body =
        scheduleBody(
            Instant.parse("2026-12-16T12:03:00Z"),
            version(LocalDate(2026, 12, 16), LocalDateTime(2026, 12, 16, 8, 0), "3.1" to HOME_TODAY),
            version(LocalDate(2026, 12, 17), LocalDateTime(2026, 12, 16, 8, 0), "3.1" to HOME_TOMORROW),
        )

    @Test
    fun decodesSchedule() =
        runTest {
            val requests = mutableListOf<HttpRequestData>()
            val api =
                api { request ->
                    requests += request
                    respond(body, HttpStatusCode.OK, jsonHeaders)
                }

            val response = api.schedule("loe")

            assertEquals(2, response.days.size)
            assertEquals(Instant.parse("2026-12-16T12:03:00Z"), response.checkedAt)
            val request = requests.single()
            assertEquals("/v1/sources/loe/schedule", request.url.encodedPath)
            assertEquals(userAgent, request.headers[HttpHeaders.UserAgent])
            assertEquals("application/json", request.headers[HttpHeaders.Accept])
        }

    @Test
    fun decodesSources() =
        runTest {
            val requests = mutableListOf<HttpRequestData>()
            val api =
                api { request ->
                    requests += request
                    respond(
                        """[{"id":"new-region","name":"Оператор","region":"Область","groups":["1.1"],"capabilities":["SCHEDULE"]}]""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                }

            val sources = api.sources()

            assertEquals(listOf(SourceInfo("new-region", "Оператор", "Область", listOf("1.1"), setOf(Capability.SCHEDULE))), sources)
            val request = requests.single()
            assertEquals("/v1/sources", request.url.encodedPath)
            assertEquals(userAgent, request.headers[HttpHeaders.UserAgent])
        }

    @Test
    fun decodesHistory() =
        runTest {
            val history =
                HistoryResponse(
                    sourceId = "loe",
                    group = "3.1",
                    today = LocalDate(2026, 12, 16),
                    days = listOf(HistoryDay(LocalDate(2026, 12, 16), HOME_TODAY)),
                    versions = listOf(version(LocalDate(2026, 12, 16), LocalDateTime(2026, 12, 16, 8, 0), "3.1" to HOME_TODAY)),
                )
            val requests = mutableListOf<HttpRequestData>()
            val api =
                api { request ->
                    requests += request
                    respond(ApiJson.json.encodeToString(history), HttpStatusCode.OK, jsonHeaders)
                }

            assertEquals(history, api.history("loe", "3.1"))
            assertEquals("/v1/sources/loe/groups/3.1/history", requests.single().url.encodedPath)
        }

    @Test
    fun non2xxIsServerException() =
        runTest {
            val api = api { respond("down", HttpStatusCode.ServiceUnavailable) }

            assertFailsWith<ServerException> { api.schedule("loe") }
        }

    @Test
    fun htmlBodyIsServerException() =
        runTest {
            val api = api { respond("<html>Just a moment...</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) }

            assertFailsWith<ServerException> { api.schedule("loe") }
        }

    @Test
    fun oversizedIsServerException() =
        runTest {
            // Valid JSON that would decode if the cap did not apply.
            val api = api { respond(body + " ".repeat(2 shl 20), HttpStatusCode.OK, jsonHeaders) }

            assertFailsWith<ServerException> { api.schedule("loe") }
        }

    @Test
    fun transportFailureIsServerException() =
        runTest {
            val api = api { throw IOException("connection reset") }

            assertFailsWith<ServerException> { api.schedule("loe") }
        }
}
