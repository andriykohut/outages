package party.orlyk.outages.core.source.poltava

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.withNotice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** A message of the channel as its public page has it, published at [time], an ISO time with an offset. */
internal fun channelPost(
    time: String,
    text: String,
): String =
    """<div class="tgme_widget_message" data-post="poltavaOE/1"><div class="js-message_text" dir="auto">$text</div>""" +
        """<time datetime="$time" class="time"></time></div>"""

class PoltavaChannelParserTest {
    /** The kind that a message with [text] is about and whether it starts, or null if it is no announcement. */
    private fun meaning(text: String): Pair<String, Boolean>? =
        PoltavaChannelParser.parse(channelPost("2026-12-23T06:55:27+00:00", text)).singleOrNull()?.let { it.kind to it.starts }

    /** The seven announcements of 30 November 2026, when both kinds were in force side by side. */
    @Test
    fun aRealDay() {
        val page = checkNotNull(javaClass.getResource("/poltava/channel-2026-11-30.html")).readText()
        val announcements = PoltavaChannelParser.parse(page)

        assertEquals(
            listOf("ГАВ" to true, "ГАВ" to false, "ГАВ" to true, "СГАВ" to true, "СГАВ" to false, "ГАВ" to false),
            announcements.map { it.kind to it.starts },
        )
        val published = LocalDateTime(2026, 11, 30, 8, 0)
        val version = ScheduleVersion("poltava", LocalDate(2026, 11, 30), published, mapOf("1.1" to emptyList()))
        val notices = (0..announcements.size).map { version.withNotice(announcements.take(it)).emergencyNoticeAt }
        val morning = LocalDateTime(2026, 11, 30, 9, 45, 12)
        val afternoon = LocalDateTime(2026, 11, 30, 16, 20, 29)
        assertEquals(listOf(null, morning, null, afternoon, afternoon, afternoon, null), notices)
    }

    @Test
    fun starts() {
        for (text in listOf(
            "В області застосовано ГАВ&#33;<br/><br/>О 8:40 отримана команда НЕК “Укренерго” ввести ГАВ  (1-5 черга).",
            "⚡️В області застосовано ГАВ! О 13:19 отримана команда НЕК “Укренерго” ввести ГАВ 10 черг.",
        )) {
            assertEquals("ГАВ" to true, meaning(text), text)
        }
        for (text in listOf("О 17:02 застосовано СГАВ.", "О 16: 36 застосовано СГАВ 1 чергу.")) {
            assertEquals("СГАВ" to true, meaning(text), text)
        }
    }

    @Test
    fun ends() {
        assertEquals("ГАВ" to false, meaning("ГАВ скасовано&#33;<br/>О 10:10 скасовано ГАВ в повному обсязі."))
        assertEquals("ГАВ" to false, meaning("ГАВ скасовано&#33;<br/>Скасовано ГАВ в повному обсязі."))
        assertEquals("СГАВ" to false, meaning("СГАВ скасовано&#33;<br/><br/>О 18: 32 скасовано СГАВ в повному обсязі."))
    }

    @Test
    fun anEndForSomeQueuesIsNoEnd() {
        assertEquals(null, meaning("ГАВ скасовано&#33;<br/>О 19:33 скасовано ГАВ 6-10 черги."))
        assertEquals(null, meaning("СГАВ скасовано&#33;<br/><br/>О 18: 52 скасовано 2 черги СГАВ."))
    }

    @Test
    fun otherMessagesAreNoAnnouncements() {
        for (text in listOf(
            "24 грудня 2026 року з 08:00 по 12:00 застосовується ГПВ в обсязі 2 черги.",
            "Станом на ранок у трьох областях застосовано ГАВ.",
            "Що таке ГАВ?<br/>Коли в області застосовано ГАВ, графік погодинних відключень не діє.",
        )) {
            assertEquals(null, meaning(text), text)
        }
    }

    @Test
    fun aPageWithoutMessagesIsRejected() {
        assertFailsWith<ScheduleParseException> { PoltavaChannelParser.parse("<html></html>") }
    }
}
