package party.orlyk.outages.core.source.dtek

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.source.ScheduleParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private val DAY = LocalDate(2026, 12, 24)
private val ODESA = DtekSource.NETWORKS.first().names
private val KYIV_REGION = DtekSource.NETWORKS.last().names

/** A message of ДТЕК's channel as its public page has it, published at [time], an ISO time with an offset. */
internal fun channelPost(
    time: String,
    text: String,
): String =
    """<div class="tgme_widget_message" data-post="dtek_ua/1"><div class="js-message_text" dir="auto">$text</div>""" +
        """<time datetime="$time" class="time"></time></div>"""

class DtekChannelParserTest {
    /** The announcements on [page] for [today], each as its time and whether shutdowns start. */
    private fun read(
        page: String,
        names: Regex = KYIV_REGION,
        today: LocalDate = DAY,
    ): List<Pair<LocalDateTime, Boolean>> = DtekChannelParser.parse(names, today, page).map { it.at to it.starts }

    /** What a message with [text] says about [names]: true if shutdowns start, false if they are over, null if neither. */
    private fun meaning(
        text: String,
        names: Regex = KYIV_REGION,
    ): Boolean? = read(channelPost("2026-12-24T10:00:00+00:00", text), names).singleOrNull()?.second

    @Test
    fun aRealPage() {
        val page = checkNotNull(javaClass.getResource("/dtek/channel-2026-12-24.html")).readText()

        assertEquals(listOf(LocalDateTime(2026, 12, 22, 23, 40, 42) to true), read(page, today = LocalDate(2026, 12, 22)))
        assertEquals(listOf(LocalDateTime(2026, 12, 23, 0, 0) to true), read(page, today = LocalDate(2026, 12, 23)))
        assertEquals(listOf(LocalDateTime(2026, 12, 24, 14, 48, 55) to true), read(page))
        for (day in 22..25) assertEquals(emptyList(), read(page, ODESA, LocalDate(2026, 12, day)))
    }

    @Test
    fun headlinesThatStartShutdowns() {
        for (headline in listOf(
            "‼️Київ та Київська область: за командою Укренерго застосовані екстрені відключення",
            "‼️Київ, Київська та Дніпропетровська область: за командою Укренерго запроваджені екстрені відключення",
            "‼️Правий берег Києва та Бучанський і Вишгородський райони Київської області: застосовані екстрені відключення",
            "‼️Київ, а також Броварський, Бориспільський, Вишгородський та Бучанський райони області: за командою Укренерго " +
                "застосовані екстрені відключення",
            "‼️Фастівський район: екстрені відключення",
            "‼️ Київщина: екстрені відключення у Вишгородському та Бучанському районах",
            "‼️Київ, Київська область та місто Дніпро: тривають екстрені відключення",
            "‼️Київщина: екстрені&nbsp;відключення",
            "Київщина: екстрені відключення будуть скасовані після стабілізації",
            "Київщина: екстрені відключення скасовано у Бучанському районі, у Фастівському діють екстрені відключення",
        )) {
            assertEquals(true, meaning(headline), headline)
        }
        assertEquals(true, meaning("‼️Одещина: за командою Укренерго застосовані екстрені відключення", ODESA))
        assertEquals(true, meaning("‼️Одеса та Одеський район: екстрені відключення", ODESA))
    }

    @Test
    fun schedulesThatDoNotApplyAreAStartInAnyWords() {
        val headline = "Київська область: через атаку ворога також сталось аварійне відключення"

        assertEquals(true, meaning("$headline<br/><br/>Графіки тимчасово не діють. Енергетики вже працюють на місцях."))
        assertEquals(null, meaning("$headline<br/><br/>В інших районах діють стабілізаційні графіки."))
    }

    @Test
    fun headlinesThatEndShutdowns() {
        for (headline in listOf(
            "‼️Київщина: повертаємось до графіків, екстрені відключення скасовано",
            "💡Київська область: повертаємось до графіків, екстрені відключення скасовано",
            "💡Київщина: повертаємось до графіків відключень",
            "💡Київ та Київська область: екстрені відключення скасовані",
        )) {
            assertEquals(false, meaning(headline), headline)
            assertEquals(false, meaning("$headline<br/>Нагадаємо, під час екстрених відключень графіки не діють."), headline)
        }
    }

    @Test
    fun theEndInAPartOfTheRegionIsNotTheEnd() {
        assertEquals(null, meaning("💡Бучанський район Київщини: повертаємось до графіків, екстрені відключення скасовано"))
        assertEquals(null, meaning("💡Київ, а також Броварський та Бучанський райони області: повертаємось до графіків"))
        assertEquals(null, meaning("💡Частина Київщини: повертаємось до графіків"))
        assertEquals(null, meaning("💡Київ: повертаємось до графіків, на Київщині чекаємо на рішення Укренерго"))
    }

    @Test
    fun otherMessagesSayNothing() {
        for (text in listOf(
            "‼️Київ: за командою Укренерго застосовані екстрені відключення<br/>Графіки не діють.",
            "‼️Київ: екстрені відключення на Броварському проспекті",
            "‼️Дніпро та Дніпровський район: за командою Укренерго застосовані екстрені відключення",
            "Чому на Київщині знову екстрені відключення?",
            "‼️Київщина: графіки відключень на 24 грудня",
            "💡Київщина: 170 000 родин знову зі світлом після масованої атаки",
            "Київський район Одеської області: екстрені відключення",
        )) {
            assertEquals(null, meaning(text), text)
        }
        assertEquals(null, meaning("‼️Київщина: екстрені відключення", ODESA))
    }

    @Test
    fun theEveningBeforeCountsUntilItsEnd() {
        fun evening(vararg posts: Pair<String, String>) =
            read(posts.joinToString("") { (time, text) -> channelPost("2026-12-23T$time:00+02:00", "Київщина: $text") })

        val midnight = LocalDateTime(2026, 12, 24, 0, 0)
        assertEquals(listOf(midnight to true), evening("18:00" to "екстрені відключення"))
        assertEquals(emptyList(), evening("17:59" to "екстрені відключення"))
        assertEquals(emptyList(), evening("18:00" to "екстрені відключення", "21:00" to "повертаємось до графіків"))
        assertEquals(listOf(midnight to true), evening("18:00" to "повертаємось до графіків", "21:00" to "екстрені відключення"))
    }

    @Test
    fun aPageWithoutMessagesIsRejected() {
        assertFailsWith<ScheduleParseException> { read("<html></html>") }
    }
}
