package party.orlyk.outages.core.source.kharkiv

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded
import kotlin.time.Clock

/**
 * The schedules of Харківобленерго, read from the public page of its Telegram channel. The page has the newest
 * messages of several days; the newest schedule for today and for tomorrow in Kyiv, by [clock], counts.
 *
 * Emergency shutdowns that the operator announces in the same channel today are reported as today's
 * [emergencyNoticeAt][party.orlyk.outages.core.model.ScheduleVersion.emergencyNoticeAt]. The page is read through a
 * 1 MiB cap.
 */
class KharkivSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val url: String = "https://t.me/s/kharkivenergy",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val page = http.getBounded("Kharkivoblenergo's channel", url, userAgent, MAX_BYTES, accept = ContentType.Text.Html)
        return try {
            KharkivChannelParser.parse(info, Kyiv.today(clock), page)
        } catch (e: ScheduleParseException) {
            CurrentResult(emptyList(), listOf(e))
        }
    }

    companion object {
        val INFO: SourceInfo = SourceInfo("kharkiv", "Харківобленерго", "Харківська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val MAX_BYTES = 1L shl 20
    }
}
