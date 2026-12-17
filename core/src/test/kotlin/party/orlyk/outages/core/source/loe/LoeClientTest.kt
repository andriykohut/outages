package party.orlyk.outages.core.source.loe

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceRateLimitedException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LoeClientTest {
    private fun resource(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/loe/$name")) { "missing test resource $name" }
            .use { it.readBytes().toString(Charsets.UTF_8) }

    private val document = resource("today-2026-12-16.html")
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun client(handler: MockRequestHandler) = LoeClient(HttpClient(MockEngine(handler)), userAgent = "outages-server/test")

    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    @Test
    fun sendsUserAgentAndDecodesItem() =
        test {
            var seen: HttpRequestData? = null
            val client =
                client { request ->
                    seen = request
                    respond(
                        """{"@id":"/api/menu_items/238","id":238,"name":"Today","orders":0,"children":[],""" +
                            """"rawHtml":${Json.encodeToString(document)}}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                }

            val item = client.fetchItem(238)

            assertEquals(LoeItem(238, "Today", rawHtml = document), item)
            val request = checkNotNull(seen)
            assertEquals("outages-server/test", request.headers[HttpHeaders.UserAgent])
            assertEquals("application/json", request.headers[HttpHeaders.Accept])
            assertEquals("/api/menu_items/238", request.url.encodedPath)
        }

    @Test
    fun rateLimitedOn429() =
        test {
            val client = client { respond("", HttpStatusCode.TooManyRequests) }

            assertFailsWith<SourceRateLimitedException> { client.fetchItem(238) }
        }

    @Test
    fun notFoundIsReportedAsLoeNotFound() =
        test {
            val client = client { respond("{}", HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "application/ld+json")) }

            assertFailsWith<LoeNotFoundException> { client.fetchItem(999) }
        }

    @Test
    fun serverErrorIsFetchError() =
        test {
            val client = client { respond("", HttpStatusCode.ServiceUnavailable) }

            val failure = assertFailsWith<SourceFetchException> { client.fetchItem(238) }

            assertTrue("503" in failure.message.orEmpty(), "message was: ${failure.message}")
        }

    @Test
    fun transportFailureIsFetchErrorWithCause() =
        test {
            val failure = IOException("connection reset")
            val client = client { throw failure }

            val thrown = assertFailsWith<SourceFetchException> { client.fetchItem(238) }
            val menuThrown = assertFailsWith<SourceFetchException> { client.resolveItemIds() }

            assertIs<IOException>(thrown.cause)
            assertEquals("connection reset", thrown.cause?.message)
            assertIs<IOException>(menuThrown.cause)
        }

    @Test
    fun cancellationIsNotWrapped() =
        test {
            val client = client { throw CancellationException("stop") }

            assertFailsWith<CancellationException> { client.fetchItem(238) }
        }

    @Test
    fun htmlBodyWithStatus200IsFetchError() =
        test {
            val client =
                client {
                    respond("<html>Just a moment...</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html"))
                }

            assertFailsWith<SourceFetchException> { client.fetchItem(238) }
        }

    @Test
    fun oversizedBodyIsFetchError() =
        test {
            val body = """{"id":238,"name":"Today","rawHtml":"${"a".repeat(2 shl 20)}"}"""
            val client = client { respond(body, HttpStatusCode.OK, jsonHeaders) }

            val failure = assertFailsWith<SourceFetchException> { client.fetchItem(238) }

            assertTrue("exceeds" in failure.message.orEmpty(), "message was: ${failure.message}")
            assertEquals(238, client.fetchItem(238, maxBytes = 4L shl 20).id)
        }

    @Test
    fun resolvesIdsFromMenu() =
        test {
            var seen: HttpRequestData? = null
            val client =
                client { request ->
                    seen = request
                    respond(resource("menu.json"), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/ld+json"))
                }

            assertEquals(LoeItemIds(today = 238, tomorrow = 256, archive = 241), client.resolveItemIds())

            val request = checkNotNull(seen)
            assertEquals("/api/menus", request.url.encodedPath)
            assertEquals("page=1&type=photo-grafic", request.url.encodedQuery)
            assertEquals("application/json", request.headers[HttpHeaders.Accept])
        }

    @Test
    fun menuWithoutAnExpectedItemIsFetchError() =
        test {
            val client =
                client {
                    respond(
                        """{"hydra:member":[{"menuItems":[{"id":238,"name":"Today"},{"id":241,"name":"Arhiv"}]}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                }

            val failure = assertFailsWith<SourceFetchException> { client.resolveItemIds() }

            assertTrue("Tomorrow" in failure.message.orEmpty(), "message was: ${failure.message}")
        }
}
