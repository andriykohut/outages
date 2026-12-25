package party.orlyk.outages.core.source

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import kotlin.time.Instant

private val TEXT = Regex("""js-message_text"[^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
private val TIME = Regex("""<time datetime="([^"]+)" class="time"""")
private val PHOTO = Regex("""tgme_widget_message_photo_wrap[^>]*background-image:url\('([^']+)'\)""")

/** A message on the public page of a Telegram channel: its number, [id], its [html], and the [lines] of its text. */
internal class ChannelMessage(
    val id: Int,
    private val html: String,
    val lines: List<String>,
) {
    /** The links of the message's photos. */
    val photos: List<String> get() = PHOTO.findAll(html).map { it.groupValues[1] }.toList()

    /**
     * Returns when the message was published, in Kyiv wall-clock time.
     *
     * @throws ScheduleParseException if the page does not tell.
     */
    fun publishedAt(): LocalDateTime {
        val time = TIME.find(html)?.groupValues?.get(1) ?: throw ScheduleParseException("a message without a publication time")
        return try {
            Instant.parse(time).toLocalDateTime(Kyiv.zone)
        } catch (_: IllegalArgumentException) {
            throw ScheduleParseException("not a publication time: \"$time\"")
        }
    }
}

/**
 * Returns the messages with text on [page], the page `https://t.me/s/` of [channel], in the page's order.
 *
 * @throws ScheduleParseException if there is none, as on a page that is not the channel's.
 */
internal fun channelMessages(
    channel: String,
    page: String,
): List<ChannelMessage> {
    val starts = Regex("""data-post="$channel/(\d{1,9})"""").findAll(page).toList()
    val messages =
        starts
            .zip(starts.drop(1).map { it.range.first } + page.length) { start, end ->
                val html = page.substring(start.range.first, end)
                TEXT.find(html)?.let { ChannelMessage(start.groupValues[1].toInt(), html, lines(it.groupValues[1])) }
            }.filterNotNull()
    if (messages.isEmpty()) throw ScheduleParseException("no messages with text on the page")
    return messages
}

private fun lines(text: String): List<String> = htmlLines(text).map { it.replace("&#39;", "'").replace("&#33;", "!") }
