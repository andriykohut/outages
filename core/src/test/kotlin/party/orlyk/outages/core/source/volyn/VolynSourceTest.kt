package party.orlyk.outages.core.source.volyn

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class VolynSourceTest {
    private val requested = mutableListOf<String>()
    private val userAgents = mutableSetOf<String?>()

    /** 00:30 in Kyiv on 24 December, which has not begun in UTC. */
    private val now = Instant.parse("2026-12-23T22:30:00Z")
    private var pictures: String? = null
    private var picture: (String) -> ByteArray? = { sample }

    private val source: VolynSource =
        VolynSource(
            HttpClient(
                MockEngine { request ->
                    requested += request.url.toString()
                    userAgents += request.headers[HttpHeaders.UserAgent]
                    val path = request.url.encodedPath
                    val body = if (path.startsWith("/media/")) picture(path) else pictures?.toByteArray()
                    if (body == null) respond("", HttpStatusCode.ServiceUnavailable) else respond(body, HttpStatusCode.OK)
                },
            ),
            "outages-server/test",
            object : Clock {
                override fun now(): Instant = this@VolynSourceTest.now
            },
        )

    private fun entry(
        id: Int,
        date: String = "2026-12-24T00:00:00+00:00",
        link: String = "/media/2026/12/${id}_GPV.png",
        uploaded: String = "2026-12-24T17:52:41+00:00",
    ) = """{"id":$id,"dateGraph":"$date","imageUrl":{"contentUrl":"$link","uploadTimestamp":"$uploaded"}}"""

    private fun fetch() = runBlocking { source.fetchCurrent() }

    @Test
    fun info() {
        assertEquals(
            SourceInfo("volyn", "Волиньобленерго", "Волинська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            VolynSource.INFO,
        )
        assertEquals(VolynSource.INFO, source.info)
    }

    @Test
    fun readsTheNewestPicturesOfTodayAndTomorrow() {
        pictures = checkNotNull(javaClass.getResource("/volyn/pictures-2026-12-24.json")).readText()
        // Tomorrow has one more half hour, the first one of group 1.1.
        val changed = Drawing().apply { paint(176..237, 420..476, NO_POWER) }.png()
        picture = { if ("6b2d5be99d707" in it) changed else sample }

        val current = fetch()

        assertEquals(
            listOf(
                "https://api-voe-poweron.inneti.net/api/archive_gpv_graphs",
                "https://api-voe-poweron.inneti.net/media/2026/12/6b2c225e2d660_GPV.png",
                "https://api-voe-poweron.inneti.net/media/2026/12/6b2d5be99d707_GPV.png",
            ),
            requested,
        )
        assertEquals(setOf<String?>("outages-server/test"), userAgents)
        assertEquals(emptyList(), current.parseFailures)
        val (today, tomorrow) = current.versions
        assertEquals("volyn", today.sourceId)
        assertEquals(LocalDate(2026, 12, 24), today.date)
        assertEquals(LocalDateTime(2026, 12, 23, 21, 34, 54), today.publishedAt)
        assertEquals(SIX_QUEUES.toSet(), today.groups.keys)
        assertEquals(listOf(TimeRange(810, 1020)), today.groups["3.1"])
        assertEquals(listOf(TimeRange(630, 810), TimeRange(1020, 1230)), today.groups["1.1"])
        assertEquals(LocalDate(2026, 12, 25), tomorrow.date)
        assertEquals(listOf(TimeRange(0, 30), TimeRange(630, 810), TimeRange(1020, 1230)), tomorrow.groups["1.1"])
        assertEquals(LocalDateTime(2026, 12, 24, 19, 52, 41), tomorrow.publishedAt)
    }

    @Test
    fun theNewestPictureOfADayCounts() {
        pictures = "[${entry(7)},${entry(9, uploaded = "2026-12-24T17:00:00+00:00")},${entry(8)}]"

        val version = fetch().versions.single()

        assertEquals(LocalDateTime(2026, 12, 24, 19, 0), version.publishedAt)
        assertTrue(requested.last().endsWith("/9_GPV.png"))
        assertEquals(2, requested.size)
    }

    @Test
    fun aPictureIsLoadedOnce() {
        pictures = "[${entry(7)}]"
        val first = fetch()

        assertEquals(first, fetch())
        assertEquals(1, requested.count { "/media/" in it })

        pictures = "[${entry(8)},${entry(7)}]"
        fetch()
        assertTrue(requested.last().endsWith("/8_GPV.png"))
    }

    @Test
    fun nothingIsPublishedForTodayOrTomorrow() {
        pictures = "[${entry(7, date = "2026-12-26T00:00:00+00:00")},${entry(6, date = "2026-12-23T00:00:00+00:00")}]"

        val current = fetch()

        assertEquals(emptyList(), current.versions)
        assertEquals(emptyList(), current.parseFailures)
        assertEquals(1, requested.size)
    }

    @Test
    fun aPictureThatIsNotUnderstoodDoesNotHoldBackTheOtherDay() {
        pictures = "[${entry(8, date = "2026-12-25T00:00:00+00:00")},${entry(7)},${entry(6)}]"
        picture = { if ("/7_" in it) "<html></html>".toByteArray() else sample }

        val current = fetch()

        assertEquals(listOf(LocalDate(2026, 12, 25)), current.versions.map { it.date })
        assertTrue(
            current.parseFailures
                .single()
                .message
                .orEmpty()
                .startsWith("2026-12-24: "),
        )

        fetch()
        assertEquals(listOf(2, 1), listOf("/7_", "/8_").map { link -> requested.count { link in it } })
    }

    @Test
    fun rejectsAListThatIsNotInTheKnownForm() {
        for (list in listOf(
            """[{"id":7}]""",
            "[${entry(7, date = "24.12.2026")}]",
            "[${entry(7, date = "2026-12-24T12:00:00+00:00")}]",
            "[${entry(7, uploaded = "сьогодні")}]",
            "[${entry(7, link = "https://example.com/7_GPV.png")}]",
            "[${entry(7, link = "/media/../api/options")}]",
        )) {
            pictures = list
            val current = fetch()

            assertEquals(emptyList(), current.versions, list)
            assertEquals(1, current.parseFailures.size, list)
        }
        assertTrue(requested.none { "/media/" in it })
    }

    @Test
    fun aFailedRequestFailsTheFetch() {
        pictures = null
        assertFailsWith<SourceFetchException> { fetch() }
        pictures = "[]"
        assertFailsWith<SourceFetchException> { fetch() }
        pictures = "<html>Just a moment...</html>"
        assertFailsWith<SourceFetchException> { fetch() }
        pictures = "[${entry(7)}]"
        picture = { null }
        assertFailsWith<SourceFetchException> { fetch() }
        picture = { ByteArray((1 shl 20) + 1) }
        assertFailsWith<SourceFetchException> { fetch() }
    }
}
