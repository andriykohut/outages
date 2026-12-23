package party.orlyk.outages.core.source.yasno

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceRateLimitedException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YasnoClientTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun client(handler: MockRequestHandler) = YasnoClient(HttpClient(MockEngine(handler)), userAgent = "outages-server/test")

    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    private suspend fun assertFetchError(client: YasnoClient): SourceFetchException =
        assertFailsWith<SourceFetchException> { client.plannedOutages(25, 902) }

    @Test
    fun requestsPlannedOutagesWithUserAgent() =
        test {
            var seen: HttpRequestData? = null
            val client =
                client { request ->
                    seen = request
                    respond("""{"1.1":{}}""", HttpStatusCode.OK, jsonHeaders)
                }

            val document = client.plannedOutages(25, 902)

            assertEquals(JsonObject(mapOf("1.1" to JsonObject(emptyMap()))), document)
            val request = checkNotNull(seen)
            assertEquals(
                "https://app.yasno.ua/api/blackout-service/public/shutdowns/regions/25/dsos/902/planned-outages",
                request.url.toString(),
            )
            assertEquals("outages-server/test", request.headers[HttpHeaders.UserAgent])
            assertEquals("application/json", request.headers[HttpHeaders.Accept])
        }

    @Test
    fun rateLimitedOn429() =
        test {
            val client = client { respond("", HttpStatusCode.TooManyRequests) }

            assertFailsWith<SourceRateLimitedException> { client.plannedOutages(25, 902) }
        }

    @Test
    fun serverErrorIsFetchError() =
        test {
            val failure = assertFetchError(client { respond("", HttpStatusCode.ServiceUnavailable) })

            assertTrue("503" in failure.message.orEmpty(), "message was: ${failure.message}")
        }

    @Test
    fun transportFailureIsFetchErrorWithCause() =
        test {
            val thrown = assertFetchError(client { throw IOException("connection reset") })

            assertIs<IOException>(thrown.cause)
            assertEquals("connection reset", thrown.cause?.message)
        }

    @Test
    fun cancellationIsNotWrapped() =
        test {
            val client = client { throw CancellationException("stop") }

            assertFailsWith<CancellationException> { client.plannedOutages(25, 902) }
        }

    @Test
    fun oversizedBodyIsFetchError() =
        test {
            val body = """{"a":"${"a".repeat(1 shl 20)}"}"""

            val failure = assertFetchError(client { respond(body, HttpStatusCode.OK, jsonHeaders) })

            assertTrue("exceeds" in failure.message.orEmpty(), "message was: ${failure.message}")
        }

    @Test
    fun bodyOfExactlyOneMebibyteIsRead() =
        test {
            val body = """{"a":"${"a".repeat((1 shl 20) - 8)}"}"""
            val client = client { respond(body, HttpStatusCode.OK, jsonHeaders) }

            assertEquals(JsonPrimitive("a".repeat((1 shl 20) - 8)), client.plannedOutages(25, 902)["a"])
        }

    @Test
    fun bodyThatIsNotAJsonObjectIsFetchError() =
        test {
            for (body in listOf("<html>Just a moment...</html>", "[]", "Unavailable", "")) {
                assertFetchError(client { respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) })
            }
        }

    @Test
    fun oneRequestAtATime() =
        test {
            val arrived = Channel<Int>(Channel.UNLIMITED)
            val answer = Channel<Unit>(Channel.UNLIMITED)
            var count = 0
            val client =
                client {
                    arrived.send(++count)
                    answer.receive()
                    respond("{}", HttpStatusCode.OK, jsonHeaders)
                }
            coroutineScope {
                launch { client.plannedOutages(25, 902) }
                launch { client.plannedOutages(3, 301) }

                assertEquals(1, arrived.receive())
                assertNull(withTimeoutOrNull(500) { arrived.receive() })
                answer.send(Unit)
                assertEquals(2, arrived.receive())
                answer.send(Unit)
            }
        }
}
