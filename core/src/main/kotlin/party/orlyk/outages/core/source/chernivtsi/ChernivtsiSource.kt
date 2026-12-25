package party.orlyk.outages.core.source.chernivtsi

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded

/**
 * The schedules on the website of Чернівціобленерго: a page for the current day and one for the next, which has the same
 * table until the next day's is published. Each table is filed under the date that it names.
 *
 * One fetch is two requests, one at a time, and a failed one fails the fetch. A page that does not parse does not hold back
 * the other. Every page is read through a 1 MiB cap.
 */
class ChernivtsiSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val url: String = "https://oblenergo.cv.ua/shutdowns/",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val versions = sortedMapOf<LocalDate, ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        for (address in listOf(url, "$url?next")) {
            val page = http.getBounded("Chernivtsioblenergo", address, userAgent, MAX_BYTES, accept = ContentType.Text.Html)
            try {
                ChernivtsiPageParser.parse(info, page)?.let { versions[it.date] = it }
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        return CurrentResult(versions.values.toList(), failures)
    }

    companion object {
        val INFO: SourceInfo =
            SourceInfo("chernivtsi", "Чернівціобленерго", "Чернівецька область", (1..12).map { "$it" }, setOf(Capability.SCHEDULE))

        private const val MAX_BYTES = 1L shl 20
    }
}
