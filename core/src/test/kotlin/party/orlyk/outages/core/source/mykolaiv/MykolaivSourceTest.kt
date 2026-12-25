package party.orlyk.outages.core.source.mykolaiv

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MykolaivSourceTest {
    private val requested = mutableListOf<String>()
    private val userAgents = mutableSetOf<String?>()
    private var open = 0
    private var mostOpen = 0

    private val answers =
        mapOf(
            "/api/v2/schedule/active" to resource("active-2026-12-25.json"),
            "/api/outage-queue/by-type/3" to resource("queues.json"),
            "/api/schedule/time-series" to resource("time-series.json"),
        )

    private fun resource(name: String): String = checkNotNull(javaClass.getResource("/mykolaiv/$name")).readText()

    /** A source whose API gives the operator's real answers, except for the paths in [changed]; null is a 503. */
    private fun source(changed: Map<String, String?> = emptyMap()): MykolaivSource {
        val engine =
            MockEngine { request ->
                requested += request.url.toString()
                userAgents += request.headers[HttpHeaders.UserAgent]
                mostOpen = maxOf(mostOpen, ++open)
                yield()
                open--
                val body = (answers + changed).getValue(request.url.encodedPath)
                if (body == null) {
                    respond("", HttpStatusCode.ServiceUnavailable)
                } else {
                    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        return MykolaivSource(HttpClient(engine), "outages-server/test")
    }

    @Test
    fun info() {
        assertEquals(
            SourceInfo("mykolaiv", "Миколаївобленерго", "Миколаївська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            MykolaivSource.INFO,
        )
        assertEquals(MykolaivSource.INFO, source().info)
    }

    @Test
    fun readsTheScheduleAndItsTwoListsOneAtATime() =
        runBlocking {
            val current = source().fetchCurrent()

            assertEquals(answers.keys.map { "https://off.energy.mk.ua$it" }, requested)
            assertEquals(setOf<String?>("outages-server/test"), userAgents)
            assertEquals(1, mostOpen)
            assertEquals(listOf(LocalDate(2026, 12, 25)), current.versions.map { it.date })
            assertEquals(emptyList(), current.parseFailures)
        }

    @Test
    fun oneRequestWhenNothingIsPublished() =
        runBlocking {
            val current = source(mapOf("/api/v2/schedule/active" to "[]")).fetchCurrent()

            assertEquals(1, requested.size)
            assertEquals(emptyList(), current.versions)
            assertEquals(emptyList(), current.parseFailures)
        }

    @Test
    fun aFailedRequestIsAFetchError() {
        for (path in answers.keys) {
            assertFailsWith<SourceFetchException>(path) { runBlocking { source(mapOf(path to null)).fetchCurrent() } }
        }
    }

    @Test
    fun aBodyThatIsNotAJsonArrayIsAFetchError() {
        for (body in listOf("<html>Just a moment...</html>", "{}", "")) {
            assertFailsWith<SourceFetchException>(body) {
                runBlocking { source(mapOf("/api/v2/schedule/active" to body)).fetchCurrent() }
            }
        }
    }

    @Test
    fun aListThatIsNotUnderstoodIsAParseFailure() =
        runBlocking {
            val current = source(mapOf("/api/outage-queue/by-type/3" to "[]")).fetchCurrent()

            assertEquals(emptyList(), current.versions)
            assertEquals(1, current.parseFailures.size)
        }
}
