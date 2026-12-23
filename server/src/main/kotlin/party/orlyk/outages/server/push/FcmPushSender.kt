package party.orlyk.outages.server.push

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import party.orlyk.outages.core.api.PushPayload
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds

/**
 * A [PushSender] that publishes each payload as an FCM HTTP v1 data message to its topic, with high
 * Android priority, authorised by [tokens].
 *
 * HTTP 429, 5xx and failures to reach FCM at all are retried after 60 s and then after 120 s, so a
 * push is attempted at most three times; any other non-2xx answer is final. Obtaining the access token
 * is part of an attempt: when the token endpoint cannot be reached, answers 429 or 5xx, or answers with
 * something that is not a token, the attempt fails and is retried on the same schedule, while any other
 * non-2xx answer from the token endpoint is final. An HTTP 401 from FCM means the access token was
 * refused: the cached token is dropped and the push is retried at once with a new one, a single time per
 * push, outside that three-attempt schedule. Every failure is logged and swallowed, so [send] returns
 * normally in all cases except coroutine cancellation.
 */
class FcmPushSender(
    private val http: HttpClient,
    account: ServiceAccount,
    private val tokens: GoogleAccessTokenProvider,
) : PushSender {
    override val mode = "fcm"

    private val log = LoggerFactory.getLogger(FcmPushSender::class.java)
    private val sendUrl = "https://fcm.googleapis.com/v1/projects/${account.projectId}/messages:send"

    override suspend fun send(
        topic: String,
        payload: PushPayload,
    ) {
        try {
            deliver(topic, payload)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Push to topic {} failed", topic, e)
        }
    }

    private suspend fun deliver(
        topic: String,
        payload: PushPayload,
    ) {
        val body = messageJson(topic, payload)
        var attempt = 1
        var tokenRefreshed = false
        while (true) {
            val token = tokenOrNull()
            val response = token?.let { postOrNull(it, body) }
            if (response != null) {
                val status = response.status
                if (status.isSuccess()) {
                    log.info("Pushed to topic {}: {}", topic, payload)
                    return
                }
                if (status == HttpStatusCode.Unauthorized && !tokenRefreshed) {
                    tokenRefreshed = true
                    tokens.invalidate(token)
                    log.warn("FCM refused the access token for the push to topic {}; retrying with a new one", topic)
                    continue
                }
                if (!status.isRetryable()) {
                    log.error("FCM rejected the push to topic {} with HTTP {}: {}", topic, status.value, response.bodyExcerpt())
                    return
                }
            }
            val failure =
                when {
                    token == null -> "no access token"
                    response == null -> "no answer"
                    else -> "HTTP ${response.status.value}"
                }
            if (attempt == MAX_ATTEMPTS) {
                log.error("Giving up on the push to topic {} after {} attempts, last failure: {}", topic, attempt, failure)
                return
            }
            val wait = RETRY_DELAYS[attempt - 1]
            log.warn("FCM push to topic {} failed ({}); retrying in {}", topic, failure, wait)
            delay(wait)
            attempt++
        }
    }

    /**
     * Returns an access token, or null, after logging, when obtaining one failed in a way worth retrying.
     *
     * @throws TokenEndpointException when the token endpoint answered with a status other than 429 or 5xx.
     */
    private suspend fun tokenOrNull(): String? =
        try {
            tokens.token()
        } catch (e: CancellationException) {
            throw e
        } catch (e: TokenEndpointException) {
            if (!e.status.isRetryable()) throw e
            log.warn("Request for an FCM access token failed: {}", e.message)
            null
        } catch (e: Exception) {
            log.warn("Request for an FCM access token failed", e)
            null
        }

    /** Posts [body] with [token], or returns null, after logging, when the request itself fails. */
    private suspend fun postOrNull(
        token: String,
        body: String,
    ): HttpResponse? =
        try {
            http.post(sendUrl) {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Request to FCM failed", e)
            null
        }

    private fun messageJson(
        topic: String,
        payload: PushPayload,
    ): String =
        buildJsonObject {
            putJsonObject("message") {
                put("topic", topic)
                putJsonObject("data") {
                    payload.toData().forEach { (key, value) -> put(key, value) }
                }
                putJsonObject("android") {
                    put("priority", "high")
                    put("ttl", MESSAGE_TTL)
                }
            }
        }.toString()

    private fun HttpStatusCode.isRetryable() = this == HttpStatusCode.TooManyRequests || value in 500..599

    private suspend fun HttpResponse.bodyExcerpt() = bodyAsText().take(MAX_ERROR_BODY)

    private companion object {
        /** FCM drops a message that could not be delivered within this long: six hours. */
        const val MESSAGE_TTL = "21600s"
        const val MAX_ERROR_BODY = 500
        val RETRY_DELAYS = listOf(60.seconds, 120.seconds)
        val MAX_ATTEMPTS = RETRY_DELAYS.size + 1
    }
}
