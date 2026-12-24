package party.orlyk.outages.core.source.cherkasy

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.SourceRateLimitedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

private const val LIST = "main"
private const val UPDATE_17 = "onovleno-hrafik-pohodynnykh-vidklyuchen-hpv-na-17-hrudnya-4"
private const val FIRST_18 = "hrafik-pohodynnykh-vidklyuchen-hpv-na-18-hrudnya"

/** The update of the evening before, which replaced the first post for the 17th, and the updates of the 17th before the newest. */
private val EARLIER_17 = listOf("", "-1", "-2", "-3").map { "onovleno-hrafik-pohodynnykh-vidklyuchen-hpv-na-17-hrudnya$it" }

class CherkasySourceTest {
    private val requested = mutableListOf<String>()
    private val userAgents = mutableSetOf<String?>()

    private fun resource(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/cherkasy/$name")) { "missing test resource $name" }
            .use { it.readBytes().toString(Charsets.UTF_8) }

    /** A source whose site answers with [pages], by the last part of the path, and 404 for any other path. */
    private fun source(
        pages: Map<String, String>,
        now: String = "2026-12-17T20:10:00Z",
        status: HttpStatusCode = HttpStatusCode.OK,
    ): CherkasySource {
        val engine =
            MockEngine { request ->
                requested += request.url.toString()
                userAgents += request.headers[HttpHeaders.UserAgent]
                val body = pages[request.url.encodedPath.substringAfterLast('/')]
                if (body == null) {
                    respond("", HttpStatusCode.NotFound)
                } else {
                    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        val clock =
            object : Clock {
                override fun now() = Instant.parse(now)
            }
        return CherkasySource(HttpClient(engine), "outages-server/test", clock)
    }

    /** A post with [hours] for every group. */
    private fun post(hours: String) = """{"data":{"content":"${SIX_QUEUES.joinToString("") { "<p>$it $hours</p>" }}"}}"""

    private val samples =
        mapOf(
            LIST to resource("posts-2026-12-17.json"),
            UPDATE_17 to resource("post-17-update.json"),
            FIRST_18 to resource("post-18-first.json"),
        ) + EARLIER_17.associateWith { post("22:00 - 24:00") }

    private fun entry(
        title: String,
        slug: String,
        publishedAt: String,
    ) = """{"title":"$title","slug":"$slug","publishedAt":"$publishedAt"}"""

    private fun list(vararg entries: String) = """{"success":true,"data":[${entries.joinToString()}]}"""

    /** The sample list with [entry] as its newest post. */
    private fun samplesWith(entry: String) =
        samples + (LIST to samples.getValue(LIST).replaceFirst(Regex("\"data\": \\["), "\"data\": [$entry,"))

    @Test
    fun info() {
        assertEquals(
            SourceInfo("cherkasy", "Черкасиобленерго", "Черкаська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            CherkasySource.INFO,
        )
        assertEquals(CherkasySource.INFO, source(samples).info)
    }

    @Test
    fun readsTheNewestPostOfTodayAndOfTomorrow() =
        runBlocking {
            val current = source(samples).fetchCurrent()

            val base = "https://www.cherkasyoblenergo.com/api/v1/posts"
            assertEquals(
                listOf("main?lang=uk&limit=40", "$UPDATE_17?lang=uk") + EARLIER_17.map { "$it?lang=uk" } + "$FIRST_18?lang=uk",
                requested.map { it.removePrefix("$base/") },
            )
            assertEquals(setOf<String?>("outages-server/test"), userAgents)
            assertEquals(emptyList(), current.parseFailures)
            assertEquals(
                listOf(
                    LocalDate(2026, 12, 17) to LocalDateTime(2026, 12, 17, 21, 55),
                    LocalDate(2026, 12, 18) to LocalDateTime(2026, 12, 17, 22, 7),
                ),
                current.versions.map { it.date to it.publishedAt },
            )
            // The first is an update, which may leave groups out.
            assertEquals(emptyList(), current.versions[0].groups["1.1"])
            assertEquals(listOf(TimeRange(1320, 1440)), current.versions[0].groups["2.1"])
        }

    @Test
    fun anUpdateKeepsThePastHoursOfTheEarlierPosts() =
        runBlocking {
            val (beforeTheDay, at0619, at0854, at1142) = EARLIER_17
            val pages =
                samples +
                    mapOf(
                        beforeTheDay to post("00:00 - 02:00, 04:00 - 07:00, 09:00 - 13:00"),
                        at0619 to post("09:00 - 13:00"),
                        at0854 to post("10:00 - 13:00, 21:00 - 24:00"),
                        at1142 to post("10:00 - 13:00, 21:00 - 24:00"),
                    )

            val today = source(pages).fetchCurrent().versions[0]

            assertEquals(LocalDateTime(2026, 12, 17, 21, 55), today.publishedAt)
            val past = listOf(TimeRange(0, 120), TimeRange(240, 379), TimeRange(600, 780))
            // The newest post leaves out 1.1 and has 22:00 - 24:00 for 2.1.
            assertEquals(past + TimeRange(1260, 1315), today.groups["1.1"])
            assertEquals(past + TimeRange(1320, 1440), today.groups["2.1"])
        }

    @Test
    fun earlierPostsAreRequestedOnce() =
        runBlocking {
            val source = source(samples)
            val first = source.fetchCurrent()
            requested.clear()

            assertEquals(first, source.fetchCurrent())
            assertEquals(3, requested.size)
        }

    @Test
    fun anEarlierPostThatDoesNotParseIsLeftOut() =
        runBlocking {
            val pages = samples + (EARLIER_17.last() to post("later")) + (EARLIER_17.first() to post("00:00 - 02:00"))

            val current = source(pages).fetchCurrent()

            assertEquals(emptyList(), current.parseFailures)
            assertEquals(listOf(TimeRange(0, 120)), current.versions[0].groups["1.1"]?.take(1))
        }

    @Test
    fun aNewFirstPostReplacesTheDay() =
        runBlocking {
            val title = "Графік погодинних відключень (ГПВ) на 17 грудня"
            val pages = samplesWith(entry(title, "again", "2026-12-17T22:08:00")) + ("again" to post("23:00 - 24:00"))

            val today = source(pages).fetchCurrent().versions[0]

            assertEquals(SIX_QUEUES.associateWith { listOf(TimeRange(1380, 1440)) }, today.groups)
            assertEquals(3, requested.size)
        }

    @Test
    fun aPostOfNewYearsEveForTheFirstOfJanuaryIsForNextYear() =
        runBlocking {
            val pages =
                mapOf(
                    LIST to list(entry("Графік погодинних відключень (ГПВ) на 1 січня", "new-year", "2026-12-31T21:40:00")),
                    "new-year" to resource("post-18-first.json").replace("18 грудня", "1 січня"),
                )

            val current = source(pages, now = "2026-12-31T20:00:00Z").fetchCurrent()

            assertEquals(listOf(LocalDate(2027, 1, 1)), current.versions.map { it.date })
        }

    @Test
    fun aNewerPostWithAnUnknownTitleIsAParseFailureForItsDayOnly() =
        runBlocking {
            val pages = samplesWith(entry("Зміни у графіку погодинних відключень на 17 грудня", "zminy", "2026-12-17T22:08:00"))

            val current = source(pages).fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 18)), current.versions.map { it.date })
            assertTrue(
                "Зміни у графіку" in
                    current.parseFailures
                        .single()
                        .message
                        .orEmpty(),
            )
        }

    @Test
    fun aNewerScheduleWithoutADayWeCanReadIsAParseFailure() {
        for (day in listOf("17 груня", "17.12.2026", "17 та 18 грудня", "16 грудня")) {
            val title = "Оновлено графік погодинних відключень (ГПВ) на $day"

            val current = runBlocking { source(samplesWith(entry(title, "x", "2026-12-17T22:08:00"))).fetchCurrent() }

            assertEquals(listOf(LocalDate(2026, 12, 17), LocalDate(2026, 12, 18)), current.versions.map { it.date }, day)
            assertTrue(
                title in
                    current.parseFailures
                        .single()
                        .message
                        .orEmpty(),
                day,
            )
        }
    }

    @Test
    fun aScheduleWithoutADayIsNoFailureOnceItIsOutOfDate() {
        val title = "Графік погодинних відключень (ГПВ) на 17 груня"

        val replaced = runBlocking { source(samplesWith(entry(title, "x", "2026-12-17T10:00:00"))).fetchCurrent() }
        val daysAgo = runBlocking { source(samples + (LIST to list(entry(title, "x", "2026-12-14T10:00:00")))).fetchCurrent() }

        assertEquals(emptyList(), replaced.parseFailures)
        assertEquals(emptyList(), daysAgo.parseFailures)
    }

    @Test
    fun aPostThatDoesNotParseIsAParseFailureForItsDayOnly() =
        runBlocking {
            val current = source(samples + (UPDATE_17 to """{"data":{"content":"<p>1.1 later</p>"}}""")).fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 18)), current.versions.map { it.date })
            assertEquals(1, current.parseFailures.size)
        }

    @Test
    fun aSlugThatIsNotOneIsNeverRequested() =
        runBlocking {
            val title = "Оновлено графік погодинних відключень (ГПВ) на 17 грудня"

            val current = source(samplesWith(entry(title, "../admin", "2026-12-17T22:08:00"))).fetchCurrent()

            assertEquals(1, current.parseFailures.size)
            assertEquals(2, requested.size)
            assertTrue(requested.none { "admin" in it })
        }

    @Test
    fun noPostForTodayOrTomorrowGivesNothing() =
        runBlocking {
            val current = source(samples, now = "2026-12-19T10:00:00Z").fetchCurrent()

            assertEquals(emptyList(), current.versions)
            assertEquals(emptyList(), current.parseFailures)
            assertEquals(1, requested.size)
        }

    @Test
    fun aPublicationTimeThatIsNotOneIsAParseFailure() =
        runBlocking {
            val title = "Графік погодинних відключень (ГПВ) на 17 грудня"

            val current = source(samplesWith(entry(title, "x", "17.12.2026"))).fetchCurrent()

            assertTrue(
                "17.12.2026" in
                    current.parseFailures
                        .single()
                        .message
                        .orEmpty(),
            )
        }

    @Test
    fun aBodyThatIsNotTheExpectedJsonIsAFetchError() {
        for (body in listOf("<html>Just a moment...</html>", "[]", "{}", "")) {
            assertFailsWith<SourceFetchException>(body) { runBlocking { source(samples + (LIST to body)).fetchCurrent() } }
            assertFailsWith<SourceFetchException>(body) { runBlocking { source(samples + (UPDATE_17 to body)).fetchCurrent() } }
        }
    }

    /** The site always has older posts. */
    @Test
    fun anEmptyListIsAFetchError() {
        assertFailsWith<SourceFetchException> { runBlocking { source(samples + (LIST to list())).fetchCurrent() } }
    }

    @Test
    fun rateLimitedOn429() {
        assertFailsWith<SourceRateLimitedException> {
            runBlocking { source(samples, status = HttpStatusCode.TooManyRequests).fetchCurrent() }
        }
    }
}
