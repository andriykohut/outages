package party.orlyk.outages.core.source

import io.ktor.client.HttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpStatement
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.utils.io.readBuffer
import kotlinx.io.readByteArray
import kotlin.coroutines.cancellation.CancellationException

/**
 * Requests [url] as [accept] with [userAgent] and returns the text of a 2xx answer, read through a cap
 * of [maxBytes], which counts decoded bytes when this client decodes compressed responses.
 * [provider] names the source in exception messages, and [headers] are sent in addition to these two.
 *
 * @param notFound the exception for a 404, given its message; by default a 404 is like any other
 * error status.
 * @throws SourceRateLimitedException for a 429.
 * @throws SourceFetchException for any other non-2xx status, a body over [maxBytes], or a failure
 * to perform the request or read the body, with the original exception as its cause. Coroutine
 * cancellation passes through unchanged.
 */
internal suspend fun HttpClient.getBounded(
    provider: String,
    url: String,
    userAgent: String,
    maxBytes: Long,
    notFound: (String) -> SourceFetchException = ::SourceFetchException,
    accept: ContentType = ContentType.Application.Json,
    headers: Map<String, String> = emptyMap(),
): String = getBoundedBytes(provider, url, userAgent, maxBytes, notFound, accept, headers).decodeToString()

/** Like [getBounded], for an answer that is not text. */
internal suspend fun HttpClient.getBoundedBytes(
    provider: String,
    url: String,
    userAgent: String,
    maxBytes: Long,
    notFound: (String) -> SourceFetchException = ::SourceFetchException,
    accept: ContentType,
    headers: Map<String, String> = emptyMap(),
): ByteArray =
    readBounded(provider, url, maxBytes, notFound) {
        prepareGet(url) {
            header(HttpHeaders.UserAgent, userAgent)
            accept(accept)
            headers.forEach { (name, value) -> header(name, value) }
        }
    }.bytes

/** An answer with the body [bytes] and the time that the server says it was [lastModified] at, as it writes it. */
internal class Answer(
    val status: HttpStatusCode,
    val lastModified: String?,
    val bytes: ByteArray,
)

/**
 * Like [getBoundedBytes], for a document that seldom changes. Returns null if it is still the one of the answer that was
 * [lastModified] then.
 */
internal suspend fun HttpClient.getBoundedIfChanged(
    provider: String,
    url: String,
    userAgent: String,
    maxBytes: Long,
    accept: ContentType,
    lastModified: String?,
): Answer? =
    readBounded(provider, url, maxBytes, ::SourceFetchException, canBeUnchanged = lastModified != null) {
        prepareGet(url) {
            header(HttpHeaders.UserAgent, userAgent)
            accept(accept)
            lastModified?.let { header(HttpHeaders.IfModifiedSince, it) }
        }
    }.takeIf { it.status != HttpStatusCode.NotModified }

/** Like [getBounded], for an address that takes the fields of a [form] in a POST request. */
internal suspend fun HttpClient.postFormBounded(
    provider: String,
    url: String,
    userAgent: String,
    maxBytes: Long,
    form: Parameters,
    accept: ContentType,
): String =
    readBounded(provider, url, maxBytes, ::SourceFetchException) {
        preparePost(url) {
            header(HttpHeaders.UserAgent, userAgent)
            accept(accept)
            setBody(FormDataContent(form))
        }
    }.bytes.decodeToString()

private suspend fun readBounded(
    provider: String,
    url: String,
    maxBytes: Long,
    notFound: (String) -> SourceFetchException,
    canBeUnchanged: Boolean = false,
    prepare: suspend () -> HttpStatement,
): Answer {
    try {
        return prepare().execute { response ->
            val status = response.status
            val answered = "$provider answered HTTP ${status.value} for $url"
            when {
                status == HttpStatusCode.TooManyRequests -> throw SourceRateLimitedException(answered)
                status == HttpStatusCode.NotFound -> throw notFound(answered)
                status == HttpStatusCode.NotModified && canBeUnchanged -> Unit
                status.value !in 200..299 -> throw SourceFetchException(answered)
            }
            // One byte past the cap tells "exactly maxBytes" from "more than maxBytes" without reading the rest.
            val bytes = response.bodyAsChannel().readBuffer(maxBytes + 1).readByteArray()
            if (bytes.size > maxBytes) throw SourceFetchException("$provider response for $url exceeds $maxBytes bytes")
            Answer(status, response.headers[HttpHeaders.LastModified], bytes)
        }
    } catch (e: SourceFetchException) {
        // Already classified above; only unclassified failures are wrapped below.
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw SourceFetchException("$provider request to $url failed: ${e.message}", e)
    }
}
