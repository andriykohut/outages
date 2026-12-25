package party.orlyk.outages.core.source.mykolaiv

import io.ktor.client.HttpClient
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded

/**
 * The schedules of Миколаївобленерго, from the API behind its website.
 *
 * One fetch is three requests, one at a time: the days, and the lists of queues and half-hours whose ids the days use.
 * When no day is published, it is only the first. A day that does not parse does not hold back the other. Every body is
 * read through a 1 MiB cap.
 */
class MykolaivSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val baseUrl: String = "https://off.energy.mk.ua/api",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val active = array("v2/schedule/active")
        if (active.isEmpty()) return CurrentResult(emptyList(), emptyList())
        val queues = array("outage-queue/by-type/$HOURLY_OUTAGES")
        val slots = array("schedule/time-series")
        return try {
            MykolaivScheduleParser.parse(info, queues, slots, active)
        } catch (e: ScheduleParseException) {
            CurrentResult(emptyList(), listOf(e))
        }
    }

    private suspend fun array(path: String): JsonArray {
        val url = "$baseUrl/$path"
        val body = http.getBounded("Mykolaivoblenergo", url, userAgent, MAX_BYTES)
        return try {
            Json.decodeFromString(JsonArray.serializer(), body)
        } catch (e: SerializationException) {
            throw SourceFetchException("Mykolaivoblenergo answered with a body that is not a JSON array for $url", e)
        }
    }

    companion object {
        val INFO: SourceInfo =
            SourceInfo("mykolaiv", "Миколаївобленерго", "Миколаївська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        /** The API's id for the queues of hourly outages; it has others for emergency shutdowns. */
        private const val HOURLY_OUTAGES = 3

        private const val MAX_BYTES = 1L shl 20
    }
}
