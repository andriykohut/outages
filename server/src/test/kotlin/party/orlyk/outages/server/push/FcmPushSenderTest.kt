@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.server.push

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import party.orlyk.outages.core.api.PushPayload
import party.orlyk.outages.core.api.PushType
import party.orlyk.outages.core.model.TimeRange
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class FcmPushSenderTest {
    private class FcmCall(
        val request: HttpRequestData,
        val body: JsonObject,
        val atMillis: Long,
    )

    private val account = TestServiceAccount.account
    private val topic = "loe-3.1"
    private val payload =
        PushPayload(
            type = PushType.SCHEDULE_CHANGED,
            sourceId = "loe",
            group = "3.1",
            date = LocalDate(2026, 12, 17),
            publishedAt = LocalDateTime(2026, 12, 16, 21, 32),
            ranges = listOf(TimeRange(360, 570), TimeRange(990, 1200)),
            previous = listOf(TimeRange(360, 570)),
        )

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val fcmCalls = mutableListOf<FcmCall>()
    private val firstFcmCall = CompletableDeferred<Unit>()
    private val fcmStatuses = ArrayDeque<HttpStatusCode>()
    private var transportErrors = 0
    private val tokenStatuses = ArrayDeque<HttpStatusCode>()
    private var tokenTransportErrors = 0
    private var tokenAnswerTime = Duration.ZERO
    private val tokenRequestTimes = mutableListOf<Long>()
    private var tokenRequests = 0

    private fun TestScope.sender(): FcmPushSender {
        val engine =
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = StandardTestDispatcher(testScheduler)
                    addHandler { request ->
                        if (request.url.host == "fcm.googleapis.com") {
                            val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                            fcmCalls += FcmCall(request, body, testScheduler.currentTime)
                            firstFcmCall.complete(Unit)
                            if (transportErrors > 0) {
                                transportErrors--
                                throw IOException("connection reset")
                            }
                            respond("{}", fcmStatuses.removeFirstOrNull() ?: HttpStatusCode.OK, jsonHeaders)
                        } else {
                            tokenRequestTimes += testScheduler.currentTime
                            delay(tokenAnswerTime)
                            if (tokenTransportErrors > 0) {
                                tokenTransportErrors--
                                throw IOException("connection reset")
                            }
                            val status = tokenStatuses.removeFirstOrNull() ?: HttpStatusCode.OK
                            if (status == HttpStatusCode.OK) {
                                respond(
                                    """{"access_token":"t${++tokenRequests}","expires_in":3600,"token_type":"Bearer"}""",
                                    status,
                                    jsonHeaders,
                                )
                            } else {
                                respond("""{"error":"server_error"}""", status, jsonHeaders)
                            }
                        }
                    }
                },
            )
        val http = HttpClient(engine)
        val tokens = GoogleAccessTokenProvider(http, account, TestClock(Instant.parse("2026-12-17T10:00:00Z")))
        return FcmPushSender(http, account, tokens)
    }

    @Test
    fun sendsDataMessageToTopic() =
        runTest {
            sender().send(topic, payload)

            val call = fcmCalls.single()
            assertEquals(HttpMethod.Post, call.request.method)
            assertEquals("/v1/projects/test-project/messages:send", call.request.url.encodedPath)
            assertEquals("Bearer t1", call.request.headers[HttpHeaders.Authorization])
            assertEquals(
                ContentType.Application.Json,
                call.request.body.contentType
                    ?.withoutParameters(),
            )
            val message = call.body.getValue("message").jsonObject
            assertEquals(setOf("topic", "data", "android"), message.keys)
            assertEquals("loe-3.1", message.getValue("topic").jsonPrimitive.content)
            val data = message.getValue("data").jsonObject.mapValues { it.value.jsonPrimitive.content }
            assertEquals(setOf("payload"), data.keys)
            assertEquals(payload, PushPayload.fromData(data))
            val android = message.getValue("android").jsonObject
            assertEquals("high", android.getValue("priority").jsonPrimitive.content)
            assertEquals("21600s", android.getValue("ttl").jsonPrimitive.content)
        }

    @Test
    fun retriesOn429ThenSucceeds() =
        runTest {
            fcmStatuses += HttpStatusCode.TooManyRequests

            sender().send(topic, payload)

            assertEquals(2, fcmCalls.size)
            assertEquals(60_000, fcmCalls[1].atMillis - fcmCalls[0].atMillis)
        }

    @Test
    fun givesUpAfterThreeAttempts() =
        runTest {
            repeat(3) { fcmStatuses += HttpStatusCode.ServiceUnavailable }

            sender().send(topic, payload)

            assertEquals(3, fcmCalls.size)
            assertEquals(60_000, fcmCalls[1].atMillis - fcmCalls[0].atMillis)
            assertEquals(120_000, fcmCalls[2].atMillis - fcmCalls[1].atMillis)
        }

    @Test
    fun doesNotRetryOn400() =
        runTest {
            fcmStatuses += HttpStatusCode.BadRequest

            sender().send(topic, payload)

            assertEquals(1, fcmCalls.size)
        }

    @Test
    fun retriesOnTransportErrorThenSucceeds() =
        runTest {
            transportErrors = 1

            sender().send(topic, payload)

            assertEquals(2, fcmCalls.size)
            assertEquals(60_000, fcmCalls[1].atMillis - fcmCalls[0].atMillis)
        }

    @Test
    fun givesUpAfterThreeTransportErrors() =
        runTest {
            transportErrors = 3

            sender().send(topic, payload)

            assertEquals(3, fcmCalls.size)
            assertEquals(60_000, fcmCalls[1].atMillis - fcmCalls[0].atMillis)
            assertEquals(120_000, fcmCalls[2].atMillis - fcmCalls[1].atMillis)
        }

    @Test
    fun refreshesTokenAndRetriesAtOnceOn401() =
        runTest {
            fcmStatuses += HttpStatusCode.Unauthorized

            sender().send(topic, payload)

            assertEquals(2, tokenRequests)
            assertEquals(listOf("Bearer t1", "Bearer t2"), fcmCalls.map { it.request.headers[HttpHeaders.Authorization] })
            assertEquals(0, fcmCalls[1].atMillis - fcmCalls[0].atMillis)
        }

    @Test
    fun givesUpOnSecond401() =
        runTest {
            repeat(2) { fcmStatuses += HttpStatusCode.Unauthorized }

            sender().send(topic, payload)

            assertEquals(2, tokenRequests)
            assertEquals(2, fcmCalls.size)
        }

    @Test
    fun tokenRefreshDoesNotUseUpTheRetrySchedule() =
        runTest {
            fcmStatuses += HttpStatusCode.Unauthorized
            repeat(2) { fcmStatuses += HttpStatusCode.ServiceUnavailable }

            sender().send(topic, payload)

            assertEquals(listOf(0L, 0L, 60_000L, 180_000L), fcmCalls.map { it.atMillis })
        }

    @Test
    fun retriesTokenEndpointErrorOnTheSameSchedule() =
        runTest {
            tokenStatuses += HttpStatusCode.ServiceUnavailable

            sender().send(topic, payload)

            assertEquals(listOf(0L, 60_000L), tokenRequestTimes)
            assertEquals(listOf(60_000L), fcmCalls.map { it.atMillis })
        }

    @Test
    fun retriesTokenEndpointTransportError() =
        runTest {
            tokenTransportErrors = 1

            sender().send(topic, payload)

            assertEquals(listOf(0L, 60_000L), tokenRequestTimes)
            assertEquals(listOf(60_000L), fcmCalls.map { it.atMillis })
        }

    @Test
    fun givesUpAfterThreeTokenFailuresWithoutCallingFcm() =
        runTest {
            repeat(3) { tokenStatuses += HttpStatusCode.InternalServerError }

            sender().send(topic, payload)

            assertEquals(listOf(0L, 60_000L, 180_000L), tokenRequestTimes)
            assertTrue(fcmCalls.isEmpty())
        }

    @Test
    fun tokenRefusalIsFinal() =
        runTest {
            tokenStatuses += HttpStatusCode.BadRequest

            sender().send(topic, payload)

            assertEquals(listOf(0L), tokenRequestTimes)
            assertTrue(fcmCalls.isEmpty())
        }

    @Test
    fun tokenAndFcmFailuresShareTheThreeAttempts() =
        runTest {
            tokenStatuses += HttpStatusCode.ServiceUnavailable
            repeat(2) { fcmStatuses += HttpStatusCode.ServiceUnavailable }

            sender().send(topic, payload)

            assertEquals(listOf(60_000L, 180_000L), fcmCalls.map { it.atMillis })
        }

    @Test
    fun simultaneousPushesShareAFailedTokenRequest() =
        runTest {
            tokenAnswerTime = 10.seconds
            tokenTransportErrors = Int.MAX_VALUE
            val sender = sender()

            List(12) { launch { sender.send(topic, payload) } }.joinAll()

            assertEquals(listOf(0L, 70_000L, 200_000L), tokenRequestTimes)
            assertEquals(210_000, currentTime)
        }

    @Test
    fun simultaneousPushesReplaceARefusedTokenOnce() =
        runTest {
            repeat(12) { fcmStatuses += HttpStatusCode.Unauthorized }
            val sender = sender()

            List(12) { launch { sender.send(topic, payload) } }.joinAll()

            assertEquals(2, tokenRequests)
            assertEquals(24, fcmCalls.size)
        }

    @Test
    fun cancellationPropagates() =
        runTest {
            repeat(3) { fcmStatuses += HttpStatusCode.ServiceUnavailable }
            val sender = sender()
            val outcome = mutableListOf<String>()

            val job =
                launch {
                    try {
                        sender.send(topic, payload)
                        outcome += "returned"
                    } catch (e: CancellationException) {
                        outcome += "cancelled"
                        throw e
                    }
                }
            firstFcmCall.await()
            job.cancelAndJoin()

            assertEquals(listOf("cancelled"), outcome)
        }
}
