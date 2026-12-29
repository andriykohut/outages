package party.orlyk.outages.core.source.dtek

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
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
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val TODAY_KEY = "1798236000"
private const val TOMORROW_KEY = "1798322400"
private val TODAY = LocalDate(2026, 12, 26)
private val TOMORROW = LocalDate(2026, 12, 27)

private const val USUAL =
    "Ми проводимо технічні роботи, деякі сервіси тимчасово недоступні. Повідомляйте про відсутність світла в чат-боті Viber або Telegram"
private const val EVERYWHERE =
    "За наказом НЕК Укренерго введені екстрені відключення електроенергії.\n" +
        "Графіки відключень при цьому не діють. Будь ласка, розумно споживайте електроенергію, щоб допомогти стабілізувати енергосистему."
private const val SOMEWHERE =
    "За наказом НЕК Укренерго сьогодні діють стабілізаційні відключення електроенергії.\n" +
        "У м. Дніпро та Дніпровському районі введені екстрені відключення."

class DtekSourceTest {
    private val readAt = Instant.parse("2026-12-26T08:00:10Z")
    private val clock =
        object : Clock {
            var time = readAt + 30.seconds

            override fun now() = time
        }
    private val requested = mutableListOf<String>()
    private val userAgents = mutableSetOf<String?>()
    private var body = ""
    private var status = HttpStatusCode.OK
    private var channel = channelPost("2026-12-26T06:00:00+00:00", "💡Київ: ситуація зі світлом")
    private var channelStatus = HttpStatusCode.OK

    private val engine =
        MockEngine { request ->
            requested += request.url.toString()
            userAgents += request.headers[HttpHeaders.UserAgent]
            if (request.url.host == "t.me") {
                respond(channel, channelStatus, headersOf(HttpHeaders.ContentType, "text/html"))
            } else {
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }

    private fun source(
        network: DtekNetwork = DtekSource.NETWORKS.first(),
        filesUrl: String = "http://files.test/dtek",
    ) = DtekSource(HttpClient(engine), "outages-server/test", clock, filesUrl, network)

    private fun resource(name: String): String = checkNotNull(javaClass.getResource("/dtek/$name")).readText()

    /** The 24 hours of a group: power on, but for the hours in [changed]. */
    private fun hours(changed: Map<Int, String> = emptyMap()): String =
        (1..24).joinToString(prefix = "{", postfix = "}") { "\"$it\": \"${changed[it] ?: "yes"}\"" }

    /** A day of all groups: power on, but for the groups in [changed]. */
    private fun day(changed: Map<String, String> = emptyMap()): String =
        SIX_QUEUES.joinToString(prefix = "{", postfix = "}") { group -> "\"GPV$group\": ${changed[group] ?: hours()}" }

    private fun file(
        data: String = """{"$TODAY_KEY": ${day()}}""",
        banner: String? = USUAL,
        readAt: Instant = this.readAt,
        today: String = TODAY_KEY,
    ): String {
        val fact = """{"update": "26.12.2026 09:38", "today": $today, "data": $data}"""
        return """{"readAt": "$readAt", "fact": $fact, "attention": {"text": ${quoted(banner)}}}"""
    }

    private fun fileWithoutSchedule(banner: String?): String =
        """{"readAt": "$readAt", "fact": null, "attention": {"text": ${quoted(banner)}}}"""

    private fun quoted(banner: String?): String? = banner?.let { "\"${it.replace("\n", "\\n").replace("\t", "\\t")}\"" }

    private fun DtekSource.fetch(text: String): CurrentResult {
        body = text
        return runBlocking { fetchCurrent() }
    }

    private fun DtekSource.version(text: String): ScheduleVersion {
        val current = fetch(text)
        assertEquals(emptyList(), current.parseFailures.map { it.message })
        return current.versions.first()
    }

    private fun assertRejected(
        reason: String,
        text: String,
    ) {
        val current = source().fetch(text)
        assertEquals(emptyList(), current.versions, reason)
        assertTrue(
            reason in
                current.parseFailures
                    .single()
                    .message
                    .orEmpty(),
            current.parseFailures.single().message,
        )
    }

    @Test
    fun networks() {
        assertEquals(
            listOf(
                SourceInfo("dtek-oem", "ДТЕК Одеські електромережі", "Одеська область", SIX_QUEUES, setOf(Capability.SCHEDULE)),
                SourceInfo(
                    "dtek-krem",
                    "ДТЕК Київські регіональні електромережі",
                    "Київська область",
                    SIX_QUEUES,
                    setOf(Capability.SCHEDULE),
                ),
            ),
            DtekSource.NETWORKS.map { source(it).info },
        )
    }

    @Test
    fun eachNetworkHasItsFileAndAllHaveOneChannel() {
        for (network in DtekSource.NETWORKS) source(network).fetch(file())
        source(filesUrl = "http://files.test/").fetch(file())

        assertEquals(
            listOf("http://files.test/dtek/odesa.json", "http://files.test/dtek/kyiv-region.json", "http://files.test/odesa.json")
                .flatMap { listOf(it, "https://t.me/s/dtek_ua") },
            requested,
        )
        assertEquals(setOf<String?>("outages-server/test"), userAgents)
    }

    @Test
    fun aRealDay() {
        clock.time = Instant.parse("2026-12-26T05:50:00Z")

        val current = source().fetch(resource("odesa-2026-12-26.json"))

        assertEquals(emptyList(), current.parseFailures)
        assertEquals(listOf(TODAY, TOMORROW), current.versions.map { it.date })
        assertEquals(emptyMap(), current.versions.last().groups)
        val version = current.versions.first()
        assertEquals("dtek-oem", version.sourceId)
        assertEquals(TODAY, version.date)
        assertEquals(LocalDateTime(2026, 12, 26, 7, 38), version.publishedAt)
        assertEquals(REAL_DAY, version.groups)
        assertEquals(SIX_QUEUES.associateWith { emptyList() }, version.possible)
        assertEquals(emptySet(), version.emergency)
        assertEquals(null, version.emergencyNoticeAt)
    }

    @Test
    fun todayAndTomorrow() {
        clock.time = Instant.parse("2026-12-25T19:35:00Z")

        val current = source(DtekSource.NETWORKS.last()).fetch(resource("kyiv-region-2026-12-25.json"))

        assertEquals(emptyList(), current.parseFailures)
        assertEquals(listOf(LocalDate(2026, 12, 25), TODAY), current.versions.map { it.date })
        assertEquals(setOf(LocalDateTime(2026, 12, 25, 21, 27)), current.versions.mapTo(mutableSetOf()) { it.publishedAt })
        assertEquals(REAL_TOMORROW, current.versions.last().groups)
    }

    @Test
    fun halvesOfAnHour() {
        val changed = mapOf(1 to "no", 2 to "first", 8 to "second", 9 to "no", 24 to "second")

        val version = source().version(file("""{"$TODAY_KEY": ${day(mapOf("3.1" to hours(changed)))}}"""))

        assertEquals(listOf(TimeRange(0, 90), TimeRange(450, 540), TimeRange(1410, 1440)), version.groups["3.1"])
        assertEquals(emptyList(), version.groups["3.2"])
    }

    @Test
    fun possibleOutagesAreApart() {
        val changed = mapOf(1 to "maybe", 2 to "mfirst", 10 to "no", 11 to "mfirst", 20 to "msecond")

        val version = source().version(file("""{"$TODAY_KEY": ${day(mapOf("6.2" to hours(changed)))}}"""))

        assertEquals(listOf(TimeRange(540, 600)), version.groups["6.2"])
        assertEquals(listOf(TimeRange(0, 90), TimeRange(600, 630), TimeRange(1170, 1200)), version.possible?.get("6.2"))
        assertEquals(emptyList(), version.possible?.get("6.1"))
    }

    /** The server needs such a version to end an emergency on a day that has no hours yet. */
    @Test
    fun aDayThatIsNotPublishedIsAVersionWithoutGroups() {
        for (banner in listOf(USUAL, SOMEWHERE)) {
            val current = source().fetch(file("[]", banner))

            assertEquals(
                listOf(TODAY, TOMORROW).map { ScheduleVersion("dtek-oem", it, LocalDateTime(2026, 12, 26, 9, 38), emptyMap()) },
                current.versions,
                banner,
            )
            assertEquals(emptyList(), current.parseFailures)
        }
    }

    @Test
    fun emergencyInTheWholeNetworkReplacesTheHoursOfEveryDay() {
        val data = """{"$TODAY_KEY": ${day(mapOf("1.1" to hours(mapOf(5 to "no"))))}, "$TOMORROW_KEY": ${day()}}"""

        val current = source().fetch(file(data, EVERYWHERE))

        assertEquals(listOf(TODAY, TOMORROW), current.versions.map { it.date })
        for (version in current.versions) {
            assertEquals(SIX_QUEUES.toSet(), version.emergency)
            assertEquals(emptyMap(), version.groups)
            assertEquals(null, version.emergencyNoticeAt)
        }
    }

    @Test
    fun emergencyInTheWholeNetworkCountsTodayWithoutHoursToo() {
        val current = source().fetch(file("[]", EVERYWHERE))

        assertEquals(listOf(TODAY, TOMORROW), current.versions.map { it.date })
        assertEquals(listOf(SIX_QUEUES.toSet(), emptySet()), current.versions.map { it.emergency })
    }

    /** The other days are left out, so that hours which are already known for tomorrow stay. */
    @Test
    fun aPageWithoutAScheduleIsAnEmergencyTodayIfItsBannerSaysSo() {
        val current = source().fetch(fileWithoutSchedule("$EVERYWHERE\u00a0\n\u00a0"))

        assertEquals(emptyList(), current.parseFailures.map { it.message })
        assertEquals(
            listOf(
                ScheduleVersion("dtek-oem", TODAY, LocalDateTime(2026, 12, 26, 10, 0, 10), emptyMap(), emergency = SIX_QUEUES.toSet()),
            ),
            current.versions,
        )
        for (banner in listOf(null, USUAL, SOMEWHERE)) assertRejected("no schedule", fileWithoutSchedule(banner))
        assertRejected("fact", fileWithoutSchedule(EVERYWHERE).replace(""""fact": null, """, ""))
    }

    @Test
    fun blanksOfThePageDoNotHideAnEmergency() {
        for (blank in listOf("\u00a0", "  ", "\t")) {
            val version = source().version(file(banner = EVERYWHERE.replace(" ", blank)))

            assertEquals(SIX_QUEUES.toSet(), version.emergency, "\"$blank\"")
        }
        val broken = source().version(file(banner = "У м. Одеса введені екстрені\nвідключення."))
        assertEquals(LocalDateTime(2026, 12, 26, 10, 0, 10), broken.emergencyNoticeAt)
    }

    @Test
    fun emergencyInSomePlacesIsANoticeForTodayBesideTheHours() {
        val current = source().fetch(file("""{"$TODAY_KEY": ${day()}, "$TOMORROW_KEY": ${day()}}""", SOMEWHERE))

        assertEquals(listOf(LocalDateTime(2026, 12, 26, 10, 0, 10), null), current.versions.map { it.emergencyNoticeAt })
        assertTrue(current.versions.all { it.emergency.isEmpty() && it.groups.keys == SIX_QUEUES.toSet() })
    }

    @Test
    fun otherWordsOfEmergencyNeverHideTheHours() {
        for (banner in listOf(
            "В Одесі введені екстрені відключення.",
            "За наказом НЕК Укренерго введені екстрені відключення електроенергії у м. Одеса.",
            "Діють АВАРІЙНІ відключення!",
            "Графіки погодинних відключень скасовані, введені екстрені відключення.",
            "Екстрені відключення будуть скасовані після стабілізації.",
            "Екстрені відключення у м. Одеса завершені. В області діють екстрені відключення.",
        )) {
            val version = source().version(file(banner = banner))

            assertEquals(LocalDateTime(2026, 12, 26, 10, 0, 10), version.emergencyNoticeAt, banner)
            assertEquals(emptySet(), version.emergency, banner)
        }
    }

    @Test
    fun noNoticeWithoutEmergency() {
        for (banner in listOf(
            null,
            "",
            USUAL,
            "За наказом НЕК Укренерго сьогодні діють стабілізаційні відключення електроенергії.",
            "Екстрені відключення скасовано.",
            "Екстрені відключення електроенергії завершені. Діють графіки.",
            "За наказом НЕК Укренерго скасовані екстрені відключення електроенергії.",
        )) {
            val version = source().version(file(banner = banner))

            assertEquals(null, version.emergencyNoticeAt, banner)
            assertEquals(emptySet(), version.emergency, banner)
        }
    }

    @Test
    fun aNoticeKeepsItsTimeUntilItEndsOrTheDayDoes() {
        val source = source()

        fun noticeAt(
            time: String,
            banner: String?,
            key: String = TODAY_KEY,
        ): LocalDateTime? {
            clock.time = Instant.parse(time)
            return source.version(file("""{"$key": ${day()}}""", banner, clock.time, key)).emergencyNoticeAt
        }

        assertEquals(LocalDateTime(2026, 12, 26, 10, 0), noticeAt("2026-12-26T08:00:00Z", SOMEWHERE))
        assertEquals(LocalDateTime(2026, 12, 26, 10, 0), noticeAt("2026-12-26T08:05:00Z", SOMEWHERE))
        assertEquals(null, noticeAt("2026-12-26T08:10:00Z", USUAL))
        assertEquals(LocalDateTime(2026, 12, 26, 10, 15), noticeAt("2026-12-26T08:15:00Z", SOMEWHERE))
        assertEquals(LocalDateTime(2026, 12, 27, 0, 1), noticeAt("2026-12-26T22:01:00Z", SOMEWHERE, TOMORROW_KEY))
    }

    @Test
    fun anAnnouncementInTheChannelIsANoticeForTodayBesideTheHours() {
        channel = channelPost("2026-12-26T07:50:00+00:00", "‼️Одещина: за командою Укренерго застосовані екстрені відключення")
        val data = """{"$TODAY_KEY": ${day()}, "$TOMORROW_KEY": ${day()}}"""

        val current = source().fetch(file(data))

        assertEquals(listOf(LocalDateTime(2026, 12, 26, 9, 50), null), current.versions.map { it.emergencyNoticeAt })
        assertEquals(
            listOf(LocalDateTime(2026, 12, 26, 9, 50), LocalDateTime(2026, 12, 26, 9, 38)),
            current.versions.map { it.publishedAt },
        )
        assertTrue(current.versions.all { it.emergency.isEmpty() && it.groups.keys == SIX_QUEUES.toSet() })
        assertEquals(null, source(DtekSource.NETWORKS.last()).version(file(data)).emergencyNoticeAt)
    }

    @Test
    fun theChannelEndsItsOwnNoticeButNotThatOfTheBanner() {
        val start = channelPost("2026-12-26T07:50:00+00:00", "Одещина: екстрені відключення")
        val source = source()
        channel = start
        assertEquals(LocalDateTime(2026, 12, 26, 9, 50), source.version(file(banner = SOMEWHERE)).emergencyNoticeAt)

        channel = start + channelPost("2026-12-26T07:55:00+00:00", "Одещина: повертаємось до графіків")
        assertEquals(LocalDateTime(2026, 12, 26, 10, 0, 10), source.version(file(banner = SOMEWHERE)).emergencyNoticeAt)

        val ended = source.version(file())
        assertEquals(null, ended.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 26, 9, 55), ended.publishedAt)
    }

    @Test
    fun theBannerForTheWholeNetworkCountsMoreThanTheChannel() {
        channel = channelPost("2026-12-26T07:50:00+00:00", "Одещина: екстрені відключення")

        val version = source().version(file(banner = EVERYWHERE))

        assertEquals(SIX_QUEUES.toSet(), version.emergency)
        assertEquals(null, version.emergencyNoticeAt)
    }

    /** Hours without the channel could be hours that do not apply. */
    @Test
    fun withoutTheChannelThereAreNoHours() {
        channel = "<html></html>"
        assertRejected("no messages", file())

        channelStatus = HttpStatusCode.ServiceUnavailable
        assertFailsWith<SourceFetchException> { source().fetch(file()) }
    }

    @Test
    fun aFileThatIsNotRenewedIsAFetchError() {
        clock.time = readAt + 20.minutes
        assertEquals(listOf(TODAY, TOMORROW), source().fetch(file()).versions.map { it.date })

        clock.time = readAt + 20.minutes + 1.seconds
        assertFailsWith<SourceFetchException> { source().fetch(file()) }
    }

    @Test
    fun aFileFromTheFutureIsAFetchError() {
        clock.time = readAt - 5.minutes
        assertEquals(listOf(TODAY, TOMORROW), source().fetch(file()).versions.map { it.date })

        clock.time = readAt - 5.minutes - 1.seconds
        assertFailsWith<SourceFetchException> { source().fetch(file()) }
        assertFailsWith<SourceFetchException> { source().fetch(file(readAt = Instant.DISTANT_FUTURE)) }
    }

    @Test
    fun aPageOfAnotherDayIsAFetchError() {
        // 00:01 in Kyiv, while the page is still the one of the day before.
        val midnight = Instant.parse("2026-12-26T22:01:00Z")
        clock.time = midnight

        assertFailsWith<SourceFetchException> { source().fetch(file(readAt = midnight)) }
    }

    @Test
    fun aFailedRequestOrABodyThatIsNotJsonIsAFetchError() {
        for (text in listOf("", "<html></html>", "[]")) assertFailsWith<SourceFetchException>(text) { source().fetch(text) }

        status = HttpStatusCode.NotFound
        assertFailsWith<SourceFetchException> { source().fetch(file()) }
    }

    @Test
    fun anythingUnknownRejectsTheFile() {
        val elevenGroups = day().replace(Regex(""", "GPV6\.2": \{[^}]*}"""), "")
        val twentyThreeHours = hours().replace(""", "24": "yes"""", "")
        val anotherGroup = day().replace("GPV6.2", "GPV7.1")
        val short = day(mapOf("3.1" to twentyThreeHours))
        val unknownValue = day(mapOf("3.1" to hours(mapOf(7 to "off"))))

        assertRejected("attention", file().replace(Regex(""", "attention": .*"""), "}"))
        assertRejected("text", file().replace(Regex(""""attention": .*"""), """"attention": {}}"""))
        assertRejected("readAt", file().replace(readAt.toString(), "10:00"))
        assertRejected("not midnight", file(today = "1798236060"))
        assertRejected("not midnight", file("""{"1798236060": ${day()}}"""))
        assertRejected("not midnight", file("""{"${Long.MAX_VALUE}": ${day()}}"""))
        assertRejected("not midnight", file("""{"26.12.2026": ${day()}}"""))
        assertRejected("data", file("null"))
        assertRejected("data", file("[1]"))
        assertRejected("groups", file("""{"$TODAY_KEY": $elevenGroups}"""))
        assertRejected("groups", file("""{"$TODAY_KEY": $anotherGroup}"""))
        assertRejected("3.1", file("""{"$TODAY_KEY": $short}"""))
        assertRejected("\"off\"", file("""{"$TODAY_KEY": $unknownValue}"""))
        assertRejected("not a date and time", file().replace("26.12.2026 09:38", "сьогодні"))
    }
}

private fun ranges(vararg spans: Pair<Int, Int>): List<TimeRange> = spans.map { TimeRange(it.first, it.second) }

private val REAL_DAY =
    SIX_QUEUES.associateWith { emptyList<TimeRange>() } +
        mapOf(
            "2.1" to ranges(1020 to 1170),
            "2.2" to ranges(1020 to 1170),
            "4.1" to ranges(1140 to 1230),
            "4.2" to ranges(1140 to 1320),
            "5.1" to ranges(900 to 1050),
            "5.2" to ranges(900 to 1050),
        )

private val REAL_TOMORROW =
    mapOf(
        "1.1" to ranges(360 to 690, 930 to 1170),
        "1.2" to ranges(270 to 690, 930 to 1200),
        "2.1" to ranges(270 to 570, 870 to 1230),
        "2.2" to ranges(270 to 570, 870 to 1320),
        "3.1" to ranges(0 to 90, 480 to 750, 1080 to 1380),
        "3.2" to ranges(0 to 90, 480 to 750, 1080 to 1380),
        "4.1" to ranges(60 to 300, 540 to 900, 1200 to 1320),
        "4.2" to ranges(0 to 90, 540 to 900, 1140 to 1320),
        "5.1" to ranges(60 to 300, 660 to 960, 1290 to 1440),
        "5.2" to ranges(60 to 300, 660 to 960, 1290 to 1440),
        "6.1" to ranges(360 to 510, 720 to 1110, 1350 to 1440),
        "6.2" to ranges(360 to 510, 720 to 1110, 1350 to 1440),
    )
