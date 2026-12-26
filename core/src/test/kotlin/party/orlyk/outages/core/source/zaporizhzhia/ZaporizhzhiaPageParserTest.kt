package party.orlyk.outages.core.source.zaporizhzhia

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.formatRanges
import party.orlyk.outages.core.model.toKyivInstant
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SourceFetchException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

private const val SPECIAL_STARTS = "УВАГА! ДІЮТЬ СПЕЦІАЛЬНІ ГРАФІКИ АВАРІЙНИХ ВІДКЛЮЧЕНЬ"
private const val SPECIAL_ENDS = "УВАГА! СПЕЦІАЛЬНІ ГРАФІКИ АВАРІЙНИХ ВІДКЛЮЧЕНЬ &#8211; СКАСОВАНО!"

class ZaporizhzhiaPageParserTest {
    private val today = LocalDate(2026, 12, 17)
    private val tomorrow = LocalDate(2026, 12, 18)
    private var number = 394000

    private fun at(
        hour: Int,
        minute: Int = 0,
        day: Int = 17,
    ) = LocalDateTime(2026, 12, day, hour, minute)

    private fun sample(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/zaporizhzhia/$name.html")).use { it.readBytes().toString(Charsets.UTF_8) }

    private fun parsePage(
        page: String,
        now: LocalDateTime = at(23),
    ): CurrentResult = ZaporizhzhiaPageParser.parse(ZaporizhzhiaSource.INFO, now.toKyivInstant(), page)

    /** The page with [newestFirst], numbered in the order in which they came out. */
    private fun parse(
        vararg newestFirst: String,
        now: LocalDateTime = at(23),
    ): CurrentResult {
        val oldestFirst = newestFirst.reversed().map { it.replace("NUMBER", "${number++}") }
        return parsePage(oldestFirst.reversed().joinToString("\n"), now)
    }

    private fun post(
        title: String,
        text: String = "",
        number: String = "NUMBER",
    ): String = "<article id=\"post-$number\">\n<h2>$title</h2>\n<div class=\"content\"><p>$text</p></div>\n</article>"

    private fun first(
        day: Int,
        hours: String = "1.1: 01:00 – 02:00",
        number: String = "NUMBER",
    ): String = post("$day ГРУДНЯ ПО ЗАПОРІЗЬКІЙ ОБЛАСТІ ДІЯТИМУТЬ ГПВ", hours, number)

    private fun update(
        time: String,
        hours: String,
        day: Int = 17,
        number: String = "NUMBER",
    ): String = post("ОНОВЛЕНО ГПВ НА $day ГРУДНЯ ПО ЗАПОРІЗЬКІЙ ОБЛАСТІ (оновлено $time)", hours, number)

    private fun partOnly(
        time: String,
        hours: String,
        place: String = "Запорізького району",
    ): String =
        post(
            "ОНОВЛЕНО ГПВ НА 17 ГРУДНЯ ПО ЗАПОРІЗЬКІЙ ОБЛАСТІ (для мешканців $place)(оновлено $time)",
            "$hours<br />Для решти споживачів оприлюднений раніше графік залишається чинним.",
        )

    /** The groups with outages, such as `1.1 10:00–12:00; 3.2 14:00–16:00`. */
    private fun Map<String, List<TimeRange>>.text(): String =
        filterValues { it.isNotEmpty() }.entries.joinToString("; ") { (group, ranges) -> "$group ${ranges.formatRanges()}" }

    private fun CurrentResult.single(): ScheduleVersion {
        assertEquals(emptyList(), parseFailures)
        return versions.single()
    }

    private fun assertRejected(
        message: String,
        post: String,
    ) {
        val current = parse(first(18), post, update("08:00", "1.1: 09:00 – 10:00"))
        assertEquals(listOf(tomorrow), current.versions.map { it.date })
        assertEquals(listOf("2026-12-17: $message"), current.parseFailures.map { it.message })
    }

    @Test
    fun aPageWithHoursForAPartOfTheRegion() {
        val version = parsePage(sample("2026-12-24-part"), at(10, 15, day = 24)).single()

        assertEquals(LocalDate(2026, 12, 24), version.date)
        assertEquals(at(10, 10, day = 24), version.publishedAt)
        assertEquals(ZaporizhzhiaSource.INFO.groups, version.groups.keys.toList())
        assertEquals(
            "1.1 11:00–16:00, 23:00–24:00; 1.2 18:30–23:30; 2.1 18:00–23:00; 2.2 13:00–18:00; 3.1 14:00–19:00; " +
                "3.2 15:30–20:30; 4.1 11:00–14:30, 22:30–24:00; 4.2 11:00–13:30, 18:30–23:30; 5.1 17:30–20:30; " +
                "5.2 13:30–18:30; 6.1 14:00–19:00; 6.2 11:00–14:30, 23:00–24:00",
            version.groups.text(),
        )
        assertEquals(
            "1.2 14:30–18:30; 2.1 10:00–15:00, 23:00–24:00; 2.2 10:00–13:00, 19:00–24:00; 3.1 10:00–14:00, 19:00–24:00; " +
                "4.2 14:30–18:30; 5.2 10:00–13:30, 19:00–24:00; 6.1 19:00–19:30; 6.2 14:30–19:30",
            version.possible?.text(),
        )
    }

    @Test
    fun aPageWithEmergencyShutdowns() {
        val current = parsePage(sample("2026-12-04-emergency"), at(20, day = 4))

        assertEquals(emptyList(), current.parseFailures)
        assertEquals(listOf(LocalDate(2026, 12, 4), LocalDate(2026, 12, 5)), current.versions.map { it.date })
        // The special ones ended at 18:59 and the others did not.
        assertEquals(listOf(at(14, 5, day = 4), null), current.versions.map { it.emergencyNoticeAt })
        assertEquals(listOf(at(14, 5, day = 4), at(0, day = 4)), current.versions.map { it.publishedAt })
    }

    @Test
    fun theNewestPostIsTheWholeSchedule() {
        val version =
            parse(
                update("09:15", "1.1: 10:30 – 13:30, 17:00 – 18:30<br />2.1: не вимикається<br />6.2: 0:00–4:00."),
                update("07:00", "3.1: 08:00 – 12:00"),
                first(17, "4.1: 08:00 – 12:00"),
            ).single()

        assertEquals("1.1 10:30–13:30, 17:00–18:30; 6.2 00:00–04:00", version.groups.text())
        assertEquals(at(9, 15), version.publishedAt)
        assertNull(version.possible)
        assertNull(version.emergencyNoticeAt)
    }

    @Test
    fun theNumberTellsWhichPostIsNewer() {
        val version =
            parse(
                first(17, "1.1: 01:00 – 02:00", number = "393401"),
                update("03:42", "1.1: 03:00 – 04:00", number = "393413"),
                update("04:46", "1.1: 05:00 – 06:00", number = "393415"),
                update("23:18", "1.1: 07:00 – 08:00", number = "393404"),
            ).single()

        assertEquals("1.1 05:00–06:00", version.groups.text())
        assertEquals(at(4, 46), version.publishedAt)
    }

    @Test
    fun theFirstRowCanBeInTheHeading() {
        val heading = "Години відсутності електропостачання по чергам (підчергам) (з урахуванням часу на перемикання): "
        assertEquals(
            "1.1 09:00–14:00; 1.2 18:00–23:00",
            parse(update("05:20", "${heading}1.1: 09:00 – 14:00<br />1.2: 18:00 – 23:00")).single().groups.text(),
        )
    }

    @Test
    fun aDayWithoutOutages() {
        val planned = update("08:00", "1.1: 09:00 – 10:00")
        for (post in listOf(
            post(
                "ГРАФІКИ ПОГОДИННИХ ВІДКЛЮЧЕНЬ НА 17 грудня НЕ ЗАПЛАНОВАНІ",
                "17 грудня введення ГПВ та ГОП по Запорізькій області не заплановано",
            ),
            post("17ГРУДНЯ введення ГПВ та ГОП по Запорізькій області не заплановано"),
            post("ГРАФІКИ ПОГОДИННИХ ВІДКЛЮЧЕНЬ НЕ ЗАПЛАНОВАНІ.", "Завтра, 17 грудня, застосування ГПВ та ГОП не заплановано."),
            post(
                "ГПВ по Запорізькій області скасовано (оновлено 19:02)",
                "Графік погодинних відключень на 17 грудня по області скасовано.",
            ),
            update("19:42", "ГОП та ГПВ до кінця доби 17.12.2026 скасовано"),
            // Only the text says it.
            post("17 ГРУДНЯ ПО ЗАПОРІЗЬКІЙ ОБЛАСТІ ДІЯТИМУТЬ ГОП", "ГРАФІКИ ПОГОДИННИХ ВІДКЛЮЧЕНЬ НЕ ЗАПЛАНОВАНІ"),
        )) {
            val version = parse(post, planned).single()
            assertEquals(today, version.date, post)
            assertEquals("", version.groups.text(), post)
        }
    }

    @Test
    fun otherPostsAreSkipped() {
        val version =
            parse(
                post("ПРОГНОЗ ГПВ НА 18 ГРУДНЯ", "з 00:00 до 07:00 – 1 черга;<br />з 07:00 до 24:00 – 2.5 черги."),
                post("ДО УВАГИ ПРОМИСЛОВОСТІ ТА БІЗНЕСУ!", "18 грудня з 00:00 до 24:00 діятимуть графіки обмеження потужності (ГОП)."),
                post("17 ГРУДНЯ ПО ЗАПОРІЗЬКІЙ ОБЛАСТІ ГРАФІКИ ОБМЕЖЕННЯ ПОТУЖНОСТІ (ГОП) СКАСОВАНО"),
                post("Як повідомити про обрив дроту"),
                update("08:00", "1.1: 09:00 – 10:00<br />За прогнозом НЕК “Укренерго” 18 грудня з 00:00 до 24:00 діятимуть ГПВ."),
            ).single()

        assertEquals(today, version.date)
        assertEquals("1.1 09:00–10:00", version.groups.text())
    }

    @Test
    fun postsForPartsOfTheRegionAddUpUntilThereIsOneForAll() {
        val whole = update("08:00", "1.1: 09:00 – 12:00<br />1.2: 12:00 – 14:00")
        val parts = arrayOf(partOnly("10:00", "1.1: 11:00 – 13:00"), partOnly("09:00", "2.1: 15:00 – 16:00", "м. Вільнянськ"))

        val version = parse(*parts, whole).single()
        assertEquals("1.1 09:00–12:00; 1.2 12:00–14:00", version.groups.text())
        assertEquals("1.1 12:00–13:00; 2.1 15:00–16:00", version.possible?.text())
        assertEquals(at(10), version.publishedAt)

        assertNull(parse(update("11:00", "1.1: 09:00 – 12:00"), *parts, whole).single().possible)
        assertEquals(emptyList(), parse(*parts).versions)

        val replaced = parse(partOnly("10:30", "3.1: 11:00 – 13:00"), *parts, whole).single()
        assertEquals("2.1 15:00–16:00; 3.1 11:00–13:00", replaced.possible?.text())
    }

    @Test
    fun aDayIsRejectedAsAWhole() {
        val title = "ОНОВЛЕНО ГПВ НА 17 ГРУДНЯ ПО ЗАПОРІЗЬКІЙ ОБЛАСТІ (оновлено 09:00)"
        val row = "1.1: 10:00 – 12:00"
        assertRejected("unrecognised line \"1.2: 10:00 – 12:00 частково\"", update("09:00", "$row<br />1.2: 10:00 – 12:00 частково"))
        assertRejected("unrecognised line \"7.1: 10:00 – 12:00\"", update("09:00", "$row<br />7.1: 10:00 – 12:00"))
        assertRejected("unrecognised line \"з 10:00–12:00 без світла\"", update("09:00", "$row<br />з 10:00–12:00 без світла"))
        assertRejected("unrecognised line \"Лише для мешканців Вільнянська\"", update("09:00", "$row<br />Лише для мешканців Вільнянська"))
        assertRejected("unrecognised line \"Для інших черг – без змін\"", update("09:00", "$row<br />Для інших черг – без змін"))
        assertRejected(
            "unrecognised line \"Для Запорізького району оновлено ГПВ\"",
            update("09:00", "Для Запорізького району оновлено ГПВ<br />$row"),
        )
        assertRejected("group 1.1 is listed twice", update("09:00", "$row<br />$row"))
        assertRejected("no hours in \"$title\"", update("09:00", ""))
        for (partly in listOf(
            "ГПВ для другої черги скасовано",
            "ГПВ 2 черги скасовано",
            "ГПВ по м. Вільнянськ скасовано",
            "ГПВ на 17 грудня до 16:00 скасовано",
            "ГПВ діють за раніше оприлюдненим графіком, ГОП скасовано",
            "Зміни до ГПВ на 17 грудня не заплановані",
        )) {
            assertRejected("no hours in \"$title\"", update("09:00", partly))
        }
        for (headline in listOf(
            "ГПВ НА 17 ГРУДНЯ ДЛЯ БЕРДЯНСЬКА",
            "ДІЮТЬ ГАВ. ОНОВЛЕНО ГПВ НА 17 ГРУДНЯ",
            "ПРОГНОЗОВАНІ ГПВ НА 17 ГРУДНЯ",
        )) {
            assertRejected("unknown headline \"$headline\"", post(headline, row))
        }
    }

    @Test
    fun aRowOfAnyLengthIsRead() {
        val row = "1.1: " + List(1000) { "10:00 – 12:00" }.joinToString()
        assertRejected("unrecognised line \"$row\"", update("09:00", row))
    }

    @Test
    fun monthsWithoutANewPost() {
        val current = parse(post("ГРАФІКИ ПОГОДИННИХ ВІДКЛЮЧЕНЬ НА 17 ГРУДНЯ НЕ ЗАПЛАНОВАНІ"), now = LocalDateTime(2027, 6, 1, 12, 0))
        assertEquals(CurrentResult(emptyList(), emptyList()), current)
    }

    @Test
    fun aScheduleThatDoesNotTellItsDayIsAFailureUntilThereIsANewerOne() {
        val unknown = post("ОНОВЛЕНО ГПВ ПО ЗАПОРІЗЬКІЙ ОБЛАСТІ", "1.1: 10:00 – 12:00")
        val older = update("08:00", "1.1: 09:00 – 10:00")

        val current = parse(first(18), unknown, older)
        assertEquals(listOf(today, tomorrow), current.versions.map { it.date })
        assertEquals(listOf("no single day in the post \"ОНОВЛЕНО ГПВ ПО ЗАПОРІЗЬКІЙ ОБЛАСТІ\""), current.parseFailures.map { it.message })

        assertEquals("1.1 11:00–12:00", parse(update("10:00", "1.1: 11:00 – 12:00"), unknown, older).single().groups.text())
        // Its title and its text are for two different days.
        assertEquals(1, parse(update("09:00", "Оновлено ГПВ на 16 грудня.<br />1.1: 10:00 – 12:00")).parseFailures.size)
    }

    @Test
    fun anUpdateBeforeMidnightIsFromTheDayBefore() {
        val update = update("23:18", "1.1: 09:00 – 10:00", day = 18)

        assertEquals(at(23, 18), parse(update, now = at(23, 20)).single().publishedAt)
        assertEquals(at(23, 18), parse(update, now = at(6, 0, day = 18)).single().publishedAt)
        assertEquals(
            at(0, 10, day = 18),
            parse(update("00:10", "1.1: 09:00 – 10:00", day = 18), update, now = at(6, 0, day = 18)).single().publishedAt,
        )
    }

    @Test
    fun aTimeCanBeALittleAheadOfTheClock() {
        assertEquals(at(12, 10), parse(update("12:10", "1.1: 13:00 – 14:00"), now = at(12)).single().publishedAt)
    }

    @Test
    fun aFirstPostHasNoTime() {
        assertEquals(at(0), parse(first(18)).single().publishedAt)
    }

    @Test
    fun theTurnOfTheYear() {
        val page =
            "<article id=\"post-2\"><h2>1 СІЧНЯ ПО ЗАПОРІЗЬКІЙ ОБЛАСТІ ДІЯТИМУТЬ ГПВ</h2>1.1: 09:00 – 10:00</article>" +
                update("20:00", "1.2: 21:00 – 22:00", day = 31, number = "1")

        assertEquals(listOf(LocalDate(2026, 12, 31), LocalDate(2027, 1, 1)), parsePage(page, at(22, day = 31)).versions.map { it.date })
        val version = parsePage(page, LocalDateTime(2027, 1, 1, 8, 0)).single()
        assertEquals(LocalDate(2027, 1, 1), version.date)
        assertEquals(at(0, day = 31), version.publishedAt)
    }

    @Test
    fun emergencyShutdownsStartAndEnd() {
        val schedule = update("05:00", "1.1: 09:00 – 10:00")
        val starts = post("$SPECIAL_STARTS (оновлено о 15:06)")
        val other = post("ВВЕДЕНО ГРАФІКИ АВАРІЙНИХ ВІДКЛЮЧЕНЬ (оновлено 16:00)", "Введено графіки аварійних відключень (ГАВ).")
        val ends = post("$SPECIAL_ENDS (оновлено о 19:06)")

        assertEquals(at(15, 6), parse(starts, schedule).single().emergencyNoticeAt)
        assertEquals(at(15, 6), parse(starts, schedule).single().publishedAt)
        assertEquals(at(15, 6), parse(ends, other, starts, schedule).single().emergencyNoticeAt)
        val ended = parse(ends, starts, schedule).single()
        assertNull(ended.emergencyNoticeAt)
        assertEquals(at(19, 6), ended.publishedAt)
    }

    @Test
    fun theEndOfOneKindCanNameTheOther() {
        val schedule = update("05:00", "1.1: 09:00 – 10:00")
        val starts = post("ЗАПРОВАДЖЕНО ГАВ ТА СГАВ (оновлено о 15:06)")
        val oneEnds = post("СГАВ скасовано, продовжують діяти ГАВ (оновлено о 17:00)")
        val bothEnd =
            post("Застосування графіків аварійних відключень та спеціальних графіків аварійних відключень скасовано (оновлено о 18:00)")

        assertEquals(at(15, 6), parse(oneEnds, starts, schedule).single().emergencyNoticeAt)
        assertNull(parse(bothEnd, oneEnds, starts, schedule).single().emergencyNoticeAt)
    }

    @Test
    fun aScheduleCanAnnounceEmergencyShutdowns() {
        val hours = "1.1: 09:00 – 10:00<br />По Запорізькій області запроваджено графіки аварійних відключень (ГАВ)."
        assertEquals(at(16, 27), parse(update("16:27", hours)).single().emergencyNoticeAt)
    }

    @Test
    fun emergencyShutdownsOnlyForIndustryDoNotCount() {
        val industry =
            post(
                "Увага! По Запорізькій області застосовано графіки аварійних відключень (оновлено 14:00)",
                "Сьогодні, 17 грудня, по Запорізькій області для промислових споживачів введені графіки аварійних відключень (ГАВ).",
            )
        assertNull(parse(industry, update("05:00", "1.1: 09:00 – 10:00")).single().emergencyNoticeAt)
    }

    @Test
    fun theEndForSomeQueuesIsNotTheEnd() {
        val schedule = update("05:00", "1.1: 09:00 – 10:00")
        val starts = post("$SPECIAL_STARTS (оновлено о 15:06)")
        val someQueues = post("СГАВ для першої черги скасовано (оновлено о 17:00)")

        assertEquals(at(15, 6), parse(someQueues, starts, schedule).single().emergencyNoticeAt)
    }

    @Test
    fun emergencyShutdownsOfTheDayBeforeDoNotCount() {
        val schedule = update("05:00", "1.1: 09:00 – 10:00")
        val starts = post("$SPECIAL_STARTS (оновлено о 15:06)")

        assertNull(parse(schedule, first(17), starts).single().emergencyNoticeAt)
        assertNull(parse(schedule, starts, now = at(14)).single().emergencyNoticeAt)
    }

    @Test
    fun anAnnouncementBelowAnEarlierUpdateIsFromTheSameEvening() {
        val current =
            parse(
                update("21:30", "1.1: 09:00 – 10:00", day = 18),
                post("$SPECIAL_ENDS (оновлено о 22:28)"),
                first(18),
                post("$SPECIAL_STARTS (оновлено о 15:06)"),
                update("20:02", "1.1: 09:00 – 10:00"),
            )

        val version = current.versions.first()
        assertEquals(today, version.date)
        assertNull(version.emergencyNoticeAt)
        assertEquals(at(22, 28), version.publishedAt)
    }

    @Test
    fun aPageWithoutPosts() {
        assertFailsWith<SourceFetchException> { parsePage("<html>Технічні роботи</html>") }
    }
}
