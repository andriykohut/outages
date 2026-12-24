package party.orlyk.outages.core.source.kirovohrad

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KirovohradChannelParserTest {
    private val today = LocalDate(2026, 12, 24)
    private val evening = "2026-12-23T20:09:27+00:00"
    private val morning = "2026-12-24T06:00:00+00:00"

    private val sample: String =
        checkNotNull(javaClass.getResourceAsStream("/kirovohrad/channel-2026-12-24.html")).use { it.readBytes().toString(Charsets.UTF_8) }

    private fun parse(
        page: String,
        today: LocalDate = this.today,
    ): CurrentResult = KirovohradChannelParser.parse(KirovohradSource.INFO, today, page)

    /** A page of the channel with messages of a UTC time and a text each, the oldest first and with entities as on the site. */
    private fun page(vararg messages: Pair<String, String>): String =
        messages.withIndex().joinToString("\n", "<html><section>", "</section></html>") { (i, message) ->
            val text = message.second.replace("!", "&#33;").replace("\"", "&quot;")
            """
            <div class="tgme_widget_message js-widget_message" data-post="SvitloKropyvnytskyiMisto/${i + 1}">
            <div class="tgme_widget_message_text js-message_text" dir="auto">$text</div>
            <a href="https://t.me/SvitloKropyvnytskyiMisto/${i + 1}"><time datetime="${message.first}" class="time">22:09</time></a></div>
            """.trimIndent()
        }

    private fun schedule(
        groups: String = "Черга 1.1: 08-10, 16-18",
        date: String = "24.12.2026",
    ): String = "$date за розпорядженням НЕК \"Укренерго\" буде діяти наступний графік погодинних відключень (ГПВ):<br/><br/>$groups"

    private fun update(
        groups: String,
        date: String = "24.12.2026",
    ): String =
        "На $date за розпорядженням НЕК \"Укренерго\" внесено зміни до графіка погодинних відключень (ГПВ) " +
            "станом на 08:00  24.12.2026:<br/><br/>$groups"

    private fun calledOff(date: String = "24.12.2026"): String =
        "💡 Увага!<br/>За розпорядженням НЕК \"Укренерго\" $date застосування графіка погодинних відключень (ГПВ) скасовано."

    private val calledOffFromFive = "За розпорядженням НЕК \"Укренерго\" 24.12.2026 з 17:00 графіки погодинних відключень (ГПВ) скасовано."

    private fun emergencyStart(kind: String = "графік аварійних відключень (ГАВ)"): String =
        "❗Увага! Важлива інформація!<br/>24.12.2026 з 08 год. 24 хв. за розпорядженням НЕК \"Укренерго\" по режиму роботи ОЕС України " +
            "введено в дію $kind.<br/>Шановні споживачі, зверніть увагу: у разі одночасного введення в дію ГАВ та ГПВ " +
            "час відключення за вашим графіком може бути збільшено."

    private fun emergencyEnd(kind: String = "графіка аварійних відключень (ГАВ)"): String =
        "❗Увага! Важлива інформація!<br/>24.12.2026 з 12год. 58 хв. за розпорядженням НЕК \"Укренерго\" дію $kind скасовано."

    private val special = "спеціальний графік аварійних відключень (СГАВ)"
    private val ofSpecial = "спеціального графіка аварійних відключень (СГАВ)"

    /** The version for [today] of a page with a [schedule], published in the [evening] before, and then [messages]. */
    private fun todayWith(vararg messages: Pair<String, String>): ScheduleVersion {
        val result = parse(page(evening to schedule(), *messages))
        assertEquals(emptyList(), result.parseFailures)
        return result.versions.single()
    }

    private fun assertRejected(
        text: String,
        reason: String,
    ) {
        val result = parse(page(evening to schedule("Черга 1.1: 02-04"), morning to text))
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
        val (today, tomorrow) = result.versions
        assertEquals("kirovohrad", today.sourceId)
        assertEquals(LocalDate(2026, 12, 24), today.date)
        assertEquals(LocalDateTime(2026, 12, 24, 19, 19, 53), today.publishedAt)
        assertEquals(SIX_QUEUES.toSet(), today.groups.keys)
        assertEquals(setOf("2.1", "2.2"), today.groups.filterValues { it.isNotEmpty() }.keys)
        assertEquals(listOf(TimeRange(960, 1020)), today.groups["2.1"])
        assertNull(today.emergencyNoticeAt)

        assertEquals(LocalDate(2026, 12, 25), tomorrow.date)
        assertEquals(LocalDateTime(2026, 12, 24, 20, 16, 36), tomorrow.publishedAt)
        assertEquals(
            listOf(TimeRange(120, 240), TimeRange(600, 720), TimeRange(840, 960), TimeRange(1080, 1200), TimeRange(1320, 1440)),
            tomorrow.groups["4.2"],
        )
        assertEquals(listOf(TimeRange(360, 480), TimeRange(840, 960)), tomorrow.groups["5.2"])
    }

    @Test
    fun everyKnownAnnouncementOfAScheduleIsRead() {
        val order = "За розпорядженням НЕК \"Укренерго\" 24.12.2026"
        for (announcement in listOf(
            "24.12.2026 за розпорядженням НЕК \"Укренерго\" буде діяти наступний графік погодинних відключень (ГПВ):",
            "На 24.12.2026 за розпорядженням НЕК \"Укренерго\" внесено зміни до графіка погодинних відключень (ГПВ) станом на 23:39  23.12.2026:",
            "⚠️ 24.12.2026 - Графік погодинних відключень<br/>$order буде діяти наступний графік погодинних відключень (ГПВ):",
            "Зміни на 23:39  23.12.2026 до графіка погодинних відключень<br/>$order внесено зміни до графіка погодинних відключень (ГПВ):",
            "⚡️<br/>$order буде застосовано графік погодинних відключень (ГПВ):",
        )) {
            val text =
                "$announcement<br/><br/>Черга 1.1: 08-10<br/><br/>" +
                    "ПрАТ \"Кіровоградобленерго\" вкотре нагадує щодо необхідності раціонального споживання електроенергії.<br/>" +
                    "Чергове оновлення буде ввечері."
            val result = parse(page(evening to text))

            assertEquals(emptyList(), result.parseFailures, announcement)
            assertEquals(today, result.versions.single().date, announcement)
            assertEquals(listOf(TimeRange(480, 600)), result.versions.single().groups["1.1"], announcement)
        }
    }

    @Test
    fun hoursAreWrittenWithAndWithoutMinutes() {
        val hours =
            mapOf(
                "00-01:30, 18-18:30" to listOf(TimeRange(0, 90), TimeRange(1080, 1110)),
                "08:00-09:30, 22:00-24:00" to listOf(TimeRange(480, 570), TimeRange(1320, 1440)),
                "22-24" to listOf(TimeRange(1320, 1440)),
                "-" to emptyList(),
            )
        for ((text, ranges) in hours) {
            assertEquals(ranges, todayWith(morning to update("Черга 3.2: $text")).groups["3.2"], text)
        }
    }

    @Test
    fun anUpdateReplacesTheWholeDay() {
        val version = todayWith(morning to update("Черга 1.2: 16-17"))

        assertEquals(LocalDateTime(2026, 12, 24, 8, 0), version.publishedAt)
        assertEquals(SIX_QUEUES.toSet(), version.groups.keys)
        assertEquals(mapOf("1.2" to listOf(TimeRange(960, 1020))), version.groups.filterValues { it.isNotEmpty() })
    }

    @Test
    fun aForecastIsNotASchedule() {
        val forecast =
            "⚠️ Попередній прогноз по застосуванню графіків погодиних відключень (ГПВ) на ЧЕТВЕР, 24 грудня 2026 року.<br/>" +
                "Прогнозовано за розпорядженням НЕК \"Укренерго\" 24.12.2026 з 16:00 до 22:00 буде діяти наступний графік " +
                "погодинних відключень (ГПВ):<br/>Черга 1.1: 16-18"

        assertEquals(CurrentResult(emptyList(), emptyList()), parse(page(evening to forecast)))
    }

    @Test
    fun aScheduleThatIsCalledOffKeepsOnlyItsPastHours() {
        // 09:00 in Kyiv, in the middle of the first outage.
        val version = todayWith("2026-12-24T07:00:00+00:00" to calledOff())

        assertEquals(LocalDateTime(2026, 12, 24, 9, 0), version.publishedAt)
        assertEquals(SIX_QUEUES.toSet(), version.groups.keys)
        assertEquals(mapOf("1.1" to listOf(TimeRange(480, 540))), version.groups.filterValues { it.isNotEmpty() })
    }

    @Test
    fun everyKnownWordingCallsAScheduleOff() {
        val order = "за розпорядженням НЕК «Укренерго»"
        for (message in listOf(
            calledOff(),
            "⚡️ За розпорядженням НЕК \"Укренерго\" 24.12.2026 графіки погодинних відключень (ГПВ) скасовано.",
            "24.12.2026 за наказом НЕК \"Укренерго\" ГПВ та ГОП скасовано до окремого розпорядження.",
            "💡 24.12.2026 - Графік погодинних відключень<br/>" +
                "За розпорядженням НЕК \"Укренерго\" 24.12.2026 застосування графіка погодинних відключень (ГПВ) не планується.<br/>" +
                "ПрАТ \"Кіровоградобленерго\" вкотре нагадує щодо необхідності раціонального споживання електроенергії.",
            "Повідомляємо, що 24.12.2026 о 08:00 $order дію графіка погодинних відключень (ГПВ) тимчасово скасовано до нового розпорядження.",
        )) {
            assertTrue(todayWith(morning to message).groups.values.all { it.isEmpty() }, message)
        }
    }

    @Test
    fun aScheduleCanBeCalledOffFromALaterTime() {
        val version = todayWith(morning to calledOffFromFive)

        assertEquals(listOf(TimeRange(480, 600), TimeRange(960, 1020)), version.groups["1.1"])
        assertEquals(LocalDateTime(2026, 12, 24, 8, 0), version.publishedAt)
    }

    @Test
    fun theHoursBeforeALaterTimeAreUnknownWithoutTheSchedule() {
        val result = parse(page(morning to calledOffFromFive))

        assertEquals(emptyList(), result.versions)
        assertTrue(
            "its hours" in
                result.parseFailures
                    .single()
                    .message
                    .orEmpty(),
        )

        val later = parse(page("2026-12-24T15:05:00+00:00" to calledOffFromFive))
        assertEquals(emptyList(), later.parseFailures)
        assertEquals(SIX_QUEUES.associateWith { emptyList() }, later.versions.single().groups)
    }

    @Test
    fun aScheduleCanBeCalledOffFromATimeBeforeTheMessage() {
        for (word in listOf("о", "з")) {
            val message =
                "Повідомляємо, що 24.12.2026 $word 09:30 за розпорядженням НЕК «Укренерго» дію графіка погодинних відключень (ГПВ) " +
                    "тимчасово скасовано до нового розпорядження."

            // 09:43 in Kyiv.
            val version = todayWith("2026-12-24T07:43:00+00:00" to message)

            assertEquals(listOf(TimeRange(480, 570)), version.groups["1.1"], message)
        }
    }

    @Test
    fun tomorrowCanBeCalledOffWithAndWithoutASchedule() {
        val tomorrow = LocalDate(2026, 12, 25)
        val message = "2026-12-24T18:30:00+00:00" to calledOff("25.12.2026")
        for (page in listOf(page(message), page("2026-12-24T18:16:00+00:00" to schedule(date = "25.12.2026"), message))) {
            val version = parse(page).versions.single()

            assertEquals(tomorrow, version.date)
            assertEquals(SIX_QUEUES.associateWith { emptyList() }, version.groups)
        }
    }

    @Test
    fun aScheduleAfterOneThatWasCalledOffCounts() {
        val version =
            todayWith("2026-12-24T07:00:00+00:00" to calledOff(), "2026-12-24T08:00:00+00:00" to update("Черга 1.1: 08-09, 20-22"))

        assertEquals(listOf(TimeRange(480, 540), TimeRange(1200, 1320)), version.groups["1.1"])
    }

    @Test
    fun aMessageAboutAScheduleInAnUnknownFormIsAFailureOnlyWhileItIsTheNewest() {
        for (message in listOf(
            "Графік на сьогодні:<br/>Черга 1.1: 10-12",
            "Черги 1.1 та 1.2 будуть вимкнені до вечора.",
            "Сьогодні графіки погодинних відключень (ГПВ) не застосовуватимуться.",
            "ГПВ на 24 грудня скасовано.",
            "За розпорядженням НЕК \"Укренерго\" 24.11.2026 застосування графіка погодинних відключень (ГПВ) скасовано.",
            update("Черга 1.1: 08-10") + "<br/>З 24.12.2026 застосування ГПВ скасовано.",
            calledOff() + "<br/>Черга 1.1: 08-10",
            calledOff() + "<br/>З 18:00 24.12.2026 буде діяти новий графік погодинних відключень.",
            "З 17:00 24.12.2026 за розпорядженням НЕК \"Укренерго\" графіки погодинних відключень (ГПВ) скасовано.",
            "За розпорядженням НЕК \"Укренерго\" 24.12.2026 в 17:00 графіки погодинних відключень (ГПВ) скасовано.",
            "За розпорядженням НЕК \"Укренерго\" 24.12.2026 з 9:00 графіки погодинних відключень (ГПВ) скасовано.",
            "За розпорядженням НЕК \"Укренерго\" 24.12.2026 з 08:00 до 14:00 графіки погодинних відключень (ГПВ) скасовано.",
            "За розпорядженням НЕК \"Укренерго\" 24.12.2026 та 25.12.2026 графіки погодинних відключень (ГПВ) скасовано.",
            calledOff().replace("скасовано.", "скасовано до 16:00."),
            calledOff().replace("скасовано.", "скасовано для 5 та 6 черг."),
            "💡 Увага!<br/>24.12.2026 внесено зміни до графіка погодинних відключень (ГПВ):",
            "Графік погодинних відключень на 25.12.2026 дивіться на картинці.",
            "Прогноз ГПВ на 25.12.2026",
            "⚠️ 25.12.2026 - Графік погодинних відключень<br/>" + schedule(),
            "⚠️ 25.12.2026 - Графік погодинних відключень<br/>" + calledOff(),
            "⚠️ 25.12.2026 - Графік погодинних відключень",
            schedule(date = "22.12.2026"),
            schedule(date = "24.12.2027"),
            schedule(date = "44.12.2026"),
        )) {
            val newest = parse(page(evening to schedule(), morning to message))
            assertEquals(listOf(today), newest.versions.map { it.date }, message)
            assertTrue(
                "2026-12-24T08:00" in
                    newest.parseFailures
                        .singleOrNull()
                        ?.message
                        .orEmpty(),
                message,
            )

            val older = parse(page("2026-12-23T06:00:00+00:00" to message, evening to schedule()))
            assertEquals(emptyList(), older.parseFailures, message)
        }
    }

    @Test
    fun rejectsAScheduleThatIsNotFullyUnderstood() {
        assertRejected(update(""), "no groups")
        assertRejected(update("Черга 1.1: 08-10<br/>Черга 1.1: 12-14"), "1.1 is listed twice")
        assertRejected(update("Черга 7.1: 08-10"), "7.1")
        assertRejected(update("Черга 1.1:"), "Черга 1.1:")
        assertRejected(update("Черга 1.1: 08-10 і ввечері"), "ввечері")
        assertRejected(update("Черга 1.1: 10-08"), "does not end after it starts")
        assertRejected(update("Черга 1.1: 08-25"), "25:00")
        assertRejected(update("Черга 1.1: 08-10<br/>Для решти 12-14"), "Для решти")
        assertRejected(update("Черга 1.1: 08-10<br/>Черги 1.2, 2.1 без змін"), "без змін")
        assertRejected(update("Черга 1.1: 08-10<br/>Для решти черг графік без змін."), "без змін")
    }

    @Test
    fun everyKnownWordingStartsANotice() {
        for (message in listOf(
            emergencyStart(),
            emergencyStart(special),
            "В 06:10 застосовано СГАВ 1, 2 чергу",
            "24.12.26 в 16:27 застосовано СГАВ (спеціальний графік аварійних відключень).",
            "24.12.26 у 06:08 за розпорядженням НЕК \"Укренерго\" введено в дію ГАВ (графіки аварійних відключень).",
            "24.12.26 о 10:12 у зв’язку з дефіцитом потужності в енергосистемі України по команді Чергового Диспетчера НЕК Укренерго " +
                "по всій Кіровоградській області застосовано Графік аварійних відключень (ГАВ) в повному обсязі, " +
                "тривалість вимкнення не прогнозована.",
            "В 12:27 відключаємо приєднання по ГАВ 1, 2, 3 чергу",
            emergencyStart().replace("24 хв.", "24хв."),
            "В 08.24 застосовано СГАВ",
            "В 16:27 год. застосовано СГАВ",
        )) {
            val version = todayWith(morning to message)

            assertEquals(LocalDateTime(2026, 12, 24, 8, 0), version.emergencyNoticeAt, message)
            assertEquals(LocalDateTime(2026, 12, 24, 8, 0), version.publishedAt, message)
            assertEquals(listOf(TimeRange(480, 600), TimeRange(960, 1080)), version.groups["1.1"], message)
        }
    }

    @Test
    fun everyKnownWordingEndsANotice() {
        for (message in listOf(
            emergencyEnd(),
            "В 14:05 відміна дії графіку ГАВ",
            "В 18:38 за розпорядженням НЕК \"Укренерго\" скасовано дію ГАВ.",
        )) {
            val version = todayWith(morning to emergencyStart(), "2026-12-24T10:58:00+00:00" to message)

            assertNull(version.emergencyNoticeAt, message)
            assertEquals(LocalDateTime(2026, 12, 24, 12, 58), version.publishedAt, message)
        }
    }

    @Test
    fun aNoticeLastsUntilBothKindsOfShutdownsAreOver() {
        val both = arrayOf(morning to emergencyStart(), "2026-12-24T07:00:00+00:00" to emergencyStart(special))
        val endOfSpecial = "2026-12-24T10:00:00+00:00" to emergencyEnd(ofSpecial)

        val oneIsLeft = todayWith(*both, endOfSpecial)
        assertEquals(LocalDateTime(2026, 12, 24, 8, 0), oneIsLeft.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 24, 8, 0), oneIsLeft.publishedAt)

        val over = todayWith(*both, endOfSpecial, "2026-12-24T11:00:00+00:00" to emergencyEnd())
        assertNull(over.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 24, 13, 0), over.publishedAt)
    }

    @Test
    fun aNoticeLastsUntilTheShutdownsOfAllQueuesAreOver() {
        val some = arrayOf(morning to "В 08:00 відключаємо приєднання по ГАВ 1, 2, 3 чергу")
        val more = arrayOf(*some, "2026-12-24T07:00:00+00:00" to "В 09:00 відключаємо приєднання по ГАВ 4, 5 чергу")
        val endOfSome = "2026-12-24T10:00:00+00:00" to "В 12:00 скасовано ГАВ 1, 2, 3 чергу"
        val end = "2026-12-24T11:00:00+00:00" to "В 13:00 скасовано дію ГАВ."

        assertNull(todayWith(*some, endOfSome).emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 24, 8, 0), todayWith(*more, endOfSome).emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 24, 8, 0), todayWith(morning to emergencyStart(), endOfSome).emergencyNoticeAt)
        assertNull(todayWith(*more, end).emergencyNoticeAt)
    }

    @Test
    fun messagesThatDoNotEndTheShutdownsKeepTheNotice() {
        for (message in listOf(
            "В 12:00 включаємо приєднання по ГАВ 1, 2, 3, 4, 5 чергу",
            "Станом на 12:00 дію ГАВ не скасовано.",
            "О 12:00 дію ГАВ не скасовано.",
            "О 14:00 буде скасовано ГАВ.",
        )) {
            val version = todayWith(morning to emergencyStart(), "2026-12-24T10:00:00+00:00" to message)

            assertEquals(LocalDateTime(2026, 12, 24, 8, 0), version.emergencyNoticeAt, message)
        }
    }

    @Test
    fun otherMessagesAreIgnored() {
        val version =
            todayWith(
                morning to "У разі введення в дію ГАВ час відключення може бути збільшено. Чому застосовано ГАВ?",
                "2026-12-24T07:00:00+00:00" to "Фіксуйте показники лічильника в останні 2 дні місяця (30-31).",
                "2026-12-24T08:00:00+00:00" to
                    "За розпорядженням Кабінету Міністрів України набувають чинності оновлені графіки погодинних відключень (ГПВ), " +
                    "які будуть діяти з 06.01.26 до 01 квітня 2027 року. Перевірте, до якої черги (підчерги) належить ваша адреса.",
                "2026-12-24T09:00:00+00:00" to
                    "В 19:45 24.12.2026 отримано розпорядження застосувати Графіки обмеження потужності (ГОП) в обсязі 1, 2, 3 черг.",
            )

        assertNull(version.emergencyNoticeAt)
        assertEquals(LocalDateTime(2026, 12, 23, 22, 9, 27), version.publishedAt)
    }

    @Test
    fun aNoticeIsOnlyForTheDayOfItsMessage() {
        val version = todayWith("2026-12-23T21:30:00+00:00" to emergencyStart())

        assertNull(version.emergencyNoticeAt)
    }

    @Test
    fun rejectsAPageWithoutMessages() {
        assertFailsWith<ScheduleParseException> { parse("<html>Just a moment...</html>") }
        assertFailsWith<ScheduleParseException> { parse(page(evening to schedule()).replace("js-message_text", "text")) }
        assertFailsWith<ScheduleParseException> { parse(page("yesterday" to schedule())) }
    }
}
