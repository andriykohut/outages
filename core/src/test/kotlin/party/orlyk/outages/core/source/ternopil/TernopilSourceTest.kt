package party.orlyk.outages.core.source.ternopil

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.SourceFetchException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class TernopilSourceTest {
    private val requests = mutableListOf<HttpRequestData>()
    private var open = 0
    private var mostOpen = 0

    /** Starts at 00:20 on 15 December in Kyiv, when it is still the 14th in UTC, and moves on by a minute each time it is read. */
    private val clock =
        object : Clock {
            private var next = Instant.parse("2026-12-14T22:20:31.250Z")

            override fun now() = next.also { next += 1.minutes }
        }

    /** A source of [part] whose API answers with [answer] for a town; null is a 503. */
    private fun source(
        part: TernopilPart = TernopilSource.SOUTH,
        answer: (Int) -> String?,
    ): TernopilSource {
        val engine =
            MockEngine { request ->
                requests += request
                mostOpen = maxOf(mostOpen, ++open)
                yield()
                open--
                val body = answer(checkNotNull(request.url.parameters["time"]).toInt())
                if (body == null) {
                    respond("", HttpStatusCode.ServiceUnavailable)
                } else {
                    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/ld+json"))
                }
            }
        return TernopilSource(HttpClient(engine), "outages-server/test", clock, part)
    }

    private fun towns() = requests.map { checkNotNull(it.url.parameters["time"]).toInt() }

    /** The API's answer for [town] of [part]: a day on which its group has an outage from 08:00 to 10:00. */
    private fun regular(
        part: TernopilPart,
        town: Int,
    ): String {
        val group =
            part.towns.entries
                .single { town in it.value }
                .key
        return testAnswer(testDay(group + part.suffix to DAY_WITH_POWER.replaceRange(16, 20, "?##?")))
    }

    @Test
    fun parts() {
        assertEquals("ternopil", TernopilSource.MAIN.info.id)
        assertEquals(SIX_QUEUES, TernopilSource.MAIN.info.groups)
        assertEquals("ternopil-south", TernopilSource.SOUTH.info.id)
        assertEquals(listOf("1.1", "3.1", "4.2", "6.1", "6.2"), TernopilSource.SOUTH.info.groups)
        assertEquals(setOf(Capability.SCHEDULE), TernopilSource.SOUTH.info.capabilities)
        val towns = (TernopilSource.MAIN.towns.values + TernopilSource.SOUTH.towns.values).flatten()
        assertEquals(towns.distinct(), towns)
    }

    @Test
    fun asksForOneTownOfEachGroupOneAtATime() =
        runBlocking {
            for (part in listOf(TernopilSource.MAIN, TernopilSource.SOUTH)) {
                requests.clear()
                val current = source(part) { regular(part, it) }.fetchCurrent()

                assertEquals(part.towns.values.map { it.first() }, towns())
                assertEquals(1, mostOpen)
                assertEquals(1, requests.map { it.url.parameters["after"] to it.url.parameters["before"] }.distinct().size)
                assertEquals(emptyList(), current.parseFailures)
                val version = current.versions.single()
                assertEquals(part.info.id, version.sourceId)
                assertEquals(LocalDate(2026, 12, 15), version.date)
                assertEquals(part.info.groups.associateWith { listOf(TimeRange(480, 600)) }, version.groups)
            }
        }

    @Test
    fun aRequestNamesTheTownTwiceAndTheTime() {
        runBlocking { source { testAnswer(null) }.fetchCurrent() }

        val request = requests.single()
        assertEquals(
            "https://api-poweron.toe.com.ua/api/a_gpv_g?after=2026-12-14T00:20:31%2B00:00&before=2026-12-16T00:20:31%2B00:00&time=21261",
            request.url.toString(),
        )
        assertEquals("MjEyNjE=", request.headers["X-debug-key"])
        assertEquals("outages-server/test", request.headers[HttpHeaders.UserAgent])
    }

    @Test
    fun oneRequestWhenNothingIsPublished() =
        runBlocking {
            val current = source { testAnswer(null) }.fetchCurrent()

            assertEquals(1, requests.size)
            assertEquals(emptyList(), current.versions)
            assertEquals(emptyList(), current.parseFailures)
        }

    /** 21261 and 919 are the first towns of 1.1 and 6.1. */
    @Test
    fun aTownThatHasLeftItsGroupIsReplacedByTheNext() =
        runBlocking {
            val south = TernopilSource.SOUTH
            val moved = mapOf(21261 to testAnswer(), 919 to testAnswer(testDay("6.2#Пд" to DAY_WITH_POWER)))

            val current = source { moved[it] ?: regular(south, it) }.fetchCurrent()

            assertEquals(listOf(21261, 21230, 266, 21045, 919, 22075, 329), towns())
            assertEquals(emptyList(), current.parseFailures)
            assertEquals(
                south.info.groups.associateWith { listOf(TimeRange(480, 600)) },
                current.versions.single().groups,
            )
        }

    @Test
    fun aGroupWithoutTownsIsAParseFailure() =
        runBlocking {
            // The answer of a town that is in the main group of the same number, in no group, or said to have no days.
            for (answer in listOf(testAnswer(testDay("6.1" to DAY_WITH_POWER)), testAnswer(), testAnswer(null))) {
                val current = source { if (it in listOf(919, 22075)) answer else regular(TernopilSource.SOUTH, it) }.fetchCurrent()

                assertEquals(emptyList(), current.versions)
                assertTrue(
                    "6.1#Пд" in
                        current.parseFailures
                            .single()
                            .message
                            .orEmpty(),
                    "failures were: ${current.parseFailures}",
                )
            }
        }

    @Test
    fun aFailedRequestForAnyGroupIsAFetchError() {
        assertFailsWith<SourceFetchException> {
            runBlocking { source { if (it == 919) null else regular(TernopilSource.SOUTH, it) }.fetchCurrent() }
        }
    }

    @Test
    fun aBodyThatIsNotAJsonObjectIsAFetchError() {
        for (body in listOf("<html>Just a moment...</html>", "[]", "")) {
            assertFailsWith<SourceFetchException>(body) { runBlocking { source { body }.fetchCurrent() } }
        }
    }
}
