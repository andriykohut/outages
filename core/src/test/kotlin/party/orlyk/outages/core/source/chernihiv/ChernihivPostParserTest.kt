package party.orlyk.outages.core.source.chernihiv

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.source.channelMessages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ORDER = "За вказівкою НЕК \"Укренерго\", "
private const val FOOTER =
    "<br/><br/>⚠️ Якщо ситуація в енергосистемі змінюватиметься, графік коригуватиметься, тож просимо слідкувати 🙏 за " +
        "нашими офіційними ресурсами. <br/><br/>🤔 Нагадуємо, що перевірити інформацію щодо черг відключень ГПВ можна:<br/>" +
        "🔸 на нашому сайті – https://chernihivoblenergo.com.ua/blackouts"

/** The text of the operator's message with the schedule of [day], such as "15 грудня". */
internal fun announced(day: String): String = "${ORDER}$day в області діятиме Графік погодинних відключень (ГПВ) ☝️.$FOOTER"

/** The text of the operator's message with changes "на 15 грудня", or whatever [day] says, one of [sentences] a line. */
internal fun changed(
    day: String,
    vararg sentences: String,
): String =
    "📊 ${ORDER}маємо зміни у Графіку погодинних відключень (ГПВ) $day ☝️. <br/><br/>${sentences.joinToString("<br/>") { "🕗 $it" }}$FOOTER"

/** The text of the operator's message that emergency shutdowns started. */
internal val emergencyStarts =
    "⚠️ $ORDER у Чернігівській області застосовано 10 черг Графіка аварійних відключень (ГАВ).<br/><br/>Нагадаємо: ГАВ діє до " +
        "окремого розпорядження НЕК \"Укренерго\"."

/** The operator's message number [id], published at the UTC time [at], as the channel's page has it. */
internal fun message(
    id: Int,
    at: String,
    text: String,
    vararg photos: String,
): String =
    """
    <div class="tgme_widget_message js-widget_message" data-post="chernigivoblenergo/$id">
    ${photos.joinToString("") {
        "<a class=\"tgme_widget_message_photo_wrap blured\" style=\"width:471px;background-image:url('$it')\"></a>"
    }}
    <div class="tgme_widget_message_text js-message_text" dir="auto">${text.replace("!", "&#33;").replace("\"", "&quot;")}</div>
    <a href="https://t.me/chernigivoblenergo/$id"><time datetime="$at" class="time">22:09</time></a></div>
    """.trimIndent()

class ChernihivPostParserTest {
    private val fifteenth = LocalDate(2026, 12, 15)
    private val sixteenth = LocalDate(2026, 12, 16)

    private fun parse(
        text: String,
        at: String = "2026-12-15T08:00:00+00:00",
        vararg photos: String,
    ): ChernihivPost? = ChernihivPostParser.parse(channelMessages("chernigivoblenergo", message(1, at, text, *photos)).single())

    /** The changes in a post, each as its day of the month, groups, start and end, and "part" if it is not for the whole region. */
    private fun changes(
        text: String,
        at: String = "2026-12-15T08:00:00+00:00",
    ): List<String> {
        val post = assertNotNull(parse(text, at))
        assertEquals(emptyList(), post.unread.map { it.message })
        assertNull(post.schedule)
        return post.changes.map { "${it.date.day}: ${it.groups.joinToString()} ${it.from}-${it.until}${if (it.part) " part" else ""}" }
    }

    @Test
    fun readsTheAnnouncementOfAPicture() {
        val post = assertNotNull(parse(announced("16 грудня"), photos = arrayOf("https://example.org/1.jpg")))

        assertEquals(LocalDateTime(2026, 12, 15, 10, 0), post.at)
        assertEquals(sixteenth, post.schedule?.date)
        assertEquals("https://example.org/1.jpg", post.schedule?.picture)
        assertNull(parse(announced("16 грудня"))?.schedule?.picture)
        assertNull(
            parse(announced("16 грудня"), photos = arrayOf("https://example.org/1.jpg", "https://example.org/2.jpg"))?.schedule?.picture,
        )
    }

    @Test
    fun aChangeWithoutQueuesIsANewPicture() {
        val texts =
            listOf(
                changed("на 15 грудня") + "Зміни значні, отож передивіться свій графік!",
                "Оскільки, за вказівкою НЕК \"Укренерго\", сьогодні маємо значні зміни у Графіку погодинних відключень (ГПВ), перевірте свій!",
            )
        for (text in texts) {
            val post = assertNotNull(parse(text, photos = arrayOf("https://example.org/1.jpg")))
            assertEquals(fifteenth, post.schedule?.date, text)
            assertEquals(emptyList(), post.changes)
        }
    }

    @Test
    fun readsEveryKindOfChange() {
        assertEquals(
            listOf("15: 1.1, 1.2, 2.1 1080-1260", "15: 3.2 1320-1440", "15: 4.1 750-null", "15: 5.1, 5.2 null-1200", "15: 6.2 null-1440"),
            changes(
                changed(
                    "на 15 грудня",
                    "З 18:00 до 21:00 додатково відключаються черги 1/1, 1/2 та 2/1.",
                    "З 22:00 до 00:00 додатково відключається черга 3/2.",
                    "З 12:30 починається відключення для черги 4/1.",
                    "До 20:00 продовжується відключення для черг 5/1 та 5/2.",
                    "До 00:00 продовжується відключення для черги 6/2.",
                ),
            ),
        )
    }

    /** Each of these was in the channel from October to December 2026. */
    @Test
    fun readsOtherWaysToWriteAChange() {
        val sentences =
            mapOf(
                "З 08:00 до 9:30 відключається черга 6/1." to "6.1 480-570",
                "З 12:00 до 14:00 додатково відключаюється черга 5/1." to "5.1 720-840",
                "З 07:30 до 09:00 додатково відключаються черга 2/2." to "2.2 450-540",
                "З 7:00 відключаються черги 4/1 та 4/2." to "4.1, 4.2 420-null",
                "З 13:00 відключилися черги 2/1 і 2/2." to "2.1, 2.2 780-null",
                "З 11:30 додатково відключається черга 3/1." to "3.1 690-null",
                "3 15:00 починається відключення для черги 1/2." to "1.2 900-null",
                "З 7:40 починається відключаюення для черги 6/1." to "6.1 460-null",
                "До 22:00 продовжуються відключення для черг 4/1, 4/2 та 6/1." to "4.1, 4.2, 6.1 null-1320",
                "До 17:00 продовжаться відключення для черг 1/1 і 1/2." to "1.1, 1.2 null-1020",
                "До 22:00 продовжується відключення у черги 3/2." to "3.2 null-1320",
                "До 3:00 продовжується, відключення для, черг 5/1 та 5/2." to "5.1, 5.2 null-180",
            )
        for ((sentence, change) in sentences) {
            assertEquals(listOf("15: $change"), changes(changed("на 15 грудня", sentence), at = "2026-12-15T00:30:00+00:00"), sentence)
        }
    }

    @Test
    fun aTimeOfTwoDaysIsOnTheFirstOneOnWhichItIsNotOver() {
        val sentences =
            arrayOf("До 23:00 продовжується відключення для черги 4/2.", "До 01:30 продовжується відключення для черг 1/1 та 1/2.")
        for (days in listOf("на 15 і 16 грудня", "на 15 грудня та 16 грудня")) {
            assertEquals(
                listOf("15: 4.2 null-1380", "16: 1.1, 1.2 null-90"),
                changes(changed(days, *sentences), at = "2026-12-15T20:02:00+00:00"),
            )
        }
    }

    @Test
    fun anOutageThatHasJustBegunIsOnTheDayOfThePublication() {
        val sentences =
            arrayOf(
                "З 22:00 до 00:30 додатково відключається черга 1/1.",
                "З 22:00 відключилися черги 2/1 і 2/2.",
                "З 07:00 починається відключення для черги 3/1.",
                "З 00:30 до 02:00 додатково відключається черга 4/1.",
            )
        assertEquals(
            listOf("15: 1.1 1320-30", "15: 2.1, 2.2 1320-null", "16: 3.1 420-null", "16: 4.1 30-120"),
            changes(changed("на 15 і 16 грудня", *sentences), at = "2026-12-15T20:02:00+00:00"),
        )
    }

    @Test
    fun aChangeThatIsOverIsReported() {
        val sentences =
            listOf(
                "До 01:30 продовжується відключення для черги 1/1.",
                "З 00:00 до 02:30 додатково відключається черга 1/1.",
                "З 01:00 починається відключення для черги 1/1.",
                "До 22:02 продовжується відключення для черги 1/1.",
            )
        for (sentence in sentences) assertUnread(changed("на 15 грудня", sentence), sentence, at = "2026-12-15T20:02:00+00:00")
    }

    @Test
    fun aChangeWithoutADayIsForTodayOnlyIfItSaysSo() {
        val sentence = "З 12:00 починається відключення для черги 1/1."
        assertEquals(listOf("15: 1.1 720-null"), changes(changed("", sentence).replace("маємо", "сьогодні маємо")))
        assertUnread(changed("", sentence), "does not tell the day of the schedule")
    }

    /** None of these was in the channel. */
    @Test
    fun anUnknownHeadlineIsReportedAndNothingBelowItIsRead() {
        val sentence = "З 12:00 починається відключення для черги 1/1."
        val headlines =
            listOf(
                "на 15-16 грудня",
                "на 15, 16 грудня",
                "на 15 грудня скасовано",
                "на 15 грудня у Ніжинському районі",
            ).map { changed(it, sentence) } +
                changed("", sentence).replace("маємо", "завтра маємо") +
                changed("", sentence).replace("маємо", "16 грудня маємо") +
                "Маємо зміни у Графіку погодинних відключень (ГПВ) на 15 грудня.<br/>$sentence" +
                "Графік погодинних відключень (ГПВ) на 15 грудня скасовано." +
                "За вказівкою Укренерго внесено зміни до Графіка погодинних відключень (ГПВ) на 15 грудня."
        for (text in headlines) assertUnread(text, "about a schedule, but in no known form")
    }

    @Test
    fun nothingIsReadWithAnUnknownLineAboutDaysOrDistricts() {
        val sentence = "З 12:00 починається відключення для черги 1/1."
        for (line in listOf(
            "на 16 грудня:",
            "Зміни на завтра:",
            "Для Ніжинського району",
            "Маємо зміни на 15 грудня для Ніжинського району.",
        )) {
            assertUnread(changed("на 15 грудня", line, sentence), line)
        }
    }

    /** Checks that [text] gives nothing but one report, with [reason]. */
    private fun assertUnread(
        text: String,
        reason: String,
        at: String = "2026-12-15T08:00:00+00:00",
    ) {
        val post = assertNotNull(parse(text, at, "https://example.org/1.jpg"), text)
        assertNull(post.schedule, text)
        assertEquals(emptyList(), post.changes, text)
        val message =
            post.unread
                .single()
                .message
                .orEmpty()
        assertTrue(reason in message, "message was: $message")
    }

    @Test
    fun aChangeForSomeDistrictsIsForAPartOfTheRegion() {
        assertEquals(
            listOf("15: 5.1 1140-null part"),
            changes(
                changed(
                    "на 15 грудня для Ніжинського, Прилуцького і частково Новгород-Сіверського районів",
                    "З 19:00 починається відключення для черги 5/1.",
                ),
            ),
        )
    }

    @Test
    fun aSentenceInAnUnknownFormIsReportedAndTheOthersAreRead() {
        val unknown =
            listOf(
                "До 15:00 додатково відключається черга 2/2.",
                "З 12:00 до 14:00 не відключається черга 5/1.",
                "З 12:00 до 14:00 додатково відключається черга 5/3.",
                "Відключення для черги 5/1 скасовано.",
                "З 25:00 починається відключення для черги 1/1.",
                "З 14:00 до 14:00 додатково відключається черга 5/1.",
                "З 14:00 до 16:00 додатково відключаються 1 та 2 черги.",
                "З 14:00 до 16:00 додатково відключається черга 1.2.",
                "Зміни для інших черг скасовано.",
            )
        for (sentence in unknown) {
            val post = assertNotNull(parse(changed("на 15 грудня", sentence, "З 12:00 починається відключення для черги 1/1.")))
            assertEquals(1, post.changes.size, sentence)
            assertEquals("the message of 2026-12-15T10:00: unknown or over: \"🕗 $sentence\"", post.unread.single().message)
        }
    }

    @Test
    fun aMessageAboutASchedulesInAnUnknownFormIsReported() {
        val far = assertNotNull(parse(announced("25 грудня"), photos = arrayOf("https://example.org/1.jpg")))
        assertNull(far.schedule)
        assertEquals("the message of 2026-12-15T10:00: the day of the schedule is not near", far.unread.single().message)
        val other = assertNotNull(parse("${ORDER}16 грудня графіки відключень не застосовуватимуться."))
        assertEquals(
            "the message of 2026-12-15T10:00: about a schedule, but in no known form: " +
                "\"За вказівкою НЕК &quot;Укренерго&quot;, 16 грудня графіки відключень не застосовуватимуться.\"",
            other.unread.single().message,
        )
    }

    @Test
    fun aReportOfAnUnknownFormQuotesOnlyTheStartOfTheMessage() {
        val text = changed("на 15-16 грудня", "З 12:00 починається відключення для черги 1/1.")
        val message = assertNotNull(parse(text)?.unread?.single()?.message)
        val quote = message.substringAfter("in no known form: \"").removeSuffix("\"")
        assertTrue("на 15-16 грудня ☝️. 🕗 З 12:00 починається відключення для черги 1/1." in quote, "message was: $message")
        assertEquals(200, quote.length)
    }

    @Test
    fun readsEmergencyShutdowns() {
        val special = "${ORDER}у Чернігівській області застосовано 3 черги Спеціального графіка аварійних відключень (СГАВ)."
        val end =
            "${ORDER}на Чернгівщині відмінено дію Графіка аварійних відключень (ГАВ). Однак тепер маємо зміни у Графіку погодинних " +
                "відключень (ГПВ).<br/><br/>🕗 З 13:00 відключилися черги 2/1 і 2/2."
        val announcements = listOf(emergencyStarts, special, end).map { assertNotNull(parse(it)?.announcement) }

        assertEquals(listOf("ГАВ" to true, "СГАВ" to true, "ГАВ" to false), announcements.map { it.kind to it.starts })
        assertEquals(listOf("2.1", "2.2"), parse(end)?.changes?.single()?.groups)
        assertEquals(emptyList(), parse(emergencyStarts)?.unread)
        val unknown = assertNotNull(parse(end.replace("тепер маємо зміни", "незабаром будуть зміни")))
        assertEquals(false, unknown.announcement?.starts)
        assertEquals(1, unknown.unread.size)
        assertUnread(emergencyStarts.replace("застосовано", "буде застосовано"), "about a schedule, but in no known form")
    }

    @Test
    fun messagesAboutOtherThingsAreLeftOut() {
        val others =
            listOf(
                "Шановні споживачі! Внаслідок аварії знеструмлено близько 11 тисяч абонентів у Чернігівському районі.",
                "Чому протягом дня вноситься так багато змін у прогнозований Графік погодинних відключень (ГПВ), оприлюднений напередодні?",
                "Чим відрізняються аварійні відключення та відключення, що здійснюються за Графіком аварійних відключень (ГАВ)?",
            )
        for (text in others) assertNull(parse(text), text)
    }
}
