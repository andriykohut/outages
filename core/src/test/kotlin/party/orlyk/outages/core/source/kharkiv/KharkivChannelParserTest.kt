package party.orlyk.outages.core.source.kharkiv

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.jupiter.api.assertTimeoutPreemptively
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KharkivChannelParserTest {
    private val today = LocalDate(2026, 12, 24)
    private val evening = "2026-12-23T19:31:08+00:00"

    private val sample: String =
        checkNotNull(javaClass.getResourceAsStream("/kharkiv/channel-2026-12-24.html")).use { it.readBytes().toString(Charsets.UTF_8) }

    private fun parse(
        page: String,
        today: LocalDate = this.today,
    ): CurrentResult = KharkivChannelParser.parse(KharkivSource.INFO, today, page)

    /**
     * A page of the channel with messages of a UTC time and a text each, the oldest first and with "!" as an entity, as
     * on the site.
     */
    private fun page(vararg messages: Pair<String, String>): String =
        messages.withIndex().joinToString("\n", "<html><section>", "</section></html>") { (i, message) ->
            """
            <div class="tgme_widget_message js-widget_message" data-post="kharkivenergy/${i + 1}">
            <div class="tgme_widget_message_text js-message_text" dir="auto">${message.second.replace("!", "&#33;")}</div>
            <a href="https://t.me/kharkivenergy/${i + 1}"><time datetime="${message.first}" class="time">21:31</time></a></div>
            """.trimIndent()
        }

    private val emergencyStart = "⚡ УВАГА! НА ХАРКІВЩИНІ ЗАСТОСОВАНО ГРАФІКИ АВАРІЙНИХ ВІДКЛЮЧЕНЬ ЕЛЕКТРОЕНЕРГІЇ!"
    private val emergencyEnd =
        "Аварійні обмеження електропостачання скасовані!<br/>Продовжують діяти графіки погодинних відключень. Всім гарної суботи!"

    /** The version for [today] of a page with its schedule, published in the [evening] before, and then [messages]. */
    private fun todayWith(vararg messages: Pair<String, String>): ScheduleVersion {
        val result = parse(page(evening to schedule(), *messages))
        assertEquals(emptyList(), result.parseFailures)
        return result.versions.single()
    }

    private fun lines(hours: String = "13:00-16:30"): String = SIX_QUEUES.joinToString("<br/>") { "$it $hours" }

    private fun schedule(
        day: String = "четвер, 24 грудня",
        groups: String = lines(),
        hours: String = "з 00:00 до 24:00",
        verb: String = "будуть діяти",
    ): String =
        "<i class=\"emoji\"><b>‼️</b></i> За вказівкою НЕК &quot;Укренерго&quot; у зв&#39;язку зі складною ситуацією, у $day, " +
            "$hours у Харківській області $verb графіки погодинних відключень (ГПВ). <br/><br/>" +
            "Години відсутності електропостачання по чергам/підчергам:<br/><br/>$groups<br/><br/>" +
            "ДЛЯ ПРОМИСЛОВОСТІ ТА БІЗНЕСУ з 00:00 до 24:00 діятимуть графіки обмеження потужності (ГОП)."

    private fun update(
        day: String,
        groups: String = lines(),
    ): String = "<b>⚡️</b> Увага! Оновлений графік погодинних відключень (ГПВ) у Харківській області на $day:<br/>$groups"

    private fun assertRejected(
        text: String,
        reason: String,
    ) {
        val result = parse(page(evening to text))
        assertEquals(emptyList(), result.versions, "accepted: $text")
        val message =
            result.parseFailures
                .single()
                .message
                .orEmpty()
        assertTrue(reason in message, "message was: $message")
    }

    @Test
    fun readsTheSample() {
        val result = parse(sample)

        assertEquals(emptyList(), result.parseFailures)
        val version = result.versions.single()
        assertEquals("kharkiv", version.sourceId)
        assertEquals(today, version.date)
        assertEquals(LocalDateTime(2026, 12, 24, 9, 32, 30), version.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 24, 9, 32, 30), version.publishedAt)
        assertEquals(SIX_QUEUES.toSet(), version.groups.keys)
        assertEquals(listOf(TimeRange(780, 990)), version.groups["1.1"])
        assertEquals(listOf(TimeRange(0, 150), TimeRange(570, 780), TimeRange(1200, 1410)), version.groups["6.1"])
    }

    @Test
    fun readsTodayAndTomorrow() {
        val result = parse(sample, today = LocalDate(2026, 12, 23))

        assertEquals(listOf(LocalDate(2026, 12, 23), LocalDate(2026, 12, 24)), result.versions.map { it.date })
        assertEquals(listOf(LocalDateTime(2026, 12, 23, 8, 56, 47), null), result.versions.map { it.emergencyNoticeAt })
        assertEquals(emptyList(), result.parseFailures)
    }

    @Test
    fun aFridayReadsLikeAnyDay() {
        for (friday in listOf("п&#39;ятницю", "п'ятницю", "п’ятницю", "пʼятницю")) {
            val result = parse(page("2026-12-24T18:00:00+00:00" to schedule("$friday, 25 грудня")))
            assertEquals(listOf(LocalDate(2026, 12, 25)), result.versions.map { it.date }, friday)
        }
    }

    @Test
    fun aMessageAboutAScheduleInAnUnknownFormIsAFailure() {
        val messages =
            listOf(
                "Оновлено графік погодинних відключень (ГПВ) на 24 грудня:<br/>1.1 – 17:00-20:30<br/>1.2 – 17:00-20:30",
                "Оновлено графік на 24 грудня:<br/>1.1: 17:00-20:30",
                "Зміни на 24 грудня:<br/>Підчерга 1.1 17:00-20:30",
                "Увага! Для підчерги 1.1 сьогодні відключення 17:00-20:30.",
                "Увага! 24 грудня графіки погодинних відключень (ГПВ) не застосовуватимуться.",
                "24 грудня графіки погодинних відключень не будуть діяти.",
                "Скасовано графіки погодинних відключень на 24 грудня!",
                "Аварійні відключення скасовано, графіки погодинних відключень сьогодні не діють.",
                "Аварійні відключення та графіки погодинних відключень скасовано.",
            )
        for (message in messages) {
            val result = parse(page(evening to schedule(), "2026-12-24T06:00:00+00:00" to message))
            assertTrue(
                "2026-12-24T08:00" in
                    result.parseFailures
                        .singleOrNull()
                        ?.message
                        .orEmpty(),
                message,
            )

            val withANewerSchedule = parse(page("2026-12-23T06:00:00+00:00" to message, evening to schedule()))
            assertEquals(emptyList(), withANewerSchedule.parseFailures, message)
        }
    }

    @Test
    fun aMessageThatEndsAnEmergencyIsNotAboutTheSchedule() {
        val version = todayWith("2026-12-24T06:00:00+00:00" to emergencyEnd)

        assertNull(version.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 23, 21, 31, 8), version.publishedAt)
    }

    @Test
    fun aSentenceThatCallsOffOnlyTheEmergencyIsNotAboutTheSchedule() {
        for (message in listOf(
            "⚠️Аварійні відключення скасовані: будуть діяти графіки погодинних відключень (ГПВ).",
            "Аварійні обмеження скасовано, повертаємося до графіків погодинних відключень.",
            "Графіки погодинних відключень (ГПВ) діють, аварійні відключення скасовано.",
        )) {
            val version = todayWith("2026-12-24T06:00:00+00:00" to message)

            assertEquals(listOf(TimeRange(780, 990)), version.groups["1.1"], message)
        }
    }

    @Test
    fun everyKnownWordingStartsANotice() {
        for (message in listOf(
            emergencyStart,
            "‼️Увага! На Харківщині застосовано аварійні відключення електроенергії<br/><br/>Мережеві обмеження зумовлені складною ситуацією",
            "У зв’язку зі складною ситуацією в енергосистемі, спричиненою російськими обстрілами, " +
                "наразі застосовуються аварійні відключення електроенергії.<br/><br/>Просимо ощадливо споживати електроенергію",
        )) {
            val version = todayWith("2026-12-24T07:32:30+00:00" to message)

            assertEquals(LocalDateTime(2026, 12, 24, 9, 32, 30), version.emergencyNoticeAt, message)
            assertEquals(LocalDateTime(2026, 12, 24, 9, 32, 30), version.publishedAt, message)
            assertEquals(listOf(TimeRange(780, 990)), version.groups["1.1"], message)
        }
    }

    @Test
    fun anEndClearsTheNotice() {
        val start = "2026-12-24T04:42:00+00:00" to emergencyStart
        val end = "2026-12-24T05:08:42+00:00" to emergencyEnd

        val ended = todayWith(start, end)
        assertNull(ended.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 24, 7, 8, 42), ended.publishedAt)

        val again = todayWith(start, end, "2026-12-24T10:00:00+00:00" to emergencyStart)
        assertEquals(LocalDateTime(2026, 12, 24, 12, 0), again.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 24, 12, 0), again.publishedAt)
    }

    @Test
    fun aRepeatedStartKeepsTheFirstTime() {
        val version = todayWith("2026-12-24T07:32:30+00:00" to emergencyStart, "2026-12-24T12:00:00+00:00" to emergencyStart)

        assertEquals(LocalDateTime(2026, 12, 24, 9, 32, 30), version.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 24, 9, 32, 30), version.publishedAt)
    }

    @Test
    fun anUpdatedScheduleKeepsTheNotice() {
        val version =
            todayWith(
                "2026-12-24T07:32:30+00:00" to emergencyStart,
                "2026-12-24T09:00:00+00:00" to update("24 грудня", lines("14:00-20:00")),
            )

        assertEquals(listOf(TimeRange(840, 1200)), version.groups["1.1"])
        assertEquals(LocalDateTime(2026, 12, 24, 9, 32, 30), version.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 24, 11, 0), version.publishedAt)
    }

    @Test
    fun anAnnouncementOfYesterdayDoesNotCount() {
        val version = todayWith("2026-12-23T21:30:00+00:00" to emergencyStart)

        assertNull(version.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 23, 21, 31, 8), version.publishedAt)
    }

    @Test
    fun aNoticeWithoutAScheduleForTodayIsNothing() {
        assertEquals(CurrentResult(emptyList(), emptyList()), parse(page("2026-12-24T07:32:30+00:00" to emergencyStart)))
    }

    @Test
    fun messagesThatOnlyTalkAboutEmergencyShutdownsAreIgnored() {
        for (message in listOf(
            "📌Чому застосовуються графіки аварійних відключень електроенергії?",
            "⚡️ Чому графіки аварійних відключень (ГАВ) застосовуються, а самих графіків немає?",
            "Чому на Харківщині застосовано аварійні відключення?",
            "Це може спричинити коливання напруги й аварійні відключення.",
            "Чому застосовано аварійні відключення",
            "Чому на Харківщині застосовано аварійні відключення",
            "Якщо у вашому регіоні застосовано аварійні відключення, погодинні графіки не діють.",
            "Якщо наразі застосовуються аварійні відключення, погодинні графіки не діють.",
            "Нагадаємо, вчора було застосовано аварійні відключення електроенергії.",
            "Станом на 10 ранку не застосовано аварійні відключення.",
        )) {
            assertNull(todayWith("2026-12-24T07:32:30+00:00" to message).emergencyNoticeAt, message)
        }
    }

    @Test
    fun messagesThatOnlyTalkAboutTheEndDoNotEndANotice() {
        for (message in listOf(
            "Аварійні відключення не скасовано.",
            "Аварійні відключення ще не скасовано, графіки можуть не діяти.",
            "Аварійні відключення буде скасовано після стабілізації ситуації.",
            "Аварійні відключення скасовано?",
            "Коли аварійні відключення буде скасовано?",
            "Щойно аварійні відключення будуть скасовані, ми повідомимо.",
        )) {
            val version = todayWith("2026-12-24T07:32:30+00:00" to emergencyStart, "2026-12-24T09:00:00+00:00" to message)

            assertEquals(LocalDateTime(2026, 12, 24, 9, 32, 30), version.emergencyNoticeAt, message)
        }
    }

    @Test
    fun anAnnouncementThatAlsoMentionsAnEndIsAStart() {
        for (end in listOf(
            "Щойно аварійні відключення буде скасовано, повідомимо додатково.",
            "Аварійні обмеження, які діяли вчора, скасовані.",
        )) {
            val message = "На Харківщині застосовано аварійні відключення електроенергії. $end"
            val version = todayWith("2026-12-24T07:32:30+00:00" to message)

            assertEquals(LocalDateTime(2026, 12, 24, 9, 32, 30), version.emergencyNoticeAt, message)
        }
    }

    @Test
    fun anEndCanSayMoreInItsSentence() {
        val end = "✅ Увага! Аварійні відключення на Харківщині скасовано, не забувайте про ощадливе користування"
        val version = todayWith("2026-12-24T07:32:30+00:00" to emergencyStart, "2026-12-24T09:00:00+00:00" to end)

        assertNull(version.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 24, 11, 0), version.publishedAt)
    }

    @Test
    fun anUpdateReplacesTheSchedule() {
        val result =
            parse(
                page(
                    "2026-11-25T21:32:00+00:00" to schedule("четвер, 26 листопада"),
                    "2026-11-26T06:27:00+00:00" to update("26 листопада", lines("09:30-13:00; 14:00-20:00")),
                ),
                today = LocalDate(2026, 11, 26),
            )

        val version = result.versions.single()
        assertEquals(LocalDateTime(2026, 11, 26, 8, 27), version.publishedAt)
        assertEquals(listOf(TimeRange(570, 780), TimeRange(840, 1200)), version.groups["1.1"])
    }

    @Test
    fun newYear() {
        val result = parse(page("2026-12-31T18:00:00+00:00" to schedule("п’ятницю, 1 січня")), today = LocalDate(2026, 12, 31))

        assertEquals(listOf(LocalDate(2027, 1, 1)), result.versions.map { it.date })
    }

    @Test
    fun everyDashAndTheKnownTypoAreRead() {
        for (hours in listOf(
            "06:30-10:00; 17:00-20:30",
            "06:30–10:00; 17:00–20:30",
            "06:30—10:00; 17:00—20:30;",
            "06:30-10:00;17:00-20:30",
            "06:30-10:00; 17:00:20:30",
        )) {
            val result = parse(page(evening to schedule(groups = lines(hours))))
            assertEquals(listOf(TimeRange(390, 600), TimeRange(1020, 1230)), result.versions.single().groups["6.1"], hours)
        }
    }

    @Test
    fun aGroupThatIsNotSwitchedOffHasNoOutages() {
        val groups = lines().replace("2.1 13:00-16:30", "2.1 не вимикається").replace("6.2 13:00-16:30", "6.2 не вимикається ")
        val result = parse(page(evening to schedule(groups = groups)))

        assertEquals(emptyList(), result.parseFailures)
        val version = result.versions.single()
        assertEquals(SIX_QUEUES.toSet(), version.groups.keys)
        assertEquals(setOf("2.1", "6.2"), version.groups.filterValues { it.isEmpty() }.keys)
    }

    @Test
    fun everyKnownHeadlineIsRead() {
        for (verb in listOf("будуть діяти", "діють", "діятимуть")) {
            for (hours in listOf("з 00:00 до 24:00", "з 00:00 до 23:59", "з 08:00 до 22:00", "з 06:00 до 10:00 та з 16:00 до 22:00")) {
                val result = parse(page(evening to schedule(hours = hours, verb = verb)))

                assertEquals(emptyList(), result.parseFailures, "$hours $verb")
                assertEquals(listOf(TimeRange(780, 990)), result.versions.single().groups["1.1"], "$hours $verb")
            }
        }
    }

    @Test
    fun aHeadlineThatSaysTodayIsReadOnlyIfItIsOfThatDay() {
        val text = schedule().replace("у четвер", "сьогодні")

        val result = parse(page("2026-12-24T05:33:26+00:00" to text))
        assertEquals(emptyList(), result.parseFailures)
        assertEquals(today, result.versions.single().date)

        assertRejected(text, "сьогодні")
    }

    @Test
    fun aShortListThatFillsItsHoursLeavesTheOtherGroupsWithoutOutages() {
        val groups =
            "1.1 19:00-22:00<br/>1.2 19:00-22:00<br/>2.2 08:30-10:00<br/>6.1 06:00-08:30; 16:00-19:00<br/>6.2 16:00-19:00"
        val result = parse(page(evening to schedule(groups = groups, hours = "з 06:00 до 10:00 та з 16:00 до 22:00")))

        assertEquals(emptyList(), result.parseFailures)
        val version = result.versions.single()
        assertEquals(SIX_QUEUES.toSet(), version.groups.keys)
        assertEquals(setOf("1.1", "1.2", "2.2", "6.1", "6.2"), version.groups.filterValues { it.isNotEmpty() }.keys)
        assertEquals(listOf(TimeRange(360, 510), TimeRange(960, 1140)), version.groups["6.1"])
    }

    @Test
    fun rejectsAShortListThatMayLackAGroup() {
        fun assertLacksGroups(
            hours: String,
            vararg lines: String,
        ) = assertRejected(schedule(groups = lines.joinToString("<br/>"), hours = hours), "missing groups")

        assertLacksGroups("з 17:00 до 22:00", "3.2 17:00-18:30", "5.2 19:00-22:00")
        assertLacksGroups("з 17:00 до 22:00", "3.2 17:00-18:30", "5.2 18:30-22:30")
        assertLacksGroups("з 00:00 до 24:00", "3.2 00:00-12:00", "5.2 12:00-24:00")
        assertLacksGroups("з 17:00 до 22:00", *SIX_QUEUES.take(7).map { "$it 17:00-22:00" }.toTypedArray())
        assertLacksGroups("з 17:00 до 22:00")
    }

    @Test
    fun otherMessagesAreIgnored() {
        val result =
            parse(
                page(
                    evening to schedule(),
                    "2026-12-24T07:32:00+00:00" to "⚡Електропостачання у мікрорайоні «П’ятихатки» відновлено!",
                    "2026-12-24T08:00:00+00:00" to "Аварійно-відновлювальні роботи тривали безперервно.",
                ),
            )

        assertEquals(LocalDateTime(2026, 12, 23, 21, 31, 8), result.versions.single().publishedAt)
        assertEquals(emptyList(), result.parseFailures)
    }

    @Test
    fun rejectsWhatIsNotAWholeSchedule() {
        assertRejected(schedule(groups = lines().substringBefore("<br/>6.2")), "missing groups: 6.2")
        assertRejected(schedule(groups = lines() + "<br/>1.1 10:00-12:00"), "1.1 is listed twice")
        assertRejected(schedule(groups = lines() + "<br/>7.1 10:00-12:00"), "7.1 10:00-12:00")
        assertRejected(schedule(groups = lines("17:00 20:30")), "1.1 17:00 20:30")
        assertRejected(schedule(groups = lines("20:30-17:00")), "does not end after it starts")
        assertRejected(schedule(groups = lines() + "<br/>додатково 10:00-12:00"), "додатково")
        assertRejected(schedule(groups = ""), "missing groups")
    }

    @Test
    fun rejectsAWeekdayThatDoesNotFitTheDate() {
        assertRejected(schedule("середу, 24 грудня"), "середу")
    }

    @Test
    fun aNewestScheduleThatDoesNotParseIsNotReplacedByAnOlderOne() {
        val result = parse(page(evening to schedule(), "2026-12-24T06:00:00+00:00" to update("24 грудня", lines("?"))))

        assertEquals(emptyList(), result.versions)
        assertEquals(1, result.parseFailures.size)
    }

    @Test
    fun aScheduleThatDoesNotTellItsDayIsAFailureOnlyWhileItIsTheNewest() {
        val unknown = "Нові години:<br/>" + lines()

        val newer = parse(page(evening to schedule(), "2026-12-24T06:00:00+00:00" to unknown))
        assertEquals(listOf(today), newer.versions.map { it.date })
        assertTrue(
            "does not tell its day" in
                newer.parseFailures
                    .single()
                    .message
                    .orEmpty(),
        )

        val older = parse(page("2026-12-23T06:00:00+00:00" to unknown, evening to schedule()))
        assertEquals(listOf(today), older.versions.map { it.date })
        assertEquals(emptyList(), older.parseFailures)
    }

    @Test
    fun aDayThatIsNotPublishedIsLeftOut() {
        val result = parse(page("2026-12-20T18:00:00+00:00" to schedule("понеділок, 21 грудня")))

        assertEquals(CurrentResult(emptyList(), emptyList()), result)
    }

    @Test
    fun rejectsAPageWithoutMessages() {
        assertFailsWith<ScheduleParseException> { parse("<html>Just a moment...</html>") }
        assertFailsWith<ScheduleParseException> { parse(page(evening to schedule()).replace("js-message_text", "text")) }
        assertFailsWith<ScheduleParseException> { parse(page("yesterday" to schedule())) }
        assertFailsWith<ScheduleParseException> { parse(page(evening to schedule(), "yesterday" to emergencyStart)) }
    }

    @Test
    fun readsLongLinesAboutSchedulesInTime() {
        val line = "скасов".repeat(400) + "графік".repeat(400)
        val page = page(evening to List(10) { line }.joinToString("<br/>"))

        assertEquals(CurrentResult(emptyList(), emptyList()), assertTimeoutPreemptively(Duration.ofSeconds(10)) { parse(page) })
    }
}
