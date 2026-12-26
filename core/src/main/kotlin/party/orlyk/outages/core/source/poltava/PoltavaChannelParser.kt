package party.orlyk.outages.core.source.poltava

import party.orlyk.outages.core.source.ChannelMessage
import party.orlyk.outages.core.source.EmergencyAnnouncement
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.channelMessages

/**
 * Finds announcements of emergency shutdowns on the public page of the Telegram channel of Полтаваобленерго.
 *
 * There are two kinds, ГАВ and СГАВ, which start and end separately. The site lists only their starts, so the channel is
 * the one place that tells when they are over.
 */
internal object PoltavaChannelParser {
    const val CHANNEL = "poltavaOE"

    /** The first line of a message, such as "В області застосовано ГАВ!" or "О 17:02 застосовано СГАВ." */
    private val STARTS =
        Regex("""^\P{L}*(?:В області|О \d{1,2}: ?\d{2}) застосовано (С?ГАВ)(?!\p{L})""", RegexOption.IGNORE_CASE)

    /** Without the last three words only some of the queues have power again, as in "О 19:33 скасовано ГАВ 6-10 черги". */
    private val ENDS = Regex("""скасовано (С?ГАВ) в повному обсязі""", RegexOption.IGNORE_CASE)

    /**
     * Returns the announcements on [page]. One in unknown words is left out.
     *
     * @throws ScheduleParseException if the page has no messages with text, or an announcement has no publication time.
     */
    fun parse(page: String): List<EmergencyAnnouncement> = channelMessages(CHANNEL, page).mapNotNull(::announcement)

    private fun announcement(message: ChannelMessage): EmergencyAnnouncement? {
        val end = message.lines.firstNotNullOfOrNull { ENDS.find(it) }
        val match = end ?: message.lines.firstOrNull()?.let { STARTS.find(it) } ?: return null
        return EmergencyAnnouncement(message.publishedAt(), starts = end == null, kind = match.groupValues[1].uppercase())
    }
}
