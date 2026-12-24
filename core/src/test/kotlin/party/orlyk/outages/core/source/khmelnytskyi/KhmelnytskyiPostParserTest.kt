package party.orlyk.outages.core.source.khmelnytskyi

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class KhmelnytskyiPostParserTest {
    private val date = LocalDate(2026, 12, 17)
    private val dayBefore = LocalDate(2026, 12, 16)
    private val lateThatDay = LocalDateTime(2026, 12, 17, 23, 0)

    private fun parse(
        page: String,
        now: LocalDateTime = lateThatDay,
        postedOn: LocalDate = dayBefore,
    ): ScheduleVersion = KhmelnytskyiPostParser.parse(KhmelnytskyiSource.INFO, date, postedOn, now, page)

    private fun sample(day: Int): ScheduleVersion {
        val page =
            checkNotNull(
                javaClass.getResourceAsStream("/khmelnytskyi/post-$day.html"),
            ).use { it.readBytes().toString(Charsets.UTF_8) }
        return KhmelnytskyiPostParser.parse(
            KhmelnytskyiSource.INFO,
            LocalDate(2026, 12, day),
            LocalDate(2026, 12, day - 1),
            LocalDateTime(2026, 12, day, 23, 0),
            page,
        )
    }

    /** A post with [versions], the newest first as on the site. */
    private fun post(vararg versions: String): String =
        "<h1>Прогноз ГПВ</h1><div class=\"post\">" + versions.joinToString("<hr />") +
            "<p>Для промислових споживачів діятиме графік обмеження.</p></div>\n<div class=\"page__arrows-wrapper\"></div>"

    private fun version(
        lines: String,
        note: String = "",
        heading: String = "Години відсутності електроенергії:",
        day: String = "17 грудня",
    ): String =
        "<p>За розпорядженням НЕК «Укренерго» оновлено графік погодинних відключень (ГПВ) на $day$note.</p><p>$heading</p><p>$lines</p>"

    private fun added(
        lines: String,
        note: String,
    ): String = version(lines, note, "Додаткові години відсутності електроенергії:")

    private fun lines(
        hours: String,
        groups: List<String> = SIX_QUEUES,
    ): String = groups.joinToString("<br />") { "Підчерга $it – $hours." }

    private fun assertRejected(
        page: String,
        reason: String,
    ) {
        val failure = assertFailsWith<ScheduleParseException>("accepted: $page") { parse(page) }
        assertTrue(reason in failure.message.orEmpty(), "message was: ${failure.message}")
    }

    @Test
    fun groupsThatAPostDoesNotNameHaveNoOutages() {
        val version = sample(24)

        assertEquals("khmelnytskyi", version.sourceId)
        assertEquals(LocalDate(2026, 12, 24), version.date)
        assertEquals(LocalDateTime(2026, 12, 23, 0, 0), version.publishedAt)
        assertEquals(SIX_QUEUES.toSet(), version.groups.keys)
        assertEquals(listOf(TimeRange(660, 840)), version.groups["1.2"])
        assertEquals(emptyList(), version.groups["1.1"])
    }

    @Test
    fun theNewestOfSeveralWholeSchedulesCounts() {
        val version = sample(17)

        assertEquals(LocalDateTime(2026, 12, 17, 12, 30), version.publishedAt)
        assertEquals(listOf(TimeRange(180, 360), TimeRange(720, 1020), TimeRange(1260, 1440)), version.groups["1.1"])
    }

    @Test
    fun shortListsAddAndLaterListsKeepTheHoursBeforeThem() {
        val version = sample(12)

        assertEquals(LocalDateTime(2026, 12, 12, 15, 37), version.publishedAt)
        assertEquals(listOf(TimeRange(480, 720), TimeRange(1020, 1260)), version.groups["2.1"])
        assertEquals(listOf(TimeRange(540, 780), TimeRange(1020, 1320)), version.groups["4.1"])
    }

    @Test
    fun anUpdateOfTheEveningBefore() {
        val version =
            parse(post(version(lines("02:00-06:00; 12:00-17:00"), " (оновлено з 22:45)"), version(lines("01:00-05:00; 08:00-10:00"))))

        assertEquals(LocalDateTime(2026, 12, 16, 22, 45), version.publishedAt)
        assertEquals(listOf(TimeRange(120, 360), TimeRange(720, 1020)), version.groups["1.1"])
    }

    @Test
    fun anUpdateOfTheDayKeepsTheHoursBeforeIt() {
        val version =
            parse(post(version(lines("11:00-13:00"), " (оновлено з 09:15)"), version(lines("02:00-04:00; 08:00-10:00; 12:00-17:00"))))

        assertEquals(LocalDateTime(2026, 12, 17, 9, 15), version.publishedAt)
        assertEquals(listOf(TimeRange(120, 240), TimeRange(480, 555), TimeRange(660, 780)), version.groups["1.1"])
    }

    @Test
    fun anUpdateOfTheDayThatListsPastHoursIsTheWholeDay() {
        val version =
            parse(post(version(lines("06:00-08:00; 14:00-15:00"), " (оновлення, 12:30)"), version(lines("02:00-04:00; 09:00-11:00"))))

        assertEquals(listOf(TimeRange(360, 480), TimeRange(840, 900)), version.groups["1.1"])
    }

    @Test
    fun aTimeThatGoesBackIsAfterMidnight() {
        val page =
            post(
                version(lines("11:00-13:00"), " (оновлено з 09:15)"),
                version(lines("03:00-05:00; 18:00-20:00"), " (оновлення, 23:53)"),
                version(lines("18:00-20:00")),
            )

        assertEquals(LocalDateTime(2026, 12, 17, 9, 15), parse(page).publishedAt)
        assertEquals(listOf(TimeRange(180, 300), TimeRange(660, 780)), parse(page).groups["1.1"])
    }

    @Test
    fun aTimeStillToComeIsFromTheDayBefore() {
        val page = post(version(lines("18:00-20:00"), " (оновлено з 14:30)"), version(lines("02:00-04:00")))

        for (now in listOf(LocalDateTime(2026, 12, 16, 16, 0), LocalDateTime(2026, 12, 17, 10, 0))) {
            val version = parse(page, now)
            assertEquals(LocalDateTime(2026, 12, 16, 14, 30), version.publishedAt)
            assertEquals(listOf(TimeRange(1080, 1200)), version.groups["1.1"])
        }
    }

    @Test
    fun anUpdateCanBeReadBeforeItsTime() {
        val first = version(lines("10:00-13:00; 20:00-22:00"))
        val morning = version(lines("10:00-13:00; 16:00-18:00"), " (оновлено з 09:15)")
        val update = version(lines("16:00-18:00"), " (оновлено з 12:30)")

        for (page in listOf(post(update, morning, first), post(update, first))) {
            for (now in listOf(LocalDateTime(2026, 12, 17, 12, 10), lateThatDay)) {
                val version = parse(page, now)
                assertEquals(LocalDateTime(2026, 12, 17, 12, 30), version.publishedAt)
                assertEquals(listOf(TimeRange(600, 750), TimeRange(960, 1080)), version.groups["1.1"])
            }
        }
    }

    @Test
    fun anUpdateAfterOneOfTheDayIsOfTheDay() {
        val page =
            post(
                version(lines("18:00-20:00"), " (оновлено з 17:30)"),
                version(lines("16:00-17:00; 19:00-20:00"), " (оновлено з 09:15)"),
                version(lines("02:00-04:00")),
            )

        val version = parse(page, LocalDateTime(2026, 12, 17, 15, 0))
        assertEquals(LocalDateTime(2026, 12, 17, 17, 30), version.publishedAt)
        assertEquals(listOf(TimeRange(120, 240), TimeRange(960, 1020), TimeRange(1080, 1200)), version.groups["1.1"])
    }

    @Test
    fun anUpdateIsNotFromBeforeThePost() {
        val page = post(version(lines("10:00-12:00; 18:00-20:00"), " (оновлено з 16:00)"), version(lines("18:00-20:00")))

        assertEquals(LocalDateTime(2026, 12, 17, 16, 0), parse(page, postedOn = date).publishedAt)
        assertEquals(LocalDateTime(2026, 12, 16, 16, 0), parse(page).publishedAt)
    }

    @Test
    fun aDateInTheLineCountsBeforeItsTime() {
        val page = post(version(lines("18:00-20:00"), " (оновлено о 17:30, 17.12.2026)"), version(lines("02:00-04:00")))

        assertEquals(LocalDateTime(2026, 12, 17, 17, 30), parse(page, LocalDateTime(2026, 12, 17, 10, 0)).publishedAt)
    }

    @Test
    fun aDateInTheLineCounts() {
        val version = parse(post(version(lines("23:30-24:00"), " (оновлено о 23:00, 16.12.2026)"), version(lines("02:00-04:00"))))

        assertEquals(LocalDateTime(2026, 12, 16, 23, 0), version.publishedAt)
        assertEquals(listOf(TimeRange(1410, 1440)), version.groups["1.1"])
    }

    @Test
    fun anUpdateWithoutATimeReplacesTheSchedule() {
        val version = parse(post(version(lines("18:00-20:00")), version(lines("02:00-04:00"))))

        assertEquals(LocalDateTime(2026, 12, 16, 0, 0), version.publishedAt)
        assertEquals(listOf(TimeRange(1080, 1200)), version.groups["1.1"])
    }

    @Test
    fun addedHoursAreJoinedWithThoseTheyTouchOrOverlap() {
        val version =
            parse(
                post(
                    added("Підчерга 2.1 - 07:30-11:00<br />Підчерга 2.2 - 11:00-12:00", " (оновлено з 07:30)"),
                    version(lines("03:00-06:00; 08:00-11:00; 15:00-18:00")),
                ),
            )

        assertEquals(LocalDateTime(2026, 12, 17, 7, 30), version.publishedAt)
        assertEquals(listOf(TimeRange(180, 360), TimeRange(450, 660), TimeRange(900, 1080)), version.groups["2.1"])
        assertEquals(listOf(TimeRange(180, 360), TimeRange(480, 720), TimeRange(900, 1080)), version.groups["2.2"])
        assertEquals(listOf(TimeRange(180, 360), TimeRange(480, 660), TimeRange(900, 1080)), version.groups["1.1"])
    }

    @Test
    fun aGroupThatAnUpdateDoesNotNameHasNoMoreOutages() {
        val page =
            post(
                version(lines("19:00-22:00", SIX_QUEUES - "2.1"), " (16:00)"),
                version(lines("08:00-10:00; 18:00-20:00")),
            )

        assertEquals(listOf(TimeRange(480, 600)), parse(page).groups["2.1"])
    }

    @Test
    fun anUpdateWithoutAHeadingNeedsAllGroups() {
        val all = "<p>За розпорядженням НЕК «Укренерго» оновлено графік (ГПВ) на 17 грудня (оновлено з 11:00).</p><p>${lines(
            "12:00-14:00",
        )}</p>"

        assertEquals(listOf(TimeRange(720, 840)), parse(post(all, version(lines("18:00-20:00")))).groups["1.1"])
        assertRejected(post(all.replace("Підчерга 6.2 – 12:00-14:00.", ""), version(lines("18:00-20:00"))), "11 groups")
    }

    @Test
    fun readsTheSpellingsSeen() {
        val spellings =
            mapOf(
                "Підчерга 1.1 –18:00-21:00; 23:00-24:00." to listOf(TimeRange(1080, 1260), TimeRange(1380, 1440)),
                "Підчерга 1.1. - 00:00-01:00" to listOf(TimeRange(0, 60)),
                "Підчерга 1.1 – 9:00-10:00" to listOf(TimeRange(540, 600)),
                "Підчерга 1.1 - 00:00 - 02:00" to listOf(TimeRange(0, 120)),
                "Підчерга 1.1 - 22:00-00:00." to listOf(TimeRange(1320, 1440)),
                "Підчерга 1.1 – вимкнень немає." to emptyList(),
                "Підчерга 1.1 – без відключень." to emptyList(),
            )
        for ((line, hours) in spellings) {
            val version = parse(post(version("$line<br />Підчерга 1.2 – 10:00-12:00.", day = "17.12.2026 р.")))
            assertEquals(hours, version.groups["1.1"], line)
        }
    }

    @Test
    fun rejectsListsOfUnknownMeaning() {
        val first = version(lines("18:00-20:00"))

        assertRejected(post(added(lines("10:00-12:00", SIX_QUEUES.take(8)), " (оновлено з 09:00)"), first), "8 groups")
        assertRejected(post(added(lines("10:00-12:00", SIX_QUEUES.take(2)), "")), "no schedule below")
        assertRejected(post(version(""), first), "no group lines")
        assertRejected(post(version(lines("10:00-12:00") + "<br />Підчерга 1.1 – 14:00-15:00.")), "1.1 is listed twice")
    }

    @Test
    fun rejectsLinesItDoesNotKnow() {
        assertRejected(post(version(lines("10:00-12:00") + "<br />Підчерга 7.1 – 14:00-15:00.")), "Підчерга 7.1")
        assertRejected(post(version(lines("10:00-12:00") + "<br />Черга 1.1 без змін")), "Черга 1.1")
        assertRejected(post(version(lines("10:00-12:00") + "<br />додатково 14:00-15:00")), "додатково 14:00-15:00")
        assertRejected(post(version(lines("10:00 12:00"))), "Підчерга 1.1")
        assertRejected(post(version(lines("12:00-10:00"))), "does not end after it starts")
    }

    @Test
    fun rejectsLinesThatCanBeAboutGroupsItDoesNotName() {
        val one = "Підчерга 1.1 – 10:00-12:00."

        assertRejected(post(version("$one<br />Для решти підчерг графік діє як раніше.")), "Для решти підчерг")
        assertRejected(post(version("$one<br />Для інших графік без змін.")), "Для інших графік")
        assertRejected(post(version("$one<br />Підчерга 1,2 – 10.00-12.00.")), "Підчерга 1,2")
        assertRejected(post(version("$one<br />Підчерга 1.2. 10.00-12.00.")), "Підчерга 1.2")
    }

    @Test
    fun rejectsAnyLineBeforeTheFirstVersion() {
        for (line in listOf("Підчерга 1.1 – 10:00-12:00.", "Графік скасовано.")) {
            assertRejected(post("<p>$line</p>" + version(lines("10:00-12:00"))), "before the first version")
        }
    }

    @Test
    fun rejectsAVersionForAnotherDayOrTime() {
        assertRejected(post(version(lines("10:00-12:00"), day = "18 грудня")), "18 грудня")
        assertRejected(post(version(lines("10:00-12:00"), day = "18.12.2026 р.")), "18.12.2026")
        assertRejected(post(version(lines("10:00-12:00"), day = "завтра")), "завтра")
        assertRejected(post(version(lines("10:00-12:00"), " (оновлено з 25:10)"), version(lines("10:00-12:00"))), "25:10")
        assertRejected(post(version(lines("16:00-18:00"), " (оновлено з 12.30)"), version(lines("10:00-13:00"))), "12.30")
        assertRejected(post(version(lines("10:00-12:00"), " (оновлено о 09:00, 10.12.2026)"), version(lines("10:00-12:00"))), "10.12.2026")
    }

    @Test
    fun rejectsAPageThatIsNotAPost() {
        assertRejected("<html>Just a moment...</html>", "no post on the page")
        assertRejected("<div class=\"post\"></div><div class=\"page__arrows-wrapper\"></div>", "no schedule in the post")
    }
}
