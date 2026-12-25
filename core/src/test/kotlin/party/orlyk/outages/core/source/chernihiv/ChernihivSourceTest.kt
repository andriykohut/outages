package party.orlyk.outages.core.source.chernihiv

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.formatRanges
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.SourceRateLimitedException
import party.orlyk.outages.core.source.jpeg
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

private const val URL = "https://t.me/s/chernigivoblenergo"

class ChernihivSourceTest {
    private val requested = mutableListOf<String>()
    private val headers = mutableSetOf<Pair<String?, String?>>()
    private var now = Instant.parse("2026-12-15T16:00:00Z")

    /** The channel's messages by number. A page has the [pageSize] newest ones before the number asked for. */
    private val messages = sortedMapOf(100 to message(100, "2026-12-10T10:00:00Z", "Шановні споживачі, дякуємо за терпіння!"))
    private var pageSize = 20
    private var status = HttpStatusCode.OK
    private var pictures =
        mapOf(
            link("fifteenth") to samplePicture("2026-12-15"),
            link("25") to samplePicture("2026-12-25"),
            // The hours of group 1.2 in the card of 1.1.
            link("new") to edited { image -> drawImage(image.getSubimage(175, 226, 123, 99), 24, 226, null) },
            // A line through the day in the title.
            link("any") to edited { fillRect(165, 58, 155, 4) },
        )

    private val source =
        ChernihivSource(
            HttpClient(
                MockEngine { request ->
                    val url = request.url.toString()
                    requested += url
                    headers += request.headers[HttpHeaders.UserAgent] to request.headers[HttpHeaders.Accept]
                    val before = request.url.parameters["before"]?.toInt() ?: Int.MAX_VALUE
                    val body =
                        pictures[url] ?: messages
                            .headMap(before)
                            .values
                            .toList()
                            .takeLast(pageSize)
                            .joinToString("\n")
                            .toByteArray()
                    respond(body, if (url.startsWith(URL)) status else HttpStatusCode.OK)
                },
            ),
            "outages-server/test",
            object : Clock {
                override fun now(): Instant = this@ChernihivSourceTest.now
            },
        )

    /** The picture for 15 December with something drawn over it. */
    private fun edited(draw: Graphics2D.(BufferedImage) -> Unit): ByteArray {
        val image = ImageIO.read(samplePicture("2026-12-15").inputStream())
        image.createGraphics().apply { draw(image) }.dispose()
        return jpeg(image)
    }

    private fun postOthers(count: Int) = repeat(count) { post("2026-12-15T15:00:00", "Шановні споживачі, дякуємо за терпіння!") }

    private fun link(name: String) = "https://cdn4.telesco.pe/file/$name.jpg"

    private fun post(
        at: String,
        text: String,
        vararg photos: String,
    ) {
        val id = messages.lastKey() + 1
        messages[id] = message(id, "${at}Z", text, *photos)
    }

    /** The schedule of 15 December, published in the evening before. */
    private fun postSchedule() = post("2026-12-14T20:28:00", announced("15 грудня"), link("fifteenth"))

    private fun fetch(): CurrentResult = runBlocking { source.fetchCurrent() }

    private fun today(): ScheduleVersion {
        val current = fetch()
        assertEquals(emptyList(), current.parseFailures.map { it.message })
        return current.versions.single()
    }

    private fun ScheduleVersion.hours(group: String): String = groups.getValue(group).formatRanges()

    private fun failures(): List<String?> = fetch().parseFailures.map { it.message }

    @Test
    fun info() {
        assertEquals(
            SourceInfo("chernihiv", "Чернігівобленерго", "Чернігівська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
            ChernihivSource.INFO,
        )
        assertEquals(ChernihivSource.INFO, source.info)
    }

    @Test
    fun readsTheChannelsPage() {
        now = Instant.parse("2026-12-25T10:00:00Z")
        val page = checkNotNull(javaClass.getResourceAsStream("/chernihiv/channel-2026-12-25.html")).use { it.readBytes().decodeToString() }
        messages[100] = page
        val links = Regex("""photo_wrap[^>]*url\('([^']+)'""").findAll(page).map { it.groupValues[1] }.toList()
        // The first is of 24 December, and its schedule was not kept.
        pictures = mapOf(links[0] to ByteArray(0), links[1] to samplePicture("2026-12-25"))

        val version = today()

        assertEquals(LocalDate(2026, 12, 25), version.date)
        assertEquals(LocalDateTime(2026, 12, 24, 21, 12, 39), version.publishedAt)
        assertEquals("14:00–17:00", version.hours("1.1"))
        assertEquals("без відключень", version.hours("6.2"))
        assertEquals(SIX_QUEUES.associateWith { emptyList() }, version.possible)
        assertEquals(listOf(URL, links[0], links[1]), requested)
        assertEquals(setOf<Pair<String?, String?>>("outages-server/test" to "text/html", "outages-server/test" to "image/jpeg"), headers)
    }

    @Test
    fun changesAreMadeInTheScheduleOfThePicture() {
        postSchedule()
        post("2026-12-15T09:00:00", changed("на 15 грудня", "З 12:30 починається відключення для черги 1/1."))
        post("2026-12-15T15:00:00", changed("на 15 грудня", "До 18:00 продовжується відключення для черги 6/1."))
        post("2026-12-15T15:30:00", "З нагоди Дня енергетика вітаємо наших працівників!")

        val version = today()

        assertEquals("03:00–08:00, 12:30–20:30", version.hours("1.1"))
        assertEquals("03:00–05:00, 13:00–20:30", version.hours("1.2"))
        assertEquals("00:00–03:00, 06:00–10:00, 13:30–18:00, 20:30–24:00", version.hours("6.1"))
        assertEquals(LocalDateTime(2026, 12, 15, 17, 0), version.publishedAt)
    }

    @Test
    fun aNewPictureReplacesTheChangesBeforeIt() {
        post("2026-12-14T19:28:00", announced("15 грудня"), link("older"))
        post("2026-12-15T09:00:00", changed("на 15 грудня", "З 12:30 починається відключення для черги 1/1."))
        post("2026-12-15T10:20:00", changed("на 15 грудня") + "Передивіться свій графік!", link("fifteenth"))

        val version = today()

        assertEquals("03:00–08:00, 13:30–20:30", version.hours("1.1"))
        assertEquals(LocalDateTime(2026, 12, 15, 12, 20), version.publishedAt)
        assertEquals(listOf(URL, link("fifteenth")), requested)
    }

    @Test
    fun aPictureIsReadOnce() {
        postSchedule()
        val first = today()
        assertEquals(first, today())
        assertEquals(listOf(URL, link("fifteenth"), URL), requested)

        post("2026-12-15T10:20:00", changed("на 15 грудня") + "Передивіться свій графік!", link("new"))
        assertEquals("03:00–05:00, 13:00–20:30", today().hours("1.1"))
    }

    @Test
    fun aChangeForSomeDistrictsIsPossible() {
        postSchedule()
        val districts = "на 15 грудня для Ніжинського і Прилуцького районів"
        post("2026-12-15T09:00:00", changed(districts, "З 12:00 починається відключення для черги 1/1."))

        val version = today()

        assertEquals("03:00–08:00, 13:30–20:30", version.hours("1.1"))
        assertEquals("12:00–13:30", version.possible?.getValue("1.1")?.formatRanges())
        assertEquals("без відключень", version.possible?.getValue("1.2")?.formatRanges())
        assertEquals(LocalDateTime(2026, 12, 15, 11, 0), version.publishedAt)

        // Later the whole region has the change, and more.
        post("2026-12-15T09:30:00", changed("на 15 грудня", "З 11:45 починається відключення для черги 1/1."))
        assertEquals("03:00–08:00, 11:45–20:30", today().hours("1.1"))
        assertEquals("без відключень", today().possible?.getValue("1.1")?.formatRanges())
    }

    @Test
    fun yesterdaysChangeCanGoOnPastMidnight() {
        now = Instant.parse("2026-12-14T22:30:00Z")
        postSchedule()
        post("2026-12-14T21:00:00", changed("на 14 грудня", "З 23:30 до 02:30 додатково відключається черга 1/2."))
        val current = fetch()
        assertEquals("00:00–02:30, 03:00–05:00, 13:00–20:30", current.versions.single().hours("1.2"))
        assertEquals(emptyList(), current.parseFailures)
    }

    @Test
    fun yesterdaysScheduleIsReadHoweverManyMessagesCameAfterIt() {
        post("2026-12-13T20:28:00", announced("14 грудня"), link("any"))
        postSchedule()
        post("2026-12-14T21:00:00", changed("на 14 грудня", "З 23:30 починається відключення для черги 1/1."))
        assertEquals("00:00–08:00, 13:30–20:30", today().hours("1.1"))
        // It has changed the hours of tomorrow too.
        now = Instant.parse("2026-12-14T21:10:00Z")
        val tomorrow = fetch().versions.single { it.date == LocalDate(2026, 12, 15) }
        assertEquals(LocalDateTime(2026, 12, 14, 23, 0), tomorrow.publishedAt)

        now = Instant.parse("2026-12-15T16:00:00Z")
        postOthers(30)
        assertEquals("00:00–08:00, 13:30–20:30", today().hours("1.1"))
    }

    @Test
    fun aChangeOfYesterdayThatCannotBeMadeIsReportedIfItCanReachToday() {
        postSchedule()
        post("2026-12-14T09:00:00", changed("на 14 грудня", "З 11:30 починається відключення для черги 1/1."))
        assertEquals("03:00–08:00, 13:30–20:30", today().hours("1.1"))
        post("2026-12-14T21:00:00", changed("на 14 грудня", "З 23:30 починається відключення для черги 1/1."))
        assertEquals(listOf<String?>("2026-12-14: a change of a schedule that is not known"), failures())
    }

    @Test
    fun changesFromBeforeYesterdayAreLeftOut() {
        post("2026-12-13T09:00:00", changed("на 13 грудня", "З 12:00 до 14:00 додатково відключається черга 1/1."))
        postSchedule()
        assertEquals("03:00–08:00, 13:30–20:30", today().hours("1.1"))
    }

    @Test
    fun emergencyShutdownsGiveTodayANotice() {
        postSchedule()
        post("2026-12-15T05:40:00", emergencyStarts)
        val version = today()
        assertEquals(LocalDateTime(2026, 12, 15, 7, 40), version.emergencyNoticeAt)
        assertEquals("03:00–08:00, 13:30–20:30", version.hours("1.1"))
    }

    @Test
    fun theNoticeStaysHoweverManyMessagesCameAfterIt() {
        postSchedule()
        post("2026-12-15T08:00:00", emergencyStarts)
        post("2026-12-15T12:00:00", changed("на 15 грудня") + "Передивіться свій графік!", link("new"))
        postOthers(25)
        assertEquals(LocalDateTime(2026, 12, 15, 10, 0), today().emergencyNoticeAt)
    }

    @Test
    fun emergencyShutdownsOfTodayAreNotForTomorrow() {
        now = Instant.parse("2026-12-14T21:30:00Z")
        post("2026-12-14T10:00:00", emergencyStarts)
        postSchedule()
        val tomorrow = today()
        assertEquals(LocalDate(2026, 12, 15), tomorrow.date)
        assertNull(tomorrow.emergencyNoticeAt)
    }

    @Test
    fun earlierPagesAreReadUntilTodaysSchedule() {
        pageSize = 2
        postSchedule()
        repeat(3) { post("2026-12-15T0${it + 1}:00:00", "Шановні споживачі, дякуємо за терпіння!") }

        assertEquals("03:00–08:00, 13:30–20:30", today().hours("1.1"))
        assertEquals(listOf(URL, "$URL?before=103", "$URL?before=101", link("fifteenth")), requested)

        requested.clear()
        postOthers(3)
        assertEquals(listOf<String?>("the schedules of 2026-12-14, 2026-12-15 are not on the 3 newest pages"), failures())
        assertEquals(3, requested.size)
    }

    @Test
    fun aDayWithoutAScheduleIsLeftOut() {
        pageSize = 2
        post("2026-12-13T20:28:00", announced("14 грудня"), link("any"))
        repeat(2) { post("2026-12-13T21:00:00", "Шановні споживачі, дякуємо за терпіння!") }
        assertEquals(CurrentResult(emptyList(), emptyList()), fetch())
        // Only a message from before the day before yesterday ends the search.
        assertEquals(listOf(URL, "$URL?before=102", link("any")), requested)
    }

    @Test
    fun whatIsNotReadIsReportedAndTheRestIsShown() {
        postSchedule()
        post(
            "2026-12-15T09:00:00",
            changed("на 15 грудня", "Відключення для черги 5/1 скасовано.", "З 12:30 починається відключення для черги 1/1."),
        )

        val current = fetch()

        assertEquals("03:00–08:00, 12:30–20:30", current.versions.single().hours("1.1"))
        assertEquals(
            listOf("the message of 2026-12-15T11:00: unknown or over: \"🕗 Відключення для черги 5/1 скасовано.\""),
            current.parseFailures.map { it.message },
        )
    }

    @Test
    fun anUnreadMessageFromBeforeTodaysScheduleIsNotReported() {
        post("2026-12-14T15:00:00", changed("на 14 грудня", "Відключення для черги 5/1 скасовано."))
        assertEquals(1, failures().size)
        postSchedule()
        assertEquals(LocalDate(2026, 12, 15), today().date)
    }

    @Test
    fun anUnreadMessageAboutTomorrowIsReportedAfterANewPictureForToday() {
        postSchedule()
        post("2026-12-15T15:00:00", announced("16 грудня"), link("any"))
        post("2026-12-15T15:10:00", changed("на 16 грудня", "Відключення для черги 5/1 скасовано."))
        post("2026-12-15T15:20:00", changed("на 15 грудня") + "Передивіться свій графік!", link("new"))
        assertEquals(1, failures().size)
        // A new picture for tomorrow has everything.
        post("2026-12-15T15:30:00", announced("16 грудня"), link("any"))
        assertEquals(emptyList(), failures())
    }

    @Test
    fun aDayWhoseNewestPictureCannotBeReadIsLeftOut() {
        postSchedule()
        val changed = changed("на 15 грудня") + "Передивіться свій графік!"
        post("2026-12-15T10:20:00", changed)
        assertEquals(emptyList(), fetch().versions)
        assertEquals(listOf<String?>("2026-12-15: no single picture in the message of 2026-12-15T12:20"), failures())

        post("2026-12-15T10:30:00", changed, "https://example.org/file/1.jpg")
        assertEquals(listOf<String?>("2026-12-15: unknown link \"https://example.org/file/1.jpg\""), failures())

        post("2026-12-15T10:40:00", changed, link("25"))
        assertEquals(listOf<String?>("2026-12-15: the picture is for another day, 25"), failures())
    }

    @Test
    fun changesOfAScheduleThatIsNotInTheChannelAreReported() {
        post("2026-12-15T09:00:00", changed("на 15 грудня", "З 12:30 починається відключення для черги 1/1."))
        assertEquals(listOf<String?>("2026-12-15: a change of a schedule that is not known"), failures())
    }

    @Test
    fun aPageThatIsNotTheChannelIsAParseFailure() {
        messages[100] = "<html>Just a moment...</html>"
        val current = fetch()
        assertEquals(emptyList(), current.versions)
        assertTrue(current.parseFailures.isNotEmpty())
    }

    @Test
    fun errorsAreFetchErrors() {
        status = HttpStatusCode.TooManyRequests
        assertFailsWith<SourceRateLimitedException> { fetch() }
        status = HttpStatusCode.InternalServerError
        assertFailsWith<SourceFetchException> { fetch() }
    }
}
