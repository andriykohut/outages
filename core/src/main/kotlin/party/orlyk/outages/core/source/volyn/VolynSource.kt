package party.orlyk.outages.core.source.volyn

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded
import party.orlyk.outages.core.source.getBoundedBytes
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The schedules of Волиньобленерго, which publishes each version as a picture and lists all of them, with their days,
 * in the API behind its website.
 *
 * One fetch asks for the list and then for the newest pictures for today and for tomorrow in Kyiv, by [clock], one
 * request at a time. A picture never changes, so one that was read is not asked for again while it is the newest of its
 * day. A picture that does not parse is not replaced by an older one and does not hold back the other day. Every body is
 * read through a 1 MiB cap.
 */
class VolynSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val baseUrl: String = "https://api-voe-poweron.inneti.net",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    /** The hours in the pictures that the last fetch read, by link. */
    @Volatile
    private var known: Map<String, Map<String, List<TimeRange>>> = emptyMap()

    override suspend fun fetchCurrent(): CurrentResult {
        val today = Kyiv.today(clock)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        val read = mutableMapOf<String, Map<String, List<TimeRange>>>()
        try {
            val pictures = pictures()
            for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
                val newest = pictures.filter { it.date == date }.maxByOrNull { it.id } ?: continue
                try {
                    val hours = known[newest.link] ?: VolynPictureParser.parse(info.groups, picture(newest.link))
                    read[newest.link] = hours
                    versions += ScheduleVersion(info.id, date, newest.uploadedAt.toLocalDateTime(Kyiv.zone), hours)
                } catch (e: ScheduleParseException) {
                    failures += ScheduleParseException("$date: ${e.message}")
                }
            }
        } catch (e: ScheduleParseException) {
            failures += e
        }
        known = read
        return CurrentResult(versions, failures)
    }

    /** The first page of the list, which has the 30 newest pictures of any day. */
    private suspend fun pictures(): List<Picture> {
        val url = "$baseUrl/api/archive_gpv_graphs"
        val body = http.getBounded(PROVIDER, url, userAgent, MAX_BYTES)
        val list =
            try {
                Json.decodeFromString(JsonArray.serializer(), body)
            } catch (e: SerializationException) {
                throw SourceFetchException("$PROVIDER answered with a body that is not a JSON array for $url", e)
            }
        // The list always has older pictures, so an empty one is a fault and not a time without schedules.
        if (list.isEmpty()) throw SourceFetchException("$PROVIDER answered with an empty list of pictures")
        return try {
            json.decodeFromJsonElement(ListSerializer(Entry.serializer()), list).map(::picture)
        } catch (e: IllegalArgumentException) {
            throw ScheduleParseException("unexpected list of pictures: ${e.message}")
        }
    }

    private suspend fun picture(link: String): ByteArray =
        http.getBoundedBytes(PROVIDER, "$baseUrl$link", userAgent, MAX_BYTES, accept = ContentType.Image.PNG)

    private class Picture(
        val id: Int,
        val date: LocalDate,
        val link: String,
        val uploadedAt: Instant,
    )

    @Serializable
    private class Entry(
        val id: Int,
        val dateGraph: String,
        val imageUrl: Image,
    )

    @Serializable
    private class Image(
        val contentUrl: String,
        val uploadTimestamp: String,
    )

    companion object {
        val INFO: SourceInfo =
            SourceInfo("volyn", "Волиньобленерго", "Волинська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val PROVIDER = "Volynoblenergo"
        private const val MAX_BYTES = 1L shl 20

        private val json = Json { ignoreUnknownKeys = true }

        /** The API writes a day as its midnight, marked as UTC although it means the day in Kyiv. */
        private val DAY = Regex("""(\d{4}-\d{2}-\d{2})T00:00:00\+00:00""")
        private val LINK = Regex("""/media/\d{4}/\d{2}/\w+\.png""")

        /** @throws IllegalArgumentException if [entry] is not in the known form. */
        private fun picture(entry: Entry): Picture {
            val day = requireNotNull(DAY.matchEntire(entry.dateGraph)) { "unknown day \"${entry.dateGraph}\"" }
            val image = entry.imageUrl
            require(LINK.matches(image.contentUrl)) { "unknown link \"${image.contentUrl}\"" }
            return Picture(entry.id, LocalDate.parse(day.groupValues[1]), image.contentUrl, Instant.parse(image.uploadTimestamp))
        }
    }
}
