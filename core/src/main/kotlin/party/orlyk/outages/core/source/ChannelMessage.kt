package party.orlyk.outages.core.source

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import kotlin.time.Instant

private val TIME = Regex("""<time datetime="([^"]+)" class="time"""")
private val PHOTO_LINK = Regex("""background-image:url\('([^']+)'\)""")

/**
 * The most characters in a line. Telegram allows 4096 in a message, and an entity in the markup counts as more than one. The
 * patterns that parsers search a line for can take time that grows with the square of its length.
 */
private const val LONGEST_LINE = 5000

/** A message on the public page of a Telegram channel: its number, [id], its [html], and the [lines] of its text. */
internal class ChannelMessage(
    val id: Int,
    private val html: String,
    val lines: List<String>,
) {
    /** The links of the message's photos. */
    val photos: List<String>
        get() = html.between("tgme_widget_message_photo_wrap", ">").mapNotNull { PHOTO_LINK.find(it)?.run { groupValues[1] } }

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
 * @throws ScheduleParseException if there is none, as on a page that is not the channel's, or a line is longer than Telegram
 * allows.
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
                val text = html.between("js-message_text\"", "</div>").firstOrNull()?.substringAfter('>')
                text?.let { ChannelMessage(start.groupValues[1].toInt(), html, lines(it)) }
            }.filterNotNull()
    if (messages.isEmpty()) throw ScheduleParseException("no messages with text on the page")
    return messages
}

private fun lines(text: String): List<String> =
    htmlLines(text).map { line ->
        if (line.length > LONGEST_LINE) throw ScheduleParseException("a line of ${line.length} characters in a message")
        line.replace("&#39;", "'").replace("&#33;", "!")
    }
