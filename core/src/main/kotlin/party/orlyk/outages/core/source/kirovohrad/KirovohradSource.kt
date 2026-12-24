package party.orlyk.outages.core.source.kirovohrad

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
 * The schedules of Кіровоградобленерго, read from the public page of its Telegram channel for the city of
 * Kropyvnytskyi. The operator has a channel for each district, and all of them carry the schedule of the whole region. The page has the 20 newest messages; those about today and tomorrow in Kyiv, by [clock], count.
 *
 * Emergency shutdowns that the operator announces in the channel today are reported as today's
 * [emergencyNoticeAt][party.orlyk.outages.core.model.ScheduleVersion.emergencyNoticeAt]. The page is read through a
 * 1 MiB cap.
 */
class KirovohradSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val url: String = "https://t.me/s/SvitloKropyvnytskyiMisto",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val page = http.getBounded("Kirovohradoblenergo's channel", url, userAgent, MAX_BYTES, accept = ContentType.Text.Html)
        return try {
            KirovohradChannelParser.parse(info, Kyiv.today(clock), page)
        } catch (e: ScheduleParseException) {
            CurrentResult(emptyList(), listOf(e))
        }
    }

    companion object {
        val INFO: SourceInfo =
            SourceInfo("kirovohrad", "Кіровоградобленерго", "Кіровоградська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val MAX_BYTES = 1L shl 20
    }
}
