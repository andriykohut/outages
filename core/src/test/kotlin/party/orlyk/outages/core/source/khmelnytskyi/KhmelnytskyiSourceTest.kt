package party.orlyk.outages.core.source.khmelnytskyi

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.readMalformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class KhmelnytskyiSourceTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun sample(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/khmelnytskyi/$name")).use { it.readBytes().toString(Charsets.UTF_8) }

    private val list = sample("news-2026-12-24.html")

    /** A news list with a post for each title, link and date. */
    private fun news(vararg posts: Triple<String, String, String>): String =
        posts.joinToString("", "<html><body>", "</body></html>") { (title, link, date) ->
            "<article class=\"item\"><div class=\"heading\"> <a href=\"$link\">$title</a></div>" +
                "<span><i class=\"fa fa-calendar\"></i> $date</span></article>"
        }

    private fun postFor(day: String): String =
        "<div class=\"post\"><p>За розпорядженням НЕК «Укренерго» $day на Хмельниччині будуть застосовані графіки.</p>" +
            "<p>Години відсутності електроенергії:</p><p>Підчерга 1.1 – 10:00-12:00.</p></div><div class=\"page__arrows-wrapper\"></div>"

    private fun fetch(
        now: String,
        news: String,
        posts: Map<String, String>,
    ): CurrentResult {
        val engine =
            MockEngine { request ->
                requests += request
                val body = if (request.url.encodedPath == "/post/novini-kompaniji") news else posts[request.url.encodedPath]
                val headers = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8")
                if (body == null) respond("", HttpStatusCode.NotFound, headers) else respond(body, HttpStatusCode.OK, headers)
            }
        val clock =
            object : Clock {
                override fun now(): Instant = Instant.parse(now)
            }
        return runBlocking { KhmelnytskyiSource(HttpClient(engine), "outages-server/test", clock).fetchCurrent() }
    }

    private fun paths(): List<String> = requests.map { it.url.toString().removePrefix("https://hoe.com.ua") }

    @Test
    fun info() {
        assertEquals(
            SourceInfo("khmelnytskyi", "Хмельницькобленерго", "Хмельницька область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            KhmelnytskyiSource.INFO,
        )
    }

    @Test
    fun readsThePostsOfTodayAndTomorrow() {
        val posts =
            mapOf(
                "/post/prognoz-gpv-na-23-grudnja.html" to postFor("23.12.2026 р."),
                "/post/prognoz-gpv-na-24-grudnja.html" to sample("post-24.html"),
            )
        val result = fetch("2026-12-23T19:00:00Z", list, posts)

        assertEquals(emptyList(), result.parseFailures)
        assertEquals(listOf(LocalDate(2026, 12, 23), LocalDate(2026, 12, 24)), result.versions.map { it.date })
        assertEquals(LocalDateTime(2026, 12, 23, 0, 0), result.versions.last().publishedAt)
        assertEquals(
            listOf("/post/novini-kompaniji", "/post/prognoz-gpv-na-23-grudnja.html", "/post/prognoz-gpv-na-24-grudnja.html"),
            paths(),
        )
        assertEquals(setOf("outages-server/test"), requests.map { it.headers[HttpHeaders.UserAgent] }.toSet())
        assertEquals(setOf("text/html"), requests.map { it.headers[HttpHeaders.Accept] }.toSet())
    }

    @Test
    fun aDayWithoutAPostIsLeftOut() {
        val result = fetch("2026-12-24T08:00:00Z", list, mapOf("/post/prognoz-gpv-na-24-grudnja.html" to sample("post-24.html")))

        assertEquals(listOf(LocalDate(2026, 12, 24)), result.versions.map { it.date })
        assertEquals(emptyList(), result.parseFailures)
        assertEquals(2, requests.size)
    }

    @Test
    fun readsTheTitlesSeen() {
        val titles =
            listOf(
                "Прогноз ГПВ на 24 грудня",
                "Погодинні відключення на 24 грудня",
                "Прогноз ГПВ на 24 грудня (ОНОВЛЕНО, 11:00)",
                "Прогноз ГПВ на 24 грудня (ОНОВЛЕНО 23:45)",
                "Прогноз ГПВ на 24 грудня (ОНОВЛЕННЯ, 21:45)",
                "Погодинні відключення на 24 грудня (ОНОВЛЕНО)",
                "Прогноз обмежень на 24 грудня",
                "Прогноз обмежень на 24 грудня (ОНОВЛЕНО, 11:00)",
            )
        for (title in titles) {
            val news = news(Triple(title, "/post/a.html", "23 Гру 2026"))
            val result = fetch("2026-12-24T08:00:00Z", news, mapOf("/post/a.html" to sample("post-24.html")))
            assertEquals(listOf(LocalDate(2026, 12, 24)), result.versions.map { it.date }, title)
        }
    }

    @Test
    fun anUnknownTitleAboutTheDaysScheduleIsAFailure() {
        val known = Triple("Прогноз ГПВ на 24 грудня", "/post/a.html", "23 Гру 2026")
        val titles =
            listOf(
                "Графік погодинних відключень на 24 грудня",
                "ГПВ на 24 грудня",
                "ОНОВЛЕНО! Прогноз ГПВ на 24 грудня",
                "Години вимкнень на 24 грудня",
                "Обмеження на 24 грудня",
            )
        for (title in titles) {
            val unknown = Triple(title, "/post/b.html", "24 Гру 2026")

            val alone = fetch("2026-12-24T08:00:00Z", news(unknown), emptyMap())
            assertEquals(emptyList(), alone.versions, title)
            assertTrue(
                title in
                    alone.parseFailures
                        .single()
                        .message
                        .orEmpty(),
                title,
            )

            val besideAKnownOne = fetch("2026-12-24T08:00:00Z", news(unknown, known), mapOf("/post/a.html" to sample("post-24.html")))
            assertEquals(listOf(LocalDate(2026, 12, 24)), besideAKnownOne.versions.map { it.date }, title)
            assertEquals(1, besideAKnownOne.parseFailures.size, title)
        }
    }

    @Test
    fun otherNewsIsIgnored() {
        val news =
            news(
                Triple("Прогноз погоди на 24 грудня", "/post/a.html", "23 Гру 2026"),
                Triple("Чому змінюється прив’язка черг ГПВ до адрес?", "/post/b.html", "23 Гру 2026"),
                Triple("24 грудня 2026 року тимчасово буде обмежено роботу кол-центру", "/post/c.html", "23 Гру 2026"),
            )

        assertEquals(CurrentResult(emptyList(), emptyList()), fetch("2026-12-24T08:00:00Z", news, emptyMap()))
        assertEquals(1, requests.size)
    }

    @Test
    fun newYear() {
        val news = news(Triple("Прогноз ГПВ на 1 січня", "/post/a.html", "31 Гру 2026"))
        val result = fetch("2026-12-31T19:00:00Z", news, mapOf("/post/a.html" to postFor("01.01.2027 р.")))

        assertEquals(listOf(LocalDate(2027, 1, 1)), result.versions.map { it.date })
    }

    @Test
    fun aDayThatIsNotUnderstoodDoesNotHoldBackTheOther() {
        val tomorrow = Triple("Прогноз ГПВ на 25 грудня", "/post/b.html", "24 Гру 2026")
        val posts = mapOf("/post/a.html" to sample("post-24.html"), "/post/b.html" to postFor("25.12.2026 р."))
        val today = "Прогноз ГПВ на 24 грудня"
        val cases =
            mapOf(
                news(tomorrow, Triple("Прогноз відключень на 24 грудня", "/post/a.html", "23 Гру 2026")) to "unknown title",
                news(tomorrow, Triple(today, "/post/a.html", "23 Гру 2026"), Triple(today, "/post/c.html", "23 Гру 2026")) to "2 posts",
                news(tomorrow, Triple(today, "https://example.com/post/a.html", "23 Гру 2026")) to "unknown link",
                news(tomorrow, Triple("Прогноз ГПВ на завтра", "/post/a.html", "24 Гру 2026")) to "does not tell its day",
            )
        for ((news, reason) in cases) {
            requests.clear()
            val result = fetch("2026-12-24T18:00:00Z", news, posts)
            assertEquals(listOf(LocalDate(2026, 12, 25)), result.versions.map { it.date }, reason)
            val message =
                result.parseFailures
                    .single()
                    .message
                    .orEmpty()
            assertTrue(reason in message, "message was: $message")
            assertEquals(listOf("/post/novini-kompaniji", "/post/b.html"), paths())
        }
    }

    @Test
    fun aPageWithoutNewsIsAFetchError() {
        for (page in listOf("<html>Just a moment...</html>", "<article><p>За розпорядженням НЕК</p></article>")) {
            assertFailsWith<SourceFetchException> { fetch("2026-12-24T08:00:00Z", page, emptyMap()) }
        }
    }

    @Test
    fun rejectsAMalformedListInTime() {
        fun assertNoNews(
            fragment: String,
            before: String = "",
            after: String = "",
        ) {
            assertFailsWith<SourceFetchException>(fragment) {
                readMalformed(fragment, before, after) { fetch("2026-12-24T08:00:00Z", it, emptyMap()) }
            }
        }

        assertNoNews("<article")
        for (fragment in listOf("class=\"heading\"><a href=\"", "class=\"heading\"><a href=\"\">")) {
            assertNoNews(fragment, before = "<article>", after = "</article>")
        }
    }
}
