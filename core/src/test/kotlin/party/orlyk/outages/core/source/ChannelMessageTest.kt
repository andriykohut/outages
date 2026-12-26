package party.orlyk.outages.core.source

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChannelMessageTest {
    private val start = "<div data-post=\"channel/7\">"
    private val text = "<div class=\"js-message_text\" dir=\"auto\">a</div>"

    private fun photo(link: String) =
        "<a class=\"tgme_widget_message_photo_wrap blured\" href=\"https://t.me/channel/7\" " +
            "style=\"width:471px;background-image:url('$link')\"></a>"

    @Test
    fun readsTheTextAndThePhotosOfEachMessage() {
        val page = "$start${photo("https://a/1.jpg")}\n${photo("https://a/2.jpg")}$text</div><div data-post=\"channel/8\">$text</div>"

        val messages = channelMessages("channel", page)

        assertEquals(listOf(7, 8), messages.map { it.id })
        assertEquals(listOf(listOf("a"), listOf("a")), messages.map { it.lines })
        assertEquals(listOf(listOf("https://a/1.jpg", "https://a/2.jpg"), emptyList()), messages.map { it.photos })
    }

    @Test
    fun aPictureOutsideThePhotosIsNotAPhoto() {
        val other = "<i style=\"background-image:url('https://a/emoji.png')\"></i>"
        val page = "$start<a class=\"tgme_widget_message_photo_wrap\"></a>$other$text</div>"

        assertEquals(emptyList(), channelMessages("channel", page).single().photos)
    }

    @Test
    fun aMessageWithoutTextIsLeftOut() {
        val page = "$start${photo("https://a/1.jpg")}</div><div data-post=\"channel/8\">$text</div>"

        assertEquals(listOf(8), channelMessages("channel", page).map { it.id })
        assertFailsWith<ScheduleParseException> { channelMessages("channel", "$start${photo("https://a/1.jpg")}</div>") }
    }

    @Test
    fun readsAMalformedPageInTime() {
        for (fragment in listOf("js-message_text\"", "js-message_text\">")) {
            assertFailsWith<ScheduleParseException>(fragment) {
                readMalformed(fragment, before = start) { channelMessages("channel", it) }
            }
        }
        for (fragment in listOf("tgme_widget_message_photo_wrap", "tgme_widget_message_photo_wrap background-image:url('")) {
            val photos = readMalformed(fragment, before = start + text) { channelMessages("channel", it).single().photos }
            assertEquals(emptyList(), photos, fragment)
        }
    }

    @Test
    fun rejectsALineLongerThanTelegramAllows() {
        val longest = "a".repeat(5000)
        val page = start + text.replace("a</div>", "$longest<br>b</div>")

        assertEquals(listOf(longest, "b"), channelMessages("channel", page).single().lines)
        assertFailsWith<ScheduleParseException> { channelMessages("channel", page.replace(longest, "${longest}a")) }
    }
}
