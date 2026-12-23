package party.orlyk.outages.core.source.yasno

import io.ktor.client.HttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceRateLimitedException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Thin HTTP client for the outage schedules of the YASNO website, sending one request per call
 * with [userAgent]. Calls on one instance take turns: a request starts only after the previous one
 * has finished, so sources that share an instance never load the service in parallel.
 *
 * Responses are untrusted: every body is read through a 1 MiB cap, which counts decoded bytes when
 * [http] decodes compressed responses. Any failure to perform the request or read the body, such as
 * a connection error or a timeout, is a [SourceFetchException] with the original exception as its
 * cause; only coroutine cancellation passes through unchanged. The caller supplies the [http]
 * client and its engine, and decides when to retry; this class never does.
 */
class YasnoClient(
    private val http: HttpClient,
    private val userAgent: String,
    private val baseUrl: String = "https://app.yasno.ua/api/blackout-service/public/shutdowns",
) {
    private val turn = Mutex()

    /**
     * Fetches the planned outages of the distribution operator [dso] in [region], both YASNO's own
     * numbers, as the JSON object YASNO answers with.
     *
     * @throws SourceRateLimitedException when YASNO answers 429.
     * @throws SourceFetchException for any other non-2xx status, a transport failure, a body over
     * 1 MiB, or a body that is not a JSON object.
     */
    suspend fun plannedOutages(
        region: Int,
        dso: Int,
    ): JsonObject {
        val url = "$baseUrl/regions/$region/dsos/$dso/planned-outages"
        val body = turn.withLock { get(url) }
        val document =
            try {
                Json.parseToJsonElement(body)
            } catch (e: SerializationException) {
                throw SourceFetchException("YASNO answered with a body that is not JSON for $url", e)
            }
        return document as? JsonObject
            ?: throw SourceFetchException("YASNO answered with a body that is not a JSON object for $url")
    }

    private suspend fun get(url: String): String {
        try {
            return http
                .prepareGet(url) {
                    header(HttpHeaders.UserAgent, userAgent)
                    accept(ContentType.Application.Json)
                }.execute { response ->
                    when {
                        response.status == HttpStatusCode.TooManyRequests -> {
                            throw SourceRateLimitedException("YASNO answered HTTP 429 for $url")
                        }

                        response.status.value !in 200..299 -> {
                            throw SourceFetchException("YASNO answered HTTP ${response.status.value} for $url")
                        }
                    }
                    response.readBounded(url)
                }
        } catch (e: SourceFetchException) {
            // Already classified above; only unclassified failures are wrapped below.
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SourceFetchException("YASNO request to $url failed: ${e.message}", e)
        }
    }

    private suspend fun HttpResponse.readBounded(url: String): String {
        // One byte past the cap tells "exactly MAX_BYTES" from "more than MAX_BYTES" without reading the rest.
        val bytes = bodyAsChannel().readBuffer(MAX_BYTES + 1).readByteArray()
        if (bytes.size > MAX_BYTES) throw SourceFetchException("YASNO response for $url exceeds $MAX_BYTES bytes")
        return bytes.decodeToString()
    }

    private companion object {
        const val MAX_BYTES = 1L shl 20
    }
}
