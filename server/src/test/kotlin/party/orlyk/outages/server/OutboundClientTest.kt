package party.orlyk.outages.server

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.loe.LoeClient
import party.orlyk.outages.core.source.loe.LoeItem
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OutboundClientTest {
    private val gzippedJsonHeaders =
        headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.ContentEncoding to listOf("gzip"))

    private fun gzip(text: String): ByteArray =
        ByteArrayOutputStream().also { bytes -> GZIPOutputStream(bytes).use { it.write(text.toByteArray()) } }.toByteArray()

    private fun loeClient(handler: MockRequestHandler) =
        LoeClient(HttpClient(MockEngine(handler)) { configureOutboundClient() }, userAgent = "outages-server/test")

    @Test
    fun asksLoeForCompressedResponsesAndDecodesThem() =
        runBlocking {
            var acceptEncoding: String? = null
            val client =
                loeClient { request ->
                    acceptEncoding = request.headers[HttpHeaders.AcceptEncoding]
                    respond(gzip("""{"id":238,"name":"Today","rawHtml":""}"""), HttpStatusCode.OK, gzippedJsonHeaders)
                }

            assertEquals(LoeItem(238, "Today", rawHtml = ""), client.fetchItem(238))
            val accepted = acceptEncoding.orEmpty()
            assertTrue("gzip" in accepted && "deflate" in accepted, "Accept-Encoding was: $acceptEncoding")
        }

    @Test
    fun byteCapAppliesToTheDecodedBody() =
        runBlocking {
            val compressed = gzip("""{"id":238,"name":"Today","rawHtml":"${"a".repeat(2 shl 20)}"}""")
            assertTrue(compressed.size < 1 shl 20, "compressed body is ${compressed.size} bytes")
            val client = loeClient { respond(compressed, HttpStatusCode.OK, gzippedJsonHeaders) }

            val failure = assertFailsWith<SourceFetchException> { client.fetchItem(238, maxBytes = 1L shl 20) }

            assertTrue("exceeds" in failure.message.orEmpty(), "message was: ${failure.message}")
        }
}
