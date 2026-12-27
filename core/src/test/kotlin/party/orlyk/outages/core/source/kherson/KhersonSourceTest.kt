package party.orlyk.outages.core.source.kherson

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.SourceRateLimitedException
import party.orlyk.outages.core.source.pdf
import party.orlyk.outages.core.source.pdfPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val TABLE_URL = "https://ksoe.com.ua/statics/web/files/grafik_ekstrennih_vidkljuchen.pdf"
private const val CHANNEL_URL = "https://t.me/s/kherson_miskrada"
private const val TABLE_TIME = "Mon, 21 Dec 2026 06:16:23 GMT"

class KhersonSourceTest {
    private val clock =
        object : Clock {
            var time = Instant.parse("2026-12-27T10:00:00Z")

            override fun now() = time
        }
    private val today = LocalDate(2026, 12, 27)
    private val tomorrow = LocalDate(2026, 12, 28)
    private val requests = mutableListOf<HttpRequestData>()

    private var table = checkNotNull(javaClass.getResourceAsStream("/kherson/table-2026-12-21.pdf")).use { it.readBytes() }
    private var tableTime = TABLE_TIME
    private var tableStatus = HttpStatusCode.OK
    private var channelStatus = HttpStatusCode.OK

    /** The channel's messages, oldest first, of which a page has [pageSize]. */
    private val messages = mutableListOf(Triple(100, "2026-12-26T18:00:00+00:00", "Вечірнє зведення"))
    private var pageSize = 20

    private val engine =
        MockEngine { request ->
            requests += request
            if (request.url.host == "t.me") channel(request) else table(request)
        }
    private val source = KhersonSource(HttpClient(engine), "outages-server/test", clock)

    private fun MockRequestHandleScope.table(request: HttpRequestData): HttpResponseData =
        when {
            tableStatus != HttpStatusCode.OK -> respond("", tableStatus)
            request.headers[HttpHeaders.IfModifiedSince] == tableTime -> respond("", HttpStatusCode.NotModified)
            else -> respond(table, headers = headersOf(HttpHeaders.LastModified, tableTime))
        }

    private fun MockRequestHandleScope.channel(request: HttpRequestData): HttpResponseData {
        val before = request.url.parameters["before"]?.toInt() ?: Int.MAX_VALUE
        val page = messages.filter { it.first < before }.takeLast(pageSize)
        return respond(channelPage(*page.toTypedArray()), channelStatus)
    }

    /** Adds the message [id] of today at [time] in UTC, by default an announcement of [groups] for the [hours]. */
    private fun post(
        id: Int,
        time: String,
        groups: String = "черги 2 (підчерга 2.1, 2.2)",
        hours: String = "з 12:00 до 15:00",
        text: String =
            "За інформацією АТ \"Херсонобленерго\" сьогодні, 27.12, планується відключення електроенергії $groups.<br/><br/>" +
                "Орієнтовний час відключення: $hours.",
    ) {
        messages += Triple(id, "2026-12-27T$time:00+00:00", text)
    }

    private fun fetch(): CurrentResult = runBlocking { source.fetchCurrent() }

    /** The versions of a fetch without failures, by day. */
    private fun versions(): Map<LocalDate, ScheduleVersion> {
        val current = fetch()
        assertEquals(emptyList(), current.parseFailures.map { it.message })
        return current.versions.associateBy { it.date }
    }

    private fun pagesRead(): Int = requests.count { it.url.host == "t.me" }.also { requests.clear() }

    /** A table with queues 1 and 2 only, with these [parts]. */
    private fun smallTable(vararg parts: String): ByteArray {
        val rows =
            listOf("1", "2").flatMapIndexed { i, queue ->
                val y = 500.0 - 100 * i
                listOf(Triple(65.2, y, queue), Triple(21.7, y, "0$i:00-03:00")) +
                    parts.filter { it.startsWith(queue) }.mapIndexed { j, part -> Triple(77.4, y + 40 - 10 * j, part) }
            }
        return pdf(pdfPage(*rows.toTypedArray()))
    }

    @Test
    fun info() {
        val groups = (1..6).flatMap { listOf("$it.1", "$it.2", "$it.3") }
        val info = SourceInfo("kherson", "Херсонобленерго", "Херсон", groups, setOf(Capability.SCHEDULE), announcesLate = true)

        assertEquals(info, KhersonSource.INFO)
        assertEquals(info, source.info)
    }

    @Test
    fun announcedHoursAreOutagesAndTheOtherHoursOfTheTableArePossible() {
        post(101, "09:55")
        post(102, "09:58", text = "Фото дня")
        val versions = versions()

        assertEquals(setOf(today, tomorrow), versions.keys)
        val ofToday = versions.getValue(today)
        val noon = TimeRange(720, 900)
        assertEquals(source.info.groups.associateWith { if (it in setOf("2.1", "2.2")) listOf(noon) else emptyList() }, ofToday.groups)
        val ofTable = listOf(TimeRange(180, 360), noon, TimeRange(1260, 1440))
        assertEquals(ofTable - noon, ofToday.possible?.get("2.1"))
        assertEquals(ofTable, ofToday.possible?.get("2.3"))
        assertEquals(listOf(TimeRange(360, 540), TimeRange(900, 1080)), ofToday.possible?.get("6.3"))
        assertEquals(LocalDateTime(2026, 12, 27, 11, 55), ofToday.publishedAt)

        val ofTomorrow = versions.getValue(tomorrow)
        assertEquals(source.info.groups.associateWith { emptyList() }, ofTomorrow.groups)
        assertEquals(ofTable, ofTomorrow.possible?.get("2.1"))
        assertEquals(LocalDateTime(2026, 12, 21, 8, 16, 23), ofTomorrow.publishedAt)
    }

    @Test
    fun asksForTheTableAndTheChannel() {
        fetch()

        assertEquals(listOf(TABLE_URL, CHANNEL_URL), requests.map { it.url.toString() })
        assertEquals(setOf<String?>("outages-server/test"), requests.map { it.headers[HttpHeaders.UserAgent] }.toSet())
        assertNull(requests.first().headers[HttpHeaders.IfModifiedSince])
    }

    @Test
    fun announcementsOfAGroupAddUp() {
        post(101, "05:00", "черги 1 (підчерга 1.1)", "з 07:00 до 10:00")
        post(102, "06:00", "черги 1 (підчерга 1.1)", "з 09:00 до 12:00")
        post(103, "09:00", "черги 1 (підчерга 1.1)", "з 20:30 до 24:00")
        val ofToday = versions().getValue(today)

        assertEquals(listOf(TimeRange(420, 720), TimeRange(1230, 1440)), ofToday.groups["1.1"])
        assertEquals(listOf(TimeRange(0, 180), TimeRange(1080, 1230)), ofToday.possible?.get("1.1"))
    }

    @Test
    fun announcementsAreForTheDayOfTheirPublication() {
        post(101, "09:55")
        versions()
        clock.time += 14.hours // Two o'clock on the 28th.

        val versions = versions()

        assertEquals(setOf(tomorrow, LocalDate(2026, 12, 29)), versions.keys)
        assertEquals(emptyList(), versions.getValue(tomorrow).groups["2.1"])
    }

    @Test
    fun aTableThatHasNotChangedIsNotReadAgain() {
        val first = versions()

        assertEquals(first, versions())
        assertEquals(listOf(null, TABLE_TIME), requests.filter { it.url.host != "t.me" }.map { it.headers[HttpHeaders.IfModifiedSince] })

        table = pdf(pdfPage())
        assertEquals(first, versions())
    }

    @Test
    fun aNewTableReplacesTheOldOne() {
        versions()
        table = smallTable("1.1", "2.1")
        tableTime = "Sun, 27 Dec 2026 09:00:00 GMT"
        val ofToday = fetch().versions.first()

        assertEquals(mapOf("1.1" to listOf(TimeRange(0, 180)), "2.1" to listOf(TimeRange(60, 180))), ofToday.possible)
        assertEquals(LocalDateTime(2026, 12, 27, 11, 0), ofToday.publishedAt)
    }

    @Test
    fun aTableWithOtherGroupsIsReported() {
        table = smallTable("1.1", "1.4", "2.1")
        post(101, "09:55")
        val current = fetch()

        assertEquals(listOf("the table has other groups: 1.1, 1.4, 2.1"), current.parseFailures.map { it.message })
        // Announced hours count without the table.
        assertEquals(
            setOf("1.1", "2.1", "2.2"),
            current.versions
                .first()
                .groups.keys,
        )
        assertEquals(
            setOf("1.1", "2.1"),
            current.versions
                .last()
                .groups.keys,
        )
    }

    @Test
    fun withoutAReadableTableOnlyAnnouncedHoursAreKnown() {
        versions()
        table = "<html>".toByteArray()
        tableTime = "Sun, 27 Dec 2026 09:00:00 GMT"
        val nothing = fetch()
        assertEquals(emptyList(), nothing.versions)
        assertEquals(1, nothing.parseFailures.size)

        post(101, "09:55")
        val announced = fetch()
        val noon = listOf(TimeRange(720, 900))
        assertEquals(
            listOf(ScheduleVersion("kherson", today, LocalDateTime(2026, 12, 27, 11, 55), mapOf("2.1" to noon, "2.2" to noon))),
            announced.versions,
        )

        // The table before it is out of date, also when the site cannot be reached.
        tableStatus = HttpStatusCode.BadGateway
        assertEquals(announced.versions, fetch().versions)
    }

    @Test
    fun aTableThatCannotBeFetchedCountsForADay() {
        val first = versions()
        tableStatus = HttpStatusCode.BadGateway
        clock.time += 13.hours + 59.minutes
        assertEquals(first.getValue(tomorrow), versions().getValue(tomorrow))

        clock.time += 10.hours + 1.minutes
        val current = fetch()
        assertEquals(emptyList(), current.versions)
        assertEquals(
            listOf("the table cannot be fetched: Khersonoblenergo answered HTTP 502 for $TABLE_URL"),
            current.parseFailures.map { it.message },
        )
    }

    @Test
    fun readsBackToTheStartOfTheDayOnce() {
        pageSize = 2
        post(101, "05:00", "черги 1 (підчерга 1.1)", "з 09:00 до 12:00")
        for (id in 102..105) post(id, "06:00", text = "Новини $id")
        assertEquals(listOf(TimeRange(540, 720)), versions().getValue(today).groups["1.1"])
        assertEquals(3, pagesRead())

        post(106, "09:55")
        val ofToday = versions().getValue(today)
        assertEquals(1, pagesRead())
        assertEquals(listOf(TimeRange(540, 720)), ofToday.groups["1.1"])
        assertEquals(listOf(TimeRange(720, 900)), ofToday.groups["2.1"])

        for (id in 107..110) post(id, "09:58", text = "Новини $id")
        assertEquals(ofToday, versions().getValue(today))
        assertEquals(3, pagesRead())
    }

    @Test
    fun aCorrectedOrDeletedMessageCountsAsItIsNow() {
        post(101, "09:55")
        versions()
        messages.removeLast()
        post(101, "09:55", "черги 5 (підчерга 5.1)")
        assertEquals(
            setOf("5.1"),
            versions()
                .getValue(today)
                .groups
                .filterValues { it.isNotEmpty() }
                .keys,
        )

        messages.removeLast()
        assertEquals(
            emptySet(),
            versions()
                .getValue(today)
                .groups
                .filterValues { it.isNotEmpty() }
                .keys,
        )
    }

    @Test
    fun aDayWithTooManyMessagesIsReported() {
        pageSize = 1
        for (id in 101..120) post(id, "06:00", text = "Новини $id")
        val current = fetch()

        assertEquals(emptyList(), current.versions)
        assertEquals(listOf("the messages of 2026-12-27 are not on the 10 newest pages"), current.parseFailures.map { it.message })
    }

    @Test
    fun aMessageThatIsNotUnderstoodIsReportedAndTheOthersCount() {
        messages += Triple(101, "2026-12-26T21:59:00+00:00", "Черга 1.1 завтра")
        post(102, "09:50", text = "Черги 1.1 і 1.2: з 12:00")
        post(103, "09:55")
        post(104, "09:56", "черги 6 (підчерга 6.1, 6.2, 6.2)", "з 15:00 до 18:00")
        val current = fetch()

        assertEquals(
            listOf(
                "the message of 2026-12-27T11:50: it speaks of queues in an unknown form",
                "the message of 2026-12-27T11:56: 6.2 is there twice",
            ),
            current.parseFailures.map { it.message },
        )
        val announced =
            current.versions
                .first()
                .groups
                .filterValues { it.isNotEmpty() }
        assertEquals(setOf("2.1", "2.2", "6.1", "6.2"), announced.keys)
    }

    @Test
    fun aMessageThatIsNotUnderstoodIsReportedForAnHour() {
        post(101, "09:50", text = "Черги 1.1 і 1.2: з 12:00")
        post(102, "09:50", "черги 6 (підчерга 6.1, 6.2, 6.2)", "з 15:00 до 18:00")
        assertEquals(2, fetch().parseFailures.size)

        clock.time += 49.minutes
        assertEquals(2, fetch().parseFailures.size)

        clock.time += 2.minutes
        assertEquals(listOf(TimeRange(900, 1080)), versions().getValue(today).groups["6.2"])
    }

    @Test
    fun asksForTheTableLessOftenAfterAFailure() {
        versions()
        requests.clear()
        tableStatus = HttpStatusCode.TooManyRequests

        val asked = mutableListOf<Int>()
        for (minute in 0..50 step 5) {
            if (minute == 45) tableStatus = HttpStatusCode.OK
            versions()
            if (requests.any { it.url.host != "t.me" }) asked += minute
            requests.clear()
            clock.time += 5.minutes
        }
        assertEquals(listOf(0, 15, 30, 45, 50), asked)
    }

    @Test
    fun aTableThatWasNeverReadIsReportedWhileItIsNotAskedForAgain() {
        tableStatus = HttpStatusCode.BadGateway
        val failures = fetch().parseFailures.map { it.message }
        assertEquals(listOf("the table cannot be fetched: Khersonoblenergo answered HTTP 502 for $TABLE_URL"), failures)

        clock.time += 5.minutes
        assertEquals(failures, fetch().parseFailures.map { it.message })
        assertEquals(1, requests.count { it.url.host != "t.me" })
    }

    @Test
    fun withoutTheChannelNothingIsKnown() {
        messages.clear()
        val current = fetch()
        assertEquals(emptyList(), current.versions)
        assertEquals(1, current.parseFailures.size)

        channelStatus = HttpStatusCode.TooManyRequests
        assertFailsWith<SourceRateLimitedException> { fetch() }
        channelStatus = HttpStatusCode.InternalServerError
        assertFailsWith<SourceFetchException> { fetch() }
    }

    @Test
    fun aTableWithoutItsTimeIsReported() {
        tableTime = "yesterday"
        assertEquals(listOf("the table: not a time of its last change: \"yesterday\""), fetch().parseFailures.map { it.message })
    }
}
