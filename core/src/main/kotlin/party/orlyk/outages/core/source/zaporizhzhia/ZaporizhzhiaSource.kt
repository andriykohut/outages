package party.orlyk.outages.core.source.zaporizhzhia

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded
import kotlin.time.Clock

/**
 * The schedules of Запоріжжяобленерго for today and tomorrow in Kyiv, by [clock], from the posts on the operator's website,
 * which can be reached only from Ukraine. [siteUrl] is another address of the same site for a caller elsewhere.
 *
 * One fetch is one request, for the page with the 20 newest posts, read through a 1 MiB cap. Emergency shutdowns that they
 * announce today are reported as today's
 * [emergencyNoticeAt][party.orlyk.outages.core.model.ScheduleVersion.emergencyNoticeAt].
 *
 * The site's certificate comes from the root "Certum Trusted Root CA", which Java and Android before 14 do not know, so
 * [http] has to be made to trust it.
 */
class ZaporizhzhiaSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val siteUrl: String = SITE_URL,
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val url = "${siteUrl.trimEnd('/')}/outage/"
        val page = http.getBounded("Zaporizhzhiaoblenergo", url, userAgent, MAX_BYTES, accept = ContentType.Text.Html)
        return ZaporizhzhiaPageParser.parse(info, clock.now(), page)
    }

    companion object {
        const val SITE_URL = "https://www.zoe.com.ua"

        val INFO: SourceInfo =
            SourceInfo("zaporizhzhia", "Запоріжжяобленерго", "Запорізька область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val MAX_BYTES = 1L shl 20
    }
}
