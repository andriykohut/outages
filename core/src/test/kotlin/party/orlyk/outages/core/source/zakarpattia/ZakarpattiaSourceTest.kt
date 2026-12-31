package party.orlyk.outages.core.source.zakarpattia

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

/** The link of the sample, which was uploaded on 23 January 2026 at 21:03:04 in Kyiv. */
private const val SAMPLE = "/media/2026/01/6973c5e8ea070_GPV.png"

/** Links of pictures uploaded on 24 January at 00:10:04 and 00:20:04. */
private const val LATER = "/media/2026/01/6973f1bcea070_GPV.png"
private const val LATEST = "/media/2026/01/6973f414ea070_GPV.png"

class ZakarpattiaSourceTest {
    private val requested = mutableListOf<String>()
    private val userAgents = mutableSetOf<String?>()

    /** 00:30 in Kyiv on 24 January, which has not begun in UTC. */
    private var now = Instant.parse("2026-01-23T22:30:00Z")
    private var options: String? = options(SAMPLE, "")
    private var picture: (String) -> ByteArray? = { sample }

    private val source: ZakarpattiaSource =
        ZakarpattiaSource(
            HttpClient(
                MockEngine { request ->
                    requested += request.url.toString()
                    userAgents += request.headers[HttpHeaders.UserAgent]
                    val path = request.url.encodedPath
                    val body = if (path.startsWith("/media/")) picture(path) else options?.toByteArray()
                    if (body == null) respond("", HttpStatusCode.ServiceUnavailable) else respond(body, HttpStatusCode.OK)
                },
            ),
            "outages-server/test",
            object : Clock {
                override fun now(): Instant = this@ZakarpattiaSourceTest.now
            },
        )

    /** The operator's answer of 25 December 2026, with links in place of its empty values. */
    private fun options(
        today: String,
        tomorrow: String,
    ) = checkNotNull(ZakarpattiaSourceTest::class.java.getResource("/zakarpattia/options-2026-12-25.json"))
        .readText()
        .replace(""""pw_gpv_image_today","value":""""", """"pw_gpv_image_today","value":"$today"""")
        .replace(""""pw_gpv_image_tomorrow","value":""""", """"pw_gpv_image_tomorrow","value":"$tomorrow"""")

    private fun fetch() = runBlocking { source.fetchCurrent() }

    private fun drawing(day: String) = Drawing().apply { writeDay(day) }.png()

    @Test
    fun info() {
        assertEquals(
            SourceInfo("zakarpattia", "Закарпаттяобленерго", "Закарпатська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            ZakarpattiaSource.INFO,
        )
        assertEquals(ZakarpattiaSource.INFO, source.info)
    }

    @Test
    fun readsThePicturesOfTodayAndTomorrow() {
        options = options(SAMPLE, LATER)
        picture = { if (it == LATER) drawing("25.01.2026") else sample }

        val current = fetch()

        assertEquals(
            listOf(
                "https://api-outage-zakarpat-energy.inneti.net/api/options" +
                    "?option_key%5B%5D=pw_gpv_image_today&option_key%5B%5D=pw_gpv_image_tomorrow",
                "https://api-outage-zakarpat-energy.inneti.net$SAMPLE",
                "https://api-outage-zakarpat-energy.inneti.net$LATER",
            ),
            requested,
        )
        assertEquals(setOf<String?>("outages-server/test"), userAgents)
        assertEquals(emptyList(), current.parseFailures)
        val (today, tomorrow) = current.versions
        assertEquals("zakarpattia", today.sourceId)
        assertEquals(LocalDate(2026, 1, 24), today.date)
        assertEquals(LocalDateTime(2026, 1, 23, 21, 3, 4), today.publishedAt)
        assertEquals(SIX_QUEUES.toSet(), today.groups.keys)
        assertEquals(listOf(TimeRange(150, 360), TimeRange(570, 780), TimeRange(990, 1230)), today.groups["1.1"])
        assertEquals(LocalDate(2026, 1, 25), tomorrow.date)
        assertEquals(LocalDateTime(2026, 1, 24, 0, 10, 4), tomorrow.publishedAt)
    }

    @Test
    fun readsTheListInACollection() {
        options = """{"@type":"hydra:Collection","hydra:member":${options(SAMPLE, "")},"hydra:totalItems":2}"""

        val current = fetch()

        assertEquals(emptyList(), current.parseFailures)
        assertEquals(LocalDate(2026, 1, 24), current.versions.single().date)
    }

    @Test
    fun nothingIsPublished() {
        options = options("", "")

        val current = fetch()

        assertEquals(emptyList(), current.versions)
        assertEquals(emptyList(), current.parseFailures)
        assertEquals(1, requested.size)
    }

    @Test
    fun theDayInThePictureCountsAndNotItsPlace() {
        options = options(LATER, SAMPLE)
        picture = { if (it == LATER) drawing("25.01.2026") else sample }

        assertEquals(listOf(LocalDate(2026, 1, 24), LocalDate(2026, 1, 25)), fetch().versions.map { it.date })
    }

    @Test
    fun theNewestPictureOfADayCounts() {
        options = options(LATER, SAMPLE)

        assertEquals(LocalDateTime(2026, 1, 24, 0, 10, 4), fetch().versions.single().publishedAt)
    }

    @Test
    fun aPictureOfYesterdayIsLeftOut() {
        now = Instant.parse("2026-01-24T22:30:00Z")

        val current = fetch()

        assertEquals(emptyList(), current.versions)
        assertEquals(emptyList(), current.parseFailures)
    }

    @Test
    fun aPictureIsLoadedOnce() {
        val first = fetch()

        assertEquals(first, fetch())
        assertEquals(1, requested.count { "/media/" in it })

        options = options(LATER, "")
        fetch()
        assertTrue(requested.last().endsWith(LATER))
    }

    @Test
    fun aPictureThatIsNotUnderstoodDoesNotHoldBackTheOtherDay() {
        options = options(SAMPLE, LATER)
        picture = { if (it == SAMPLE) "<html></html>".toByteArray() else drawing("25.01.2026") }

        val current = fetch()

        assertEquals(listOf(LocalDate(2026, 1, 25)), current.versions.map { it.date })
        assertTrue(
            current.parseFailures
                .single()
                .message
                .orEmpty()
                .startsWith("$SAMPLE: "),
        )

        fetch()
        assertEquals(listOf(2, 1), listOf(SAMPLE, LATER).map { link -> requested.count { link in it } })
    }

    @Test
    fun rejectsADayThatDoesNotFitTheUpload() {
        options = options(SAMPLE, LATEST)
        for (day in listOf("23.01.2026", "26.01.2026", "24.01.2025")) {
            picture = { if (it == LATEST) drawing(day) else sample }

            val current = fetch()

            assertEquals(listOf(LocalDate(2026, 1, 24)), current.versions.map { it.date }, day)
            assertEquals(1, current.parseFailures.size, day)
        }
    }

    @Test
    fun rejectsOptionsThatAreNotInTheKnownForm() {
        for (answer in listOf(
            """[{"id":7}]""",
            """[{"optionKey":"pw_gpv_image_today","value":""}]""",
            options("https://example.com/6973c5e8ea070_GPV.png", ""),
            options("/media/2026/01/today_GPV.png", ""),
            options("/media/../api/6973c5e8ea070_GPV.png", ""),
        )) {
            options = answer
            val current = fetch()

            assertEquals(emptyList(), current.versions, answer)
            assertEquals(1, current.parseFailures.size, answer)
        }
        assertTrue(requested.none { "/media/" in it })
    }

    @Test
    fun aFailedRequestFailsTheFetch() {
        options = null
        assertFailsWith<SourceFetchException> { fetch() }
        for (answer in listOf(
            "<html>Just a moment...</html>",
            "{}",
            "[]",
            """{"@type":"hydra:Collection","hydra:member":[],"hydra:totalItems":0}""",
        )) {
            options = answer
            assertFailsWith<SourceFetchException>(answer) { fetch() }
        }
        options = options(SAMPLE, "")
        picture = { null }
        assertFailsWith<SourceFetchException> { fetch() }
        picture = { ByteArray((1 shl 20) + 1) }
        assertFailsWith<SourceFetchException> { fetch() }
    }
}
