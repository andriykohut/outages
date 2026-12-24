package party.orlyk.outages.core.source

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import kotlin.time.Instant

private val TEXT = Regex("""js-message_text"[^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
private val TIME = Regex("""<time datetime="([^"]+)" class="time"""")

/** A message on the public page of a Telegram channel: its [html], and the [lines] of its text. */
internal class ChannelMessage(
    private val html: String,
    val lines: List<String>,
) {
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
    val starts = Regex("""data-post="$channel/\d+"""").findAll(page).map { it.range.first }.toList()
    val messages =
        starts
            .zip(starts.drop(1) + page.length) { start, end -> page.substring(start, end) }
            .mapNotNull { html -> TEXT.find(html)?.let { ChannelMessage(html, lines(it.groupValues[1])) } }
    if (messages.isEmpty()) throw ScheduleParseException("no messages with text on the page")
    return messages
}

private fun lines(text: String): List<String> = htmlLines(text).map { it.replace("&#39;", "'").replace("&#33;", "!") }
