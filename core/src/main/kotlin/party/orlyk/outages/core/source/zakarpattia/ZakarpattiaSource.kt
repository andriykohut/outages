package party.orlyk.outages.core.source.zakarpattia

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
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
 * The schedules of Закарпаттяобленерго, which publishes them as two pictures, one for today and one for tomorrow. The API
 * behind its website has their links, which are empty while there is no schedule.
 *
 * One fetch asks for the links and then for the pictures, one request at a time. The day of a picture is the one in its
 * title, because the operator can put tomorrow's picture in today's place in the evening. Only today and tomorrow in Kyiv,
 * by [clock], are returned. A picture never changes, so one that was read is not asked for again while it is published. One
 * that does not parse does not hold back the other, even if that is an older one for the same day. Every body is read
 * through a 1 MiB cap.
 */
class ZakarpattiaSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val baseUrl: String = "https://api-outage-zakarpat-energy.inneti.net",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    /** The pictures that the last fetch read, by link. */
    @Volatile
    private var known: Map<String, ZakarpattiaPicture> = emptyMap()

    override suspend fun fetchCurrent(): CurrentResult {
        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        val read = mutableMapOf<String, ZakarpattiaPicture>()
        try {
            for (link in links()) {
                try {
                    val uploadedAt = uploadedAt(link)
                    val picture = known[link] ?: ZakarpattiaPictureParser.parse(info.groups, picture(link))
                    // Schedules come out on their day or the day before, so another day is a mistake in the title.
                    if (picture.day !in uploadedAt.date..uploadedAt.date.plus(1, DateTimeUnit.DAY)) {
                        throw ScheduleParseException("uploaded on ${uploadedAt.date} for ${picture.day}")
                    }
                    read[link] = picture
                    versions += ScheduleVersion(info.id, picture.day, uploadedAt, picture.hours)
                } catch (e: ScheduleParseException) {
                    failures += ScheduleParseException("$link: ${e.message}")
                }
            }
        } catch (e: ScheduleParseException) {
            failures += e
        }
        known = read
        val today = Kyiv.today(clock)
        val newest =
            listOf(today, today.plus(1, DateTimeUnit.DAY)).mapNotNull { day ->
                versions.filter { it.date == day }.maxByOrNull { it.publishedAt }
            }
        return CurrentResult(newest, failures)
    }

    /**
     * The links of the published pictures. The API sends the list of options alone or in a collection, whichever is in its
     * cache, and an empty one to a request that its bot check turns away.
     */
    private suspend fun links(): List<String> {
        val url = "$baseUrl/api/options?" + OPTIONS.joinToString("&") { "option_key%5B%5D=$it" }
        val body = http.getBounded(PROVIDER, url, userAgent, MAX_BYTES)
        val answer =
            try {
                Json.parseToJsonElement(body)
            } catch (e: SerializationException) {
                throw SourceFetchException("$PROVIDER answered with a body that is not JSON for $url", e)
            }
        val list =
            answer as? JsonArray ?: (answer as? JsonObject)?.get("hydra:member") as? JsonArray
                ?: throw SourceFetchException("$PROVIDER answered without a list of options for $url")
        if (list.isEmpty()) throw SourceFetchException("$PROVIDER answered with an empty list of options for $url")
        val options =
            try {
                json.decodeFromJsonElement(ListSerializer(Option.serializer()), list)
            } catch (e: IllegalArgumentException) {
                throw ScheduleParseException("unexpected list of options: ${e.message}")
            }
        if (options.map { it.optionKey }.sorted() != OPTIONS) {
            throw ScheduleParseException("unexpected options: ${options.joinToString { it.optionKey }}")
        }
        return options.map { it.value }.filter { it.isNotEmpty() }.distinct()
    }

    private suspend fun picture(link: String): ByteArray =
        http.getBoundedBytes(PROVIDER, "$baseUrl$link", userAgent, MAX_BYTES, accept = ContentType.Image.PNG)

    @Serializable
    private class Option(
        val optionKey: String,
        val value: String,
    )

    companion object {
        val INFO: SourceInfo =
            SourceInfo("zakarpattia", "Закарпаттяобленерго", "Закарпатська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val PROVIDER = "Zakarpattiaoblenergo"
        private const val MAX_BYTES = 1L shl 20

        private val OPTIONS = listOf("pw_gpv_image_today", "pw_gpv_image_tomorrow")

        private val json = Json { ignoreUnknownKeys = true }

        private val LINK = Regex("""/media/\d{4}/\d{2}/([0-9a-f]{8})[0-9a-f]{5}_GPV\.png""")

        /**
         * The time in Kyiv at which the picture was uploaded: its name begins with the seconds since 1970, in hexadecimal. The
         * date that the API gives for an option is not used, because it can stay when the option gets another picture.
         */
        private fun uploadedAt(link: String): LocalDateTime {
            val name = LINK.matchEntire(link) ?: throw ScheduleParseException("unknown link")
            return Instant.fromEpochSeconds(name.groupValues[1].toLong(radix = 16)).toLocalDateTime(Kyiv.zone)
        }
    }
}
