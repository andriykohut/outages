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
 * HTTP 429 and 5xx answers are retried after 60 s and then after 120 s, so a push is attempted at
 * most three times; any other non-2xx answer is final. Every failure, including one to obtain the
 * access token or to reach FCM, is logged and swallowed, so [send] returns normally in all cases
 * except coroutine cancellation.
 */
class FcmPushSender(
    private val http: HttpClient,
    account: ServiceAccount,
    private val tokens: GoogleAccessTokenProvider,
) : PushSender {
    override val mode = "fcm"

    private val log = LoggerFactory.getLogger(FcmPushSender::class.java)
    private val sendUrl = "https://fcm.googleapis.com/v1/projects/${account.projectId}/messages:send"

    override suspend fun send(topic: String, payload: PushPayload) {
        try {
            deliver(topic, payload)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Push to topic {} failed", topic, e)
        }
    }

    private suspend fun deliver(topic: String, payload: PushPayload) {
        val body = messageJson(topic, payload)
        for (attempt in 1..MAX_ATTEMPTS) {
            val response = post(body)
            val status = response.status
            if (status.isSuccess()) {
                log.info("Pushed to topic {}: {}", topic, payload)
                return
            }
            if (!status.isRetryable()) {
                log.error("FCM rejected the push to topic {} with HTTP {}: {}", topic, status.value, response.bodyExcerpt())
                return
            }
            if (attempt == MAX_ATTEMPTS) {
                log.error("Giving up on the push to topic {} after {} attempts, last answer HTTP {}", topic, attempt, status.value)
                return
            }
            val wait = RETRY_DELAYS[attempt - 1]
            log.warn("FCM answered HTTP {} for topic {}; retrying in {}", status.value, topic, wait)
            delay(wait)
        }
    }

    private suspend fun post(body: String): HttpResponse = http.post(sendUrl) {
        bearerAuth(tokens.token())
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private fun messageJson(topic: String, payload: PushPayload): String =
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
