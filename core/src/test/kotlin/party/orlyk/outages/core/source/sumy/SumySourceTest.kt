package party.orlyk.outages.core.source.sumy

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonPrimitive
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.readMalformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

private const val TODAY = "2026-12-24"
private const val TOMORROW = "2026-12-25"
private const val YESTERDAY = "2026-12-23"

class SumySourceTest {
    private val requested = mutableListOf<String>()
    private val userAgents = mutableSetOf<String?>()

    /** 00:30 in Kyiv on 24 December, which has not begun in UTC. */
    private var now = Instant.parse("2026-12-23T22:30:00Z")
    private var pages: List<String?> = emptyList()
    private var picture: (String) -> ByteArray? = { sampleForAnyDay }

    private val source: SumySource =
        SumySource(
            HttpClient(
                MockEngine { request ->
                    requested += request.url.toString()
                    userAgents += request.headers[HttpHeaders.UserAgent]
                    val path = request.url.encodedPath
                    val page = request.url.parameters["page"]?.toInt()
                    val body = if (page == null) picture(path) else pages.getOrNull(page - 1)?.toByteArray()
                    if (body == null) respond("", HttpStatusCode.ServiceUnavailable) else respond(body, HttpStatusCode.OK)
                },
            ),
            "outages-server/test",
            object : Clock {
                override fun now(): Instant = this@SumySourceTest.now
            },
        )

    private fun link(id: Int) = "https://www.soe.com.ua/uploads/public/news/${"%032x".format(id)}.png"

    /** A post as in the data of a page. By default it is a schedule for the day [date] with one picture. */
    private fun post(
        id: Int,
        date: String = TODAY,
        created: String = "${TODAY}T10:00:00.000Z",
        title: String = "Зміни в застосуванні ГПВ на Сумщині",
        category: String = "ГПВ",
        text: String =
            "<p>Внесено зміни в обсяг застосування графіків на ${date.split("-").reversed().joinToString("-")}.</p>" +
                "<img style=\"max-width: 100%;\" src=\"${link(id)}\" alt=\"Inserted Image\">",
    ): String {
        val categories = if (category.isEmpty()) "" else """{"id":1,"name":"$category"}"""
        return """{"id":$id,"categories":[$categories],"title":${JsonPrimitive(title)},"content":{"content":${JsonPrimitive(text)}},""" +
            """"createdAt":"$created","updatedAt":"$created","date":"$date","url":"$id/gpv","views":1}"""
    }

    private fun announcement(
        text: String,
        created: String = "${TODAY}T07:33:00.000Z",
        title: String = "На Сумщині введені графіки аварійних відключень (оновлюється)",
    ) = post(1, created = created, title = title, category = "Знеструмлення", text = text)

    /** A page whose data is split between two scripts. */
    private fun page(
        vararg posts: String,
        rowsBefore: String = "1:\"\$Sreact.fragment\"\n",
    ): String {
        val data =
            rowsBefore + """5:["${'$'}","div",null,{"newsItems":{"data":[${posts.joinToString(",")}],"totalPages":9},"currentPage":1}]""" +
                "\n"
        val scripts = listOf(data.take(data.length / 2), data.drop(data.length / 2))
        return """<html><script>(self.__next_f=self.__next_f||[]).push([0])</script>""" +
            scripts.joinToString("") { "<script>self.__next_f.push([1,${JsonPrimitive(it)}])</script>" } + "</html>"
    }

    private val old = post(100, date = YESTERDAY)

    private fun fetch() = runBlocking { source.fetchCurrent() }

    private fun notice(vararg announcements: String): LocalDateTime? {
        now = Instant.parse("${TODAY}T21:00:00Z")
        pages = listOf(page(post(2, created = "${TODAY}T03:00:00.000Z"), *announcements, old))
        return fetch().versions.single().emergencyNoticeAt
    }

    private fun assertOneFailure(reason: String) {
        val current = fetch()
        assertEquals(emptyList(), current.versions, reason)
        val message =
            current.parseFailures
                .single()
                .message
                .orEmpty()
        assertTrue(reason in message, "message was: $message")
    }

    @Test
    fun info() {
        assertEquals(
            SourceInfo("sumy", "Сумиобленерго", "Сумська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            SumySource.INFO,
        )
        assertEquals(SumySource.INFO, source.info)
    }

    @Test
    fun readsTheNewestPostsOfARealPage() {
        now = Instant.parse("2026-12-24T18:31:00Z")
        pages = listOf(checkNotNull(javaClass.getResource("/sumy/news-2026-12-25.html")).readText(), page(old))

        val current = fetch()

        assertEquals(emptyList(), current.parseFailures)
        assertEquals(
            listOf(
                "https://www.soe.com.ua/press-service/news?page=1",
                "https://www.soe.com.ua/press-service/news?page=2",
                "https://www.soe.com.ua/uploads/public/news/86eb373f53dca210057247774bf14d50.png",
                "https://www.soe.com.ua/uploads/public/news/ceb3d578be0bef81ed6ffa0f14240f8e.png",
            ),
            requested,
        )
        assertEquals(setOf<String?>("outages-server/test"), userAgents)
        val (today, tomorrow) = current.versions
        assertEquals("sumy", today.sourceId)
        assertEquals(LocalDate(2026, 12, 24), today.date)
        assertEquals(LocalDateTime(2026, 12, 24, 17, 58, 3, 749_000_000), today.publishedAt)
        assertEquals(SIX_QUEUES.toSet(), today.groups.keys)
        assertEquals(listOf(TimeRange(600, 840), TimeRange(960, 1080)), today.groups["1.2"])
        assertEquals(emptyList(), today.groups["3.2"])
        assertNull(today.emergencyNoticeAt)
        assertEquals(LocalDate(2026, 12, 25), tomorrow.date)
        assertEquals(LocalDateTime(2026, 12, 25, 6, 53, 1, 62_000_000), tomorrow.publishedAt)
    }

    @Test
    fun readsATextInARowOfItsOwn() {
        val text = "<p>Завтра, 24-12-2026, діятимуть графіки.\nЄдина причина: війна.</p><img src=\"${link(7)}\">"
        val row = "a:T${text.toByteArray().size.toString(16)},$text"
        pages = listOf(page(post(7, text = "\$a"), old, rowsBefore = row))

        assertEquals(listOf(LocalDate(2026, 12, 24)), fetch().versions.map { it.date })

        pages = listOf(page(post(7, text = "\$b"), old, rowsBefore = row))
        assertOneFailure("no text \$b")
    }

    @Test
    fun theNewestPostOfADayCounts() {
        pages =
            listOf(
                page(post(7, TOMORROW, "${TODAY}T18:00:00.000Z"), post(3, created = "${TODAY}T08:00:00.000Z")),
                page(post(4, created = "${TODAY}T12:00:00.000Z"), post(5, created = "${TODAY}T11:00:00.000Z"), old),
            )

        assertEquals(
            listOf(LocalDateTime(2026, 12, 24, 14, 0), LocalDateTime(2026, 12, 24, 20, 0)),
            fetch().versions.map { it.publishedAt },
        )
        assertEquals(listOf(link(4), link(7)), requested.filter { "/uploads/" in it })
    }

    @Test
    fun aPictureIsLoadedOnce() {
        pages = listOf(page(post(7), old))
        val first = fetch()

        assertEquals(first, fetch())
        assertEquals(1, requested.count { it == link(7) })

        pages = listOf(page(post(8, created = "${TODAY}T11:00:00.000Z"), post(7), old))
        fetch()
        assertEquals(link(8), requested.last())
    }

    @Test
    fun theTextTellsTheDayAndNotTheDateOfThePost() {
        // The operator listed a post for the next day on the day of its publication on 18 December.
        pages = listOf(page(post(7, title = "Завтра, 25-12-2026, діятимуть графіки", text = "<img src=\"${link(7)}\">"), old))

        assertEquals(listOf(LocalDate(2026, 12, 25)), fetch().versions.map { it.date })
    }

    @Test
    fun postsThatAreListedADayTooEarlyCount() {
        now = Instant.parse("${TODAY}T10:00:00Z")
        val schedule =
            post(7, date = YESTERDAY, title = "Графіки погодинних відключень на 24-12-2026", text = "<img src=\"${link(7)}\">")
        val emergency = "На Сумщині введені графіки аварійних відключень"
        pages = listOf(page(post(8, date = YESTERDAY, title = emergency, category = "Знеструмлення", text = "<p>О 11:50</p>"), schedule))

        val current = fetch()

        assertEquals(emptyList(), current.parseFailures)
        assertEquals(LocalDateTime(2026, 12, 24, 12, 0), current.versions.single().emergencyNoticeAt)
    }

    @Test
    fun aPostOfYesterdayWithoutADayIsNoFailure() {
        pages = listOf(page(post(7), post(6, date = YESTERDAY, text = "<img src=\"${link(6)}\">")))

        assertEquals(emptyList(), fetch().parseFailures)
    }

    @Test
    fun nothingIsPublishedForTodayOrTomorrow() {
        pages =
            listOf(
                page(
                    post(9, title = "Фото тижня", category = "Фото тижня"),
                    post(8, title = "Чому застосовуються графіки відключень?", text = "<p>Причина одна.</p>"),
                    old,
                ),
            )

        val current = fetch()

        assertEquals(emptyList(), current.versions)
        assertEquals(emptyList(), current.parseFailures)
        assertEquals(1, requested.size)
    }

    @Test
    fun aScheduleOutsideItsCategoryCounts() {
        pages = listOf(page(post(7, category = ""), old))

        assertEquals(1, fetch().versions.size)
    }

    @Test
    fun rejectsASchedulePostWithoutOneDay() {
        // More than one day, none, a day that does not exist, the wrong year and a day that is too far away.
        for (days in listOf("на 24-12-2026 та 25-12-2026", "завтра", "на 32-12-2026", "на 24-12-2025", "на 27-12-2026")) {
            pages = listOf(page(post(7, text = "<p>$days</p><img src=\"${link(7)}\">"), old))
            assertOneFailure("does not tell its day")
        }
        for (text in listOf(
            "<p>З 12:00 графіки погодинних відключень скасовано.</p>",
            "<p>З 24-12-2026 до 26-12-2026 ГПВ не застосовуються.</p>",
        )) {
            pages = listOf(page(post(7, title = "Оновлення", text = text), old))
            assertOneFailure("does not tell its day")
        }
    }

    @Test
    fun aPostWithoutADayIsReportedUntilTodayHasANewerSchedule() {
        val withoutDay = post(7, text = "<img src=\"${link(7)}\">")
        val older = post(6, created = "${TODAY}T09:00:00.000Z")
        pages = listOf(page(withoutDay, older, old))
        val current = fetch()

        assertEquals(1, current.parseFailures.size)
        assertEquals(LocalDateTime(2026, 12, 24, 11, 0), current.versions.single().publishedAt)

        pages = listOf(page(post(8, TOMORROW, "${TODAY}T11:00:00.000Z"), withoutDay, older, old))
        assertEquals(1, fetch().parseFailures.size)

        pages = listOf(page(post(9, created = "${TODAY}T12:00:00.000Z"), withoutDay, older, old))
        assertEquals(emptyList(), fetch().parseFailures)
    }

    @Test
    fun numbersInOtherPostsAreNoDays() {
        val phone = post(8, title = "Контакти", category = "Новини", text = "<p>Телефон 067-12-34-5678, 99-99-2026</p>")
        pages = listOf(page(phone, post(7), old))

        val current = fetch()

        assertEquals(1, current.versions.size)
        assertEquals(emptyList(), current.parseFailures)
    }

    @Test
    fun anOlderPostDoesNotStandInForOneInAnotherForm() {
        for ((form, reason) in listOf(
            "<p>Черга 2.1 - відключення з 20:00 до 22:00.</p>" to "2026-12-24: 0 pictures",
            "<img src=\"${link(7)}\"><img src=\"${link(8)}\">" to "2026-12-24: 2 pictures",
            "<img src=\"${link(7).replace(".png", ".jpg")}\">" to "2026-12-24: unknown link",
            "<img src=\"${link(7).replace("www.soe.com.ua", "example.com")}\">" to "2026-12-24: unknown link",
        )) {
            pages = listOf(page(post(7, text = "<p>на 24-12-2026</p>$form"), post(6, created = "${TODAY}T09:00:00.000Z"), old))
            assertOneFailure(reason)
        }
        assertTrue(requested.none { "/uploads/" in it })
    }

    @Test
    fun aPictureThatIsNotUnderstoodDoesNotHoldBackTheOtherDay() {
        pages = listOf(page(post(8, TOMORROW), post(7), old))
        picture = { if (it.endsWith("7.png")) "<html></html>".toByteArray() else sampleForAnyDay }

        val current = fetch()

        assertEquals(listOf(LocalDate(2026, 12, 25)), current.versions.map { it.date })
        assertTrue(
            current.parseFailures
                .single()
                .message
                .orEmpty()
                .startsWith("2026-12-24: "),
        )
    }

    @Test
    fun aPictureCountsOnlyForItsOwnDay() {
        now = Instant.parse("2026-10-07T10:00:00Z")
        picture = { sample }
        val posts = listOf("2026-10-08", "2026-10-07").map { post(7, it, "2026-10-07T09:00:00.000Z") }
        pages = listOf(page(*posts.toTypedArray(), post(1, date = "2026-10-06")))

        repeat(2) {
            val current = fetch()

            assertEquals(listOf(LocalDate(2026, 10, 7)), current.versions.map { it.date })
            assertEquals(
                "2026-10-08: the picture is for another day, 07.10.2026",
                current.parseFailures.single().message,
            )
        }
    }

    @Test
    fun rejectsNewsThatAreNotInTheKnownForm() {
        val good = page(post(7), old)
        for ((page, reason) in listOf(
            good.replace("createdAt", "created") to "unexpected page of news",
            page(post(7, date = "24.12.2026"), old) to "unexpected page of news",
            page(post(7, created = "сьогодні"), old) to "unexpected page of news",
            page(post(7, created = "+1000000000-01-01T00:00:00Z"), old) to "unexpected page of news",
            page(post(7), old, rowsBefore = "a:Tffffff,") to "is cut off",
        )) {
            pages = listOf(page)
            assertOneFailure(reason)
        }
        pages = List(10) { page(post(it + 1)) }
        assertOneFailure("do not end on 6 pages")
    }

    @Test
    fun anAnnouncementOfEmergencyShutdownsIsANotice() {
        val first = "<p>О 09:10 на Сумщині введені графіки аварійних відключень для 1-5 черг.</p>"
        val announcedAt = LocalDateTime(2026, 12, 24, 9, 33)

        assertNull(notice())
        assertEquals(announcedAt, notice(announcement(first)))
        assertEquals(announcedAt, notice(announcement("<p>О 08:00</p>", title = "Введені Спеціальні графіки аварійних відключень")))
        // Only some queues are over, or others take their turn.
        assertEquals(announcedAt, notice(announcement("$first<p>О 13:01 відміна ГАВ для 1-5 черг (6-10 залишаються знеструмленими).</p>")))
        assertEquals(announcedAt, notice(announcement("$first<p>Об 11:37 - заміна черг за ГАВ</p>")))
        // Yesterday's announcement, and one that is not of a start.
        assertNull(notice(announcement(first, created = "${YESTERDAY}T07:33:00.000Z")))
        assertNull(notice(announcement(first, title = "Повідомляємо про аварійне знеструмлення")))
    }

    @Test
    fun theEndOfEmergencyShutdownsEndsTheNotice() {
        val first = "<p>О 09:10 на Сумщині введені графіки аварійних відключень для 1-5 черг.</p>"
        val over = "$first<p>О 15:14 ГАВ скасовані (продовжують діяти графіки погодинних відключень).</p>"

        assertNull(notice(announcement(over)))
        assertEquals(LocalDateTime(2026, 12, 24, 15, 14), fetch().versions.single().publishedAt)
        assertNull(notice(announcement("$first<p>Об 11:23 відміна ГАВ.</p>")))
        // The whole announcement came after the end.
        assertNull(notice(announcement("$first<p>О 06:51 ГАВ і СпецГАВ скасовані.</p>")))
        // They started again.
        assertEquals(LocalDateTime(2026, 12, 24, 17, 50), notice(announcement("$over<p>О 17:50 введено ГАВ для 1-10 черг.</p>")))
        assertNull(notice(announcement("$over<p>О 16:30 відновлено живлення всіх споживачів.</p>")))
        val second = announcement("<p>О 18:40 введені графіки аварійних відключень</p>", created = "${TODAY}T17:00:00.000Z")
        assertEquals(LocalDateTime(2026, 12, 24, 19, 0), notice(second, announcement(over)))
    }

    @Test
    fun specialEmergencyShutdownsEndSeparately() {
        val first = "<p>О 09:10 введені графіки аварійних відключень.</p>"
        val special = "$first<p>О 10:00 введена 1 черга за СпецГАВ.</p>"
        val announcedAt = LocalDateTime(2026, 12, 24, 9, 33)

        assertEquals(announcedAt, notice(announcement("$special<p>О 11:00 ГАВ скасовані.</p>")))
        assertEquals(announcedAt, notice(announcement("$special<p>О 11:00 СпецГАВ скасовані.</p>")))
        assertNull(notice(announcement("$special<p>О 11:00 ГАВ скасовані.</p><p>О 11:30 СпецГАВ скасовані.</p>")))
        assertNull(notice(announcement("$special<p>О 11:00 ГАВ і СпецГАВ скасовані.</p>")))
        // The end of special shutdowns that were not announced.
        assertNull(notice(announcement("$first<p>О 11:00 ГАВ скасовані.</p><p>О 11:30 СпецГАВ скасовані.</p>")))
        val onlySpecial = "Введені Спеціальні графіки аварійних відключень"
        assertEquals(announcedAt, notice(announcement("<p>О 11:00 ГАВ скасовані.</p>", title = onlySpecial)))
        assertNull(notice(announcement("<p>О 11:00 відміна СпецГАВ.</p>", title = onlySpecial)))
        val both = "На Сумщині введені графіки аварійних відключень і спеціальні графіки аварійних відключень"
        assertEquals(announcedAt, notice(announcement("<p>О 11:00 ГАВ скасовані.</p>", title = both)))
    }

    @Test
    fun aFailedRequestFailsTheFetch() {
        pages = listOf(null)
        assertFailsWith<SourceFetchException> { fetch() }
        pages = listOf(page())
        assertFailsWith<SourceFetchException> { fetch() }
        pages = listOf("<html>Just a moment...</html>")
        assertFailsWith<SourceFetchException> { fetch() }
        pages = listOf(page(post(7)), null)
        assertFailsWith<SourceFetchException> { fetch() }
        pages = listOf(page(post(7), old))
        picture = { null }
        assertFailsWith<SourceFetchException> { fetch() }
        picture = { ByteArray((4 shl 20) + 1) }
        assertFailsWith<SourceFetchException> { fetch() }
    }

    @Test
    fun readsAnEndlessSentenceInTime() {
        for (fragment in listOf("ГПВ", "скасов")) {
            for (post in listOf(post(1, title = "@", text = ""), post(1, title = "", text = "@"))) {
                val (before, after) = page(post, old).split("@")
                val result =
                    readMalformed(fragment, before, after) {
                        pages = listOf(it)
                        fetch()
                    }

                assertEquals(CurrentResult(emptyList(), emptyList()), result, fragment)
            }
        }
    }
}
