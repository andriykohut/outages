package party.orlyk.outages.core.source.kherson

import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.channelMessages
import party.orlyk.outages.core.source.readMalformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val INTRO = "За інформацією АТ \"Херсонобленерго\" сьогодні, 27.12, планується відключення електроенергії"
private const val LINK = "Детальніше - за посиланням: <a href=\"https://ksoe.com.ua/disconnection/\">https://ksoe.com.ua/disconnection/</a>"

/** A page of the channel with [messages], each a number, a UTC time and a text, with entities as on the site. */
internal fun channelPage(vararg messages: Triple<Int, String, String>): String =
    messages.joinToString("\n", "<html><section>", "</section></html>") { (id, time, text) ->
        """
        <div class="tgme_widget_message js-widget_message" data-post="kherson_miskrada/$id">
        <div class="tgme_widget_message_text js-message_text" dir="auto">${text.replace(" \"", " &quot;").replace("\" ", "&quot; ")}</div>
        <a href="https://t.me/kherson_miskrada/$id"><time datetime="$time" class="time">22:09</time></a></div>
        """.trimIndent()
    }

class KhersonPostParserTest {
    /** The post with [text], published on 27 December at 11:55 in Kyiv. */
    private fun parse(text: String): KhersonPost? =
        KhersonPostParser.parse(
            KhersonSource.INFO.groups,
            channelMessages("kherson_miskrada", channelPage(Triple(1, "2026-12-27T09:55:10+00:00", text))).single(),
        )

    private fun hours(text: String): Map<String, List<TimeRange>> {
        val post = assertNotNull(parse(text))
        assertEquals(emptyList(), post.problems.map { it.message }, text)
        return post.hours
    }

    private fun assertRejected(
        reason: String,
        text: String,
    ) {
        val failure = assertFailsWith<ScheduleParseException>(text) { parse(text) }
        assertEquals("the message of 2026-12-27T11:55:10: $reason", failure.message)
    }

    private val noon = listOf(TimeRange(720, 900))

    @Test
    fun readsAnAnnouncement() {
        val text =
            "$INTRO черги 2 (підчерга 2.1, 2.2), черги 5 (підчерга 5.1, 5.2, 5.3).<br/><br/>" +
                "Орієнтовний час відключення: з 12:00 до 15:00.<br/><br/>$LINK"
        val post = assertNotNull(parse(text))

        assertEquals(LocalDateTime(2026, 12, 27, 11, 55, 10), post.at)
        assertEquals(listOf("2.1", "2.2", "5.1", "5.2", "5.3").associateWith { noon }, post.hours)
        assertEquals(emptyList(), post.problems)
    }

    @Test
    fun readsTheWaysToWriteIt() {
        val time = "Орієнтовний час відключення: з 12:00 до 15:00."
        val lists =
            listOf(
                "черги 3(підчерги 3.1, 3.2). $time",
                "черги 3 (підчерги 3.1; 3.2) $time $LINK",
                "черга 3 (підчерга 3.1,3.2,). $time",
                "черги 3 (підчерга 3.1) та черги 3 (підчерга 3.2). $time",
                "черги 3 (3.1, 3.2). Орієнтовний час: з 12:00 до 15:00 $LINK",
                "черги 3  (підчерга  3.1, 3.2).<br/>Орієнтовний  час відключення: з з 12:00 до 15:00",
            )
        for (list in lists) assertEquals(mapOf("3.1" to noon, "3.2" to noon), hours("$INTRO $list"), list)
        assertEquals(mapOf("3.1" to noon), hours("💡" + INTRO.replace("\" ", "» ") + " черги 3 (підчерга 3.1). $time"))
    }

    @Test
    fun aCommaCanStandForTheDotAfterAGroupWithADot() {
        val text =
            "$INTRO черги 3 (підчерги 3.1, 3.2, 3,3), черги 6 (підчерги 6.1, 6.2, 6.3).<br/><br/>" +
                "Орієнтовний час відключення: з 15:00 до 18:00.<br/><br/>$LINK"
        assertEquals(listOf("3.1", "3.2", "3.3", "6.1", "6.2", "6.3").associateWith { listOf(TimeRange(900, 1080)) }, hours(text))
        for (list in listOf("1,2", "1,2, 1.3", "1.1,1,2", "1.1, 1,2,3", "1.1, 2,3")) {
            assertRejected("queue 1 with \"$list\"", "$INTRO черги 1 (підчерги $list). Орієнтовний час відключення: з 12:00 до 15:00.")
        }
    }

    @Test
    fun aCommaBeforeAOneStandsForTheDot() {
        val time = "Орієнтовний час відключення: з 12:00 до 15:00."
        assertEquals(mapOf("2.1" to noon, "2.2" to noon), hours("$INTRO черги 2 (підчерга 2,1, 2.2). $time"))
        assertEquals(mapOf("5.1" to noon), hours("$INTRO черги 5 (підчерга 5,1). $time"))
        for (list in listOf("1,1,2", "2,1", "1.2,1")) {
            assertRejected("queue 1 with \"$list\"", "$INTRO черги 1 (підчерги $list). $time")
        }
    }

    @Test
    fun theDayEndsAtMidnight() {
        for (end in listOf("24:00", "00:00")) {
            val text = "$INTRO черги 2 (підчерга 2.1). Орієнтовний час відключення: з 21:00 до $end."
            assertEquals(mapOf("2.1" to listOf(TimeRange(1260, 1440))), hours(text))
        }
        assertEquals(
            mapOf("2.1" to listOf(TimeRange(540, 720))),
            hours("$INTRO черги 2 (підчерга 2.1). Орієнтовний час відключення: з 9:00 до 12:00."),
        )
    }

    @Test
    fun eachTimeIsForTheQueuesBeforeIt() {
        val text =
            "$INTRO черга 2 (підчерга 2.1), черги 5 (підчерга 5.1). Орієнтовний час відключення: з 14:00 до 15:00.<br/>" +
                "Черги 3 (підчерги 3.1, 3.2), черги 6 (підчерга 6.1) Орієнтовний час відключення: з 15:00 до 18:00.<br/>$LINK"
        val first = listOf(TimeRange(840, 900))
        val second = listOf(TimeRange(900, 1080))
        assertEquals(mapOf("2.1" to first, "5.1" to first, "3.1" to second, "3.2" to second, "6.1" to second), hours(text))

        val sameGroup =
            "$INTRO черги 4 (підчерга 4.1). Орієнтовний час відключення: з 17:00 до 20:00. " +
                "А також, черги 4 (підчерга 4.1). Орієнтовний час відключення: з 21:00 до 22:00."
        assertEquals(mapOf("4.1" to listOf(TimeRange(1020, 1200), TimeRange(1260, 1320))), hours(sameGroup))
    }

    @Test
    fun theDateCanBeLeftFromTheDayBefore() {
        val rest = "черги 2 (підчерга 2.1). Орієнтовний час відключення: з 12:00 до 15:00."
        assertEquals(mapOf("2.1" to noon), hours("${INTRO.replace("27.12", "26.12")} $rest"))
        for (date in listOf("25.12", "28.12", "27.11")) {
            assertRejected("its date is $date", "${INTRO.replace("27.12", date)} $rest")
        }
    }

    @Test
    fun aGroupThatIsNamedTwiceOrUnknownIsAProblemOfItsOwn() {
        val time = "Орієнтовний час відключення: з 12:00 до 15:00."

        val twice = assertNotNull(parse("$INTRO черги 6 (підчерга 6.1, 6.2, 6.2). $time"))
        assertEquals(mapOf("6.1" to noon, "6.2" to noon), twice.hours)
        assertEquals(listOf("the message of 2026-12-27T11:55:10: 6.2 is there twice"), twice.problems.map { it.message })

        val unknown = assertNotNull(parse("$INTRO черги 4 (підчерга 4.1, 4.4). $time"))
        assertEquals(mapOf("4.1" to noon), unknown.hours)
        assertEquals(listOf("the message of 2026-12-27T11:55:10: unknown group 4.4"), unknown.problems.map { it.message })
    }

    @Test
    fun rejectsWhatIsNotUnderstood() {
        val time = "Орієнтовний час відключення: з 12:00 до 15:00."
        val list = "черги 2 (підчерга 2.1)"
        assertRejected("unknown words \"окрім лікарень\"", "$INTRO $list окрім лікарень. $time")
        assertRejected("unknown words \"черги 2\"", "$INTRO черги 2. $time")
        assertRejected("unknown words \"Можливі зміни\"", "$INTRO $list. $time Можливі зміни.")
        assertRejected("unknown words \"Відключення скасовано\"", "$INTRO $list. $time $LINK<br/>Відключення скасовано.")
        assertRejected("its hours are over", "$INTRO $list. Орієнтовний час відключення: з 0:00 до 3:00.")
        assertRejected("no groups before a time", "$INTRO $list. $time $time")
        assertRejected("no time", "$INTRO $list. $LINK")
        assertRejected("queue 2 with \"3.1\"", "$INTRO черги 2 (підчерга 3.1). $time")
        assertRejected("queue 2 with \"2.1-2.3\"", "$INTRO черги 2 (підчерга 2.1-2.3). $time")
        assertRejected("\"15:00 - 12:00\" does not end after it starts", "$INTRO $list. Орієнтовний час відключення: з 15:00 до 12:00.")
        assertRejected("it speaks of queues in an unknown form", "Скасовано відключення черги 2 (підчерга 2.1) з 12:00 до 15:00.")
        assertRejected("it speaks of queues in an unknown form", "Завтра планується відключення електроенергії. $LINK")
    }

    @Test
    fun otherMessagesAreNotAnnouncements() {
        assertNull(parse("Херсонобленерго відновило електропостачання для 2 тисяч родин після обстрілу."))
        assertNull(parse("💡 Через пошкодження в електромережах можливе недотримання встановлених черг екстрених відключень."))
        assertNull(parse("27.12 черговий лікар приймає з 12:00 до 15:00."))
    }

    @Test
    fun aMalformedMessageTakesLittleTime() {
        for (fragment in listOf("черги 2 (", "2.1, ", "черги 2 (підчерга 2.1) ", "Орієнтовний час відключення: з ", "А також, ", " ")) {
            readMalformed(fragment, before = "$INTRO ") { runCatching { parse(it) } }
            // The longest message that is read.
            runCatching { parse("$INTRO ${fragment.repeat(4096 / fragment.length)}") }
        }
    }
}
