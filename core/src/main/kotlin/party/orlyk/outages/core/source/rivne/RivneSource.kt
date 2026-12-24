package party.orlyk.outages.core.source.rivne

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded

/**
 * The schedules on the website of Рівнеобленерго: one page with a table for today and, once it is published,
 * tomorrow. Just after midnight the table can still have yesterday. A day that does not parse does not hold back the
 * others; a page that does not parse yields no versions.
 *
 * The page is read through a 1 MiB cap.
 */
class RivneSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val url: String = "https://www.roe.vsei.ua/disconnections",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val page = http.getBounded("Rivneoblenergo", url, userAgent, MAX_BYTES, accept = ContentType.Text.Html)
        return try {
            RivneScheduleParser.parse(info, page)
        } catch (e: ScheduleParseException) {
            CurrentResult(emptyList(), listOf(e))
        }
    }

    companion object {
        val INFO: SourceInfo = SourceInfo("rivne", "Рівнеобленерго", "Рівненська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val MAX_BYTES = 1L shl 20
    }
}
