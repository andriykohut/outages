package party.orlyk.outages.core.source.chernihiv

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.ChannelMessage
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.MINUTES_PER_DAY
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.channelMessages
import party.orlyk.outages.core.source.getBounded
import party.orlyk.outages.core.source.getBoundedBytes
import party.orlyk.outages.core.source.withNotice
import party.orlyk.outages.core.source.without
import kotlin.time.Clock

/**
 * The schedules of Чернігівобленерго, read from the public page of its Telegram channel.
 *
 * The schedule of a day is a picture, and the messages after it change it in words, so a version is the newest picture for
 * its day with all later changes. A change that the operator makes for some districts only is not a part of anybody's
 * schedule for sure: its hours are [possible][ScheduleVersion.possible] outages.
 *
 * One fetch reads the page with the 20 newest messages, and earlier ones until it finds the schedules of yesterday and today in
 * Kyiv, by [clock], or messages from before the day before yesterday, and then the newest pictures for yesterday, today and
 * tomorrow, one request at a time. If three pages are not enough, there is no version, only a parse failure. Yesterday counts
 * because outages go on past midnight. A picture that was read is not asked for again while it is the
 * newest of its day. A change in an unknown form is a parse failure, and the others are still made.
 *
 * Emergency shutdowns that the operator announces in the channel today are reported as today's
 * [emergencyNoticeAt][ScheduleVersion.emergencyNoticeAt]. A page and a picture are read through a cap of 1 MiB each.
 */
class ChernihivSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val url: String = "https://t.me/s/$CHANNEL",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    /** The hours in the pictures that the last fetch read, by day and link. */
    @Volatile
    private var known: Map<Pair<LocalDate, String>, Map<String, List<TimeRange>>> = emptyMap()

    override suspend fun fetchCurrent(): CurrentResult {
        val today = Kyiv.today(clock)
        return try {
            read(posts(today), today)
        } catch (e: ScheduleParseException) {
            CurrentResult(emptyList(), listOf(e))
        }
    }

    /**
     * The messages about schedules, oldest first, back to those with the schedules of yesterday and [today], or to all from the
     * day before yesterday, when the first of the two was due.
     */
    private suspend fun posts(today: LocalDate): List<ChernihivPost> {
        val days = listOf(today.plus(-1, DateTimeUnit.DAY), today)
        val messages = mutableListOf<ChannelMessage>()
        repeat(MAX_PAGES) {
            messages += page(messages.minOfOrNull { it.id }?.let { "?before=$it" }.orEmpty())
            val posts = messages.sortedBy { it.id }.mapNotNull(ChernihivPostParser::parse)
            val oldest = messages.minBy { it.id }.publishedAt().date
            if (days.all { day -> posts.any { it.schedule?.date == day } } || oldest < today.plus(-2, DateTimeUnit.DAY)) return posts
        }
        throw ScheduleParseException("the schedules of ${days.joinToString()} are not on the $MAX_PAGES newest pages")
    }

    private suspend fun page(query: String): List<ChannelMessage> =
        channelMessages(CHANNEL, http.getBounded(PROVIDER, url + query, userAgent, MAX_BYTES, accept = ContentType.Text.Html))

    private suspend fun read(
        posts: List<ChernihivPost>,
        today: LocalDate,
    ): CurrentResult {
        val yesterday = today.plus(-1, DateTimeUnit.DAY)
        val published = listOf(today, today.plus(1, DateTimeUnit.DAY))
        val failures = mutableListOf<ScheduleParseException>()
        val newest = (listOf(yesterday) + published).associateWith { date -> posts.lastOrNull { it.schedule?.date == date } }
        val pictures = mutableMapOf<LocalDate, Map<String, List<TimeRange>>>()
        val read = mutableMapOf<Pair<LocalDate, String>, Map<String, List<TimeRange>>>()
        for ((date, post) in newest) {
            val schedule = post?.schedule ?: continue
            try {
                val link = schedule.picture ?: throw ScheduleParseException("no single picture in the message of ${post.at}")
                pictures[date] = known[date to link] ?: ChernihivPictureParser.parse(info.groups, date, picture(link))
                read[date to link] = pictures.getValue(date)
            } catch (e: ScheduleParseException) {
                if (date != yesterday) failures += ScheduleParseException("$date: ${e.message}")
            }
        }
        known = read

        val region = OutageTimeline(info.groups, yesterday)
        val anywhere = OutageTimeline(info.groups, yesterday)
        val changedAt = mutableMapOf<LocalDate, LocalDateTime>()
        for (post in posts) {
            val before = published.associateWith { region.hours(it) to anywhere.hours(it) }
            post.schedule?.date?.takeIf { newest[it] === post }?.let { date ->
                pictures[date]?.let {
                    region.replaceDay(date, it)
                    anywhere.replaceDay(date, it)
                }
            }
            for (change in post.changes.filter { it.date >= yesterday && newest[it.date].let { new -> new == null || new.at < post.at } }) {
                for (timeline in if (change.part) listOf(anywhere) else listOf(anywhere, region)) {
                    try {
                        timeline.apply(change)
                    } catch (e: ScheduleParseException) {
                        if (change.date != yesterday || change.canReachNextDay()) failures += e
                    }
                }
            }
            published.filter { newest[it] === post || before[it] != region.hours(it) to anywhere.hours(it) }.forEach {
                changedAt[it] =
                    post.at
            }
        }
        val announcements = posts.mapNotNull { it.announcement }
        val versions =
            published.mapNotNull { date ->
                val hours = region.hours(date) ?: return@mapNotNull null
                val possible = checkNotNull(anywhere.hours(date)).mapValues { (group, ranges) -> ranges.without(hours.getValue(group)) }
                ScheduleVersion(info.id, date, changedAt.getValue(date), hours, possible = possible).withNotice(announcements)
            }
        return CurrentResult(versions, (failures + unread(posts, published.map { newest[it]?.at }, yesterday)).distinctBy { it.message })
    }

    /** Whether this change moves the start of an outage that can be one of the next day. */
    private fun ScheduleChange.canReachNextDay(): Boolean =
        from != null && until == null && from + OutageTimeline.MAX_MOVE >= MINUTES_PER_DAY

    /**
     * What was not read in the messages that today's schedule and tomorrow's, published at [schedules], do not both replace,
     * or in those since [yesterday] if there is none for today.
     */
    private fun unread(
        posts: List<ChernihivPost>,
        schedules: List<LocalDateTime?>,
        yesterday: LocalDate,
    ): List<ScheduleParseException> {
        val replaced = schedules.first()?.let { schedules.filterNotNull().min() }
        return posts.filter { if (replaced == null) it.at.date >= yesterday else it.at > replaced }.flatMap { it.unread }
    }

    private suspend fun picture(link: String): ByteArray {
        if (!PICTURE.matches(link)) throw ScheduleParseException("unknown link \"$link\"")
        return http.getBoundedBytes(PROVIDER, link, userAgent, MAX_BYTES, accept = ContentType.Image.JPEG)
    }

    companion object {
        val INFO: SourceInfo =
            SourceInfo("chernihiv", "Чернігівобленерго", "Чернігівська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val CHANNEL = "chernigivoblenergo"
        private const val PROVIDER = "Chernihivoblenergo's channel"

        /** The schedule of the day before was at most 27 messages back. A page has 20. */
        private const val MAX_PAGES = 3
        private const val MAX_BYTES = 1L shl 20

        /** Where Telegram keeps the photos of public channels. */
        private val PICTURE = Regex("""https://cdn\d*\.(?:telesco\.pe|cdn-telegram\.org)/file/[\w-]+\.jpg""")
    }
}
