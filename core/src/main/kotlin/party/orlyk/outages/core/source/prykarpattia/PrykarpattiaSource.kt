package party.orlyk.outages.core.source.prykarpattia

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
 * The schedules of Прикарпаттяобленерго, from the API behind its website, which answers for one group at a time.
 *
 * One fetch asks for every group, one request at a time, or only for the first group when that one has no days: then
 * nothing is published. The versions need all the answers, so one failed request fails the fetch, and answers that do
 * not parse yield no versions. Every body is read through a 1 MiB cap.
 */
class PrykarpattiaSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val baseUrl: String = "https://be-svitlo.oe.if.ua",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val answers = LinkedHashMap<String, JsonArray>()
        for (group in info.groups) {
            val answer = answer(group)
            if (answers.isEmpty() && answer.isEmpty()) return CurrentResult(emptyList(), emptyList())
            answers[group] = answer
        }
        return try {
            CurrentResult(PrykarpattiaScheduleParser.parse(info, answers), emptyList())
        } catch (e: ScheduleParseException) {
            CurrentResult(emptyList(), listOf(e))
        }
    }

    private suspend fun answer(group: String): JsonArray {
        val url = "$baseUrl/schedule-by-queue?queue=$group"
        val body = http.getBounded("Prykarpattiaoblenergo", url, userAgent, MAX_BYTES)
        return try {
            Json.decodeFromString(JsonArray.serializer(), body)
        } catch (e: SerializationException) {
            throw SourceFetchException("Prykarpattiaoblenergo answered with a body that is not a JSON array for $url", e)
        }
    }

    companion object {
        val INFO: SourceInfo =
            SourceInfo("prykarpattia", "Прикарпаттяобленерго", "Івано-Франківська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val MAX_BYTES = 1L shl 20
    }
}
