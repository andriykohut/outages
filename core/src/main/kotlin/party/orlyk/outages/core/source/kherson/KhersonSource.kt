package party.orlyk.outages.core.source.kherson

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.toKyivInstant
import party.orlyk.outages.core.source.Answer
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.ChannelMessage
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.channelMessages
import party.orlyk.outages.core.source.getBounded
import party.orlyk.outages.core.source.getBoundedIfChanged
import party.orlyk.outages.core.source.merged
import party.orlyk.outages.core.source.readPdfText
import party.orlyk.outages.core.source.without
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import java.time.Instant as JavaInstant

/**
 * The outages of Херсонобленерго in the city of Kherson and a few places beside it.
 *
 * The operator publishes one table of hours for every day, in which outages are only [possible][ScheduleVersion.possible].
 * The outages it makes are announced shortly before they start, and the Telegram channel of the city's council passes the
 * announcements on. The versions are for today and tomorrow in Kyiv, by [clock]; an announcement is always for the day of its
 * publication.
 *
 * One fetch asks for the table, which is sent only when it has changed, and for the channel's newest messages, and goes back
 * to the start of the day or to those it has read before. It takes the table of the last answer for up to a day when the
 * operator's site cannot be reached, and asks that site again only 15 minutes after a failure. Without a table the only groups
 * are those with announced outages. That and a table with other groups than [info] has are parse failures. A message about queues
 * that is not understood is one for an hour after its publication. Without the channel there is no version, because the announced
 * outages would seem to be called off.
 *
 * Every answer is read through a 1 MiB cap.
 */
class KhersonSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    /** The [hours] of each group in a table that the operator [published][publishedAt], last known to be the current one at [readAt]. */
    private class Table(
        val hours: Map<String, List<TimeRange>>,
        val lastModified: String,
        val publishedAt: LocalDateTime,
        var readAt: Instant,
    )

    @Volatile
    private var known: Table? = null

    /** Why and when the last request for the table failed, or null if it did not. */
    @Volatile
    private var failure: Pair<SourceFetchException, Instant>? = null

    /** The channel's messages of the day of the last fetch, oldest first. */
    @Volatile
    private var messages: List<ChannelMessage> = emptyList()

    override suspend fun fetchCurrent(): CurrentResult {
        val today = Kyiv.today(clock)
        val failures = mutableListOf<ScheduleParseException>()

        suspend fun <T : Any> reporting(read: suspend () -> T?): T? =
            try {
                read()
            } catch (e: ScheduleParseException) {
                failures += e
                null
            }
        val table = reporting { table() }
        if (table != null && table.hours.keys != info.groups.toSet()) {
            failures += ScheduleParseException("the table has other groups: ${table.hours.keys.joinToString()}")
        }
        val ofToday = reporting { messagesOf(today) } ?: return CurrentResult(emptyList(), failures)
        val posts =
            ofToday.mapNotNull { message ->
                val (post, problems) =
                    try {
                        KhersonPostParser.parse(info.groups, message).let { it to it?.problems.orEmpty() }
                    } catch (e: ScheduleParseException) {
                        null to listOf(e)
                    }
                // The source counts as not read while there are failures, so one odd message must not make the others look old all day.
                if (clock.now() - message.publishedAt().toKyivInstant() < REPORTED_FOR) failures += problems
                post
            }
        return CurrentResult(
            listOfNotNull(version(today, table, posts), version(today.plus(1, DateTimeUnit.DAY), table, emptyList())),
            failures,
        )
    }

    /** The version of [date] with the outages announced in [posts], or null if there are neither those nor a [table]. */
    private fun version(
        date: LocalDate,
        table: Table?,
        posts: List<KhersonPost>,
    ): ScheduleVersion? {
        val announced = info.groups.associateWith { group -> posts.flatMap { it.hours[group].orEmpty() }.merged() }
        val groups = announced.filter { (group, hours) -> hours.isNotEmpty() || (table != null && group in table.hours) }
        if (groups.isEmpty()) return null
        return ScheduleVersion(
            info.id,
            date,
            (posts.map { it.at } + listOfNotNull(table?.publishedAt)).max(),
            groups,
            possible = table?.let { groups.mapValues { (group, hours) -> table.hours[group].orEmpty().without(hours) } },
        )
    }

    private suspend fun table(): Table {
        val old = known
        val answer =
            try {
                newTable(old?.lastModified)
            } catch (e: SourceFetchException) {
                if (old != null && clock.now() - old.readAt < KEPT_FOR) return old
                throw ScheduleParseException("the table cannot be fetched: ${e.message}")
            }
        if (answer == null) return checkNotNull(old).also { it.readAt = clock.now() }
        // The old table is out of date even if the new one is not understood.
        known = null
        val hours = KhersonTableParser.parse(readPdfText(answer.bytes))
        val lastModified = answer.lastModified.orEmpty()
        return Table(hours, lastModified, publishedAt(lastModified), clock.now()).also { known = it }
    }

    /** Asks for the table, and returns null if it is still that of [lastModified]. After a failure it throws the same one for a while. */
    private suspend fun newTable(lastModified: String?): Answer? {
        failure?.let { (reason, time) -> if (clock.now() - time < TABLE_WAIT) throw reason }
        try {
            return http
                .getBoundedIfChanged("Khersonoblenergo", TABLE_URL, userAgent, MAX_BYTES, ContentType.Application.Pdf, lastModified)
                .also { failure = null }
        } catch (e: SourceFetchException) {
            failure = e to clock.now()
            throw e
        }
    }

    private fun publishedAt(lastModified: String): LocalDateTime =
        try {
            val time = DateTimeFormatter.RFC_1123_DATE_TIME.parse(lastModified, JavaInstant::from)
            Instant.fromEpochSeconds(time.epochSecond).toLocalDateTime(Kyiv.zone)
        } catch (_: DateTimeParseException) {
            throw ScheduleParseException("the table: not a time of its last change: \"$lastModified\"")
        }

    /** The channel's messages of [today], oldest first. Those older than the pages that this reads are as they were before. */
    private suspend fun messagesOf(today: LocalDate): List<ChannelMessage> {
        val read = mutableListOf<ChannelMessage>()
        repeat(MAX_PAGES) {
            val query = read.minOfOrNull { it.id }?.let { "?before=$it" }.orEmpty()
            val page = http.getBounded(CHANNEL_NAME, "https://t.me/s/$CHANNEL$query", userAgent, MAX_BYTES, accept = ContentType.Text.Html)
            read += channelMessages(CHANNEL, page)
            val oldest = read.minBy { it.id }
            if (oldest.publishedAt().date < today || messages.any { it.id >= oldest.id }) {
                messages = (messages.filter { it.id < oldest.id } + read.sortedBy { it.id }).filter { it.publishedAt().date == today }
                return messages
            }
        }
        throw ScheduleParseException("the messages of $today are not on the $MAX_PAGES newest pages")
    }

    companion object {
        private val GROUPS = (1..6).flatMap { queue -> (1..3).map { "$queue.$it" } }

        val INFO: SourceInfo =
            SourceInfo("kherson", "Херсонобленерго", "Херсон", GROUPS, setOf(Capability.SCHEDULE), announcesLate = true)

        private const val TABLE_URL = "https://ksoe.com.ua/statics/web/files/grafik_ekstrennih_vidkljuchen.pdf"
        private const val CHANNEL = "kherson_miskrada"
        private const val CHANNEL_NAME = "The channel of Kherson's council"
        private const val MAX_BYTES = 1L shl 20

        /** The most messages in a day were 83. A page has 20. */
        private const val MAX_PAGES = 10
        private val KEPT_FOR = 24.hours
        private val TABLE_WAIT = 15.minutes
        private val REPORTED_FOR = 1.hours
    }
}
