package party.orlyk.outages.core.source.prykarpattia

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

class PrykarpattiaSourceTest {
    private val requested = mutableListOf<String>()
    private val userAgents = mutableSetOf<String?>()
    private var open = 0
    private var mostOpen = 0

    /** A source whose API gives [answer] for a group; null is a 503. */
    private fun source(answer: (String) -> String?): PrykarpattiaSource {
        val engine =
            MockEngine { request ->
                requested += request.url.toString()
                userAgents += request.headers[HttpHeaders.UserAgent]
                mostOpen = maxOf(mostOpen, ++open)
                yield()
                open--
                val body = answer(checkNotNull(request.url.parameters["queue"]))
                if (body == null) {
                    respond("", HttpStatusCode.ServiceUnavailable)
                } else {
                    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        return PrykarpattiaSource(HttpClient(engine), "outages-server/test")
    }

    private fun day(
        group: String,
        ranges: String = "",
    ) = """[{"eventDate":"17.12.2026","queues":{"$group":[$ranges]},"createdAt":"16.12.2026 21:20","scheduleApprovedSince":null}]"""

    @Test
    fun info() {
        assertEquals(
            SourceInfo("prykarpattia", "Прикарпаттяобленерго", "Івано-Франківська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            PrykarpattiaSource.INFO,
        )
        assertEquals(PrykarpattiaSource.INFO, source { "[]" }.info)
    }

    @Test
    fun asksForEveryGroupOneAtATime() =
        runBlocking {
            val current = source { day(it) }.fetchCurrent()

            assertEquals(SIX_QUEUES.map { "https://be-svitlo.oe.if.ua/schedule-by-queue?queue=$it" }, requested)
            assertEquals(setOf<String?>("outages-server/test"), userAgents)
            assertEquals(1, mostOpen)
            assertEquals(listOf(LocalDate(2026, 12, 17)), current.versions.map { it.date })
            assertEquals(12, current.versions[0].groups.size)
            assertEquals(emptyList(), current.parseFailures)
        }

    @Test
    fun oneRequestWhenNothingIsPublished() =
        runBlocking {
            val current = source { "[]" }.fetchCurrent()

            assertEquals(1, requested.size)
            assertEquals(emptyList(), current.versions)
            assertEquals(emptyList(), current.parseFailures)
        }

    @Test
    fun aFailedRequestForAnyGroupIsAFetchError() {
        assertFailsWith<SourceFetchException> { runBlocking { source { if (it == "3.2") null else day(it) }.fetchCurrent() } }
    }

    @Test
    fun aBodyThatIsNotAJsonArrayIsAFetchError() {
        for (body in listOf("<html>Just a moment...</html>", "{}", "Unavailable", "")) {
            assertFailsWith<SourceFetchException>(body) { runBlocking { source { body }.fetchCurrent() } }
        }
    }

    @Test
    fun answersThatDoNotParseAreOneParseFailure() =
        runBlocking {
            val range = """{"from":"10:00","to":"12:00","status":2}"""

            val current = source { day(it, range) }.fetchCurrent()

            assertEquals(emptyList(), current.versions)
            assertEquals(1, current.parseFailures.size)
        }
}
