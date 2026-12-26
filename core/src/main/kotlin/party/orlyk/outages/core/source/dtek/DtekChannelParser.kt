package party.orlyk.outages.core.source.dtek

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import party.orlyk.outages.core.source.ChannelMessage
import party.orlyk.outages.core.source.EmergencyAnnouncement
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.channelMessages

/**
 * Finds announcements of emergency shutdowns on the public page of ДТЕК's Telegram channel, which all its networks share.
 *
 * The first line of a message is a headline with the places, such as "Київщина: за командою Укренерго застосовані екстрені
 * відключення" or "Київщина: повертаємось до графіків". Messages about damage ("аварійні відключення") count only if they say
 * that the schedules do not apply, because the schedules usually go on beside it.
 */
internal object DtekChannelParser {
    const val CHANNEL = "dtek_ua"

    /** From this time on, shutdowns that are not called off by midnight are taken to go on after it. */
    private val EVENING = LocalTime(18, 0)

    private val SHUTDOWNS = Regex("""екстрен\p{L}{0,4} відключен""", RegexOption.IGNORE_CASE)
    private val BACK_TO_SCHEDULES = Regex("""поверта\p{L}+ до графік""", RegexOption.IGNORE_CASE)
    private val NOT_IN_FORCE = Regex("""графік\p{L}*(?: \p{L}+){0,3} не (?:діють|працюють)""", RegexOption.IGNORE_CASE)
    private val PART_OF_THE_REGION = Regex("район|частин", RegexOption.IGNORE_CASE)

    /**
     * Returns the announcements of [today] on [page] about the region with these [names], oldest first. Shutdowns of the
     * evening before that were not called off that evening come first, as a start at midnight.
     *
     * @throws ScheduleParseException if the page has no messages with text, or an announcement has no publication time.
     */
    fun parse(
        names: Regex,
        today: LocalDate,
        page: String,
    ): List<EmergencyAnnouncement> {
        val announcements = channelMessages(CHANNEL, page).mapNotNull { announcement(it, names) }.sortedBy { it.at }
        val yesterday = today.plus(-1, DateTimeUnit.DAY)
        val evening = announcements.lastOrNull { it.at.date == yesterday && it.at.time >= EVENING }
        val goesOn = evening?.takeIf { it.starts }?.let { EmergencyAnnouncement(today.atTime(0, 0), starts = true) }
        return listOfNotNull(goesOn) + announcements.filter { it.at.date == today }
    }

    /** An end has to name the whole region. A message with both a start and an end is a start. */
    private fun announcement(
        message: ChannelMessage,
        names: Regex,
    ): EmergencyAnnouncement? {
        val headline = message.lines.firstOrNull() ?: return null
        if (names !in headline || '?' in headline) return null
        val places = headline.substringBefore(':')
        val withoutEnds = DtekFileParser.over.replace(headline, "")
        val ends = withoutEnds != headline || BACK_TO_SCHEDULES in headline
        val starts =
            when {
                SHUTDOWNS in withoutEnds -> true
                ends -> if (names in places && PART_OF_THE_REGION !in places) false else return null
                message.lines.any { NOT_IN_FORCE in it } -> true
                else -> return null
            }
        return EmergencyAnnouncement(message.publishedAt(), starts)
    }
}
