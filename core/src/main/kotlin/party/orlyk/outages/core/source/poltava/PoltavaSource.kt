package party.orlyk.outages.core.source.poltava

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import io.ktor.http.parametersOf
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format.char
import kotlinx.datetime.plus
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded
import party.orlyk.outages.core.source.postFormBounded
import party.orlyk.outages.core.source.withNotice
import kotlin.time.Clock

/**
 * The schedules of Полтаваобленерго, from the operator's website, which can be reached only from Ukraine. [siteUrl] is
 * another address of the same site for a caller elsewhere.
 *
 * One fetch is two requests, one at a time: for today and for tomorrow in Kyiv, by [clock]. A failed one fails the fetch,
 * and an answer that does not parse does not hold back the other.
 *
 * With [readsChannel] a published schedule of today takes one more request, for the public page of the operator's Telegram
 * channel. Emergency shutdowns that it announces today are reported as today's
 * [emergencyNoticeAt][party.orlyk.outages.core.model.ScheduleVersion.emergencyNoticeAt]. When the channel cannot be read,
 * there are no hours either, because they could be ones that do not apply.
 *
 * Every answer is read through a 1 MiB cap.
 */
class PoltavaSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val siteUrl: String = SITE_URL,
    private val readsChannel: Boolean = false,
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val today = Kyiv.today(clock)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
            val answer = answer(date)
            try {
                PoltavaPageParser.parse(info, date, answer)?.let { versions += it }
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        if (!readsChannel || versions.none { it.date == today }) return CurrentResult(versions, failures)

        val page = http.getBounded("Poltavaoblenergo's channel", CHANNEL_URL, userAgent, MAX_BYTES, accept = ContentType.Text.Html)
        return try {
            val announcements = PoltavaChannelParser.parse(page)
            CurrentResult(versions.map { if (it.date == today) it.withNotice(announcements) else it }, failures)
        } catch (e: ScheduleParseException) {
            CurrentResult(emptyList(), failures + e)
        }
    }

    private suspend fun answer(date: LocalDate): String =
        http.postFormBounded(
            "Poltavaoblenergo",
            "${siteUrl.trimEnd('/')}/customs/newgpv-info.php",
            userAgent,
            MAX_BYTES,
            parametersOf("seldate", """{"date_in":"${DAY.format(date)}"}"""),
            ContentType.Text.Html,
        )

    companion object {
        const val SITE_URL = "https://www.poe.pl.ua"

        val INFO: SourceInfo =
            SourceInfo("poltava", "Полтаваобленерго", "Полтавська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val CHANNEL_URL = "https://t.me/s/${PoltavaChannelParser.CHANNEL}"
        private const val MAX_BYTES = 1L shl 20

        private val DAY =
            LocalDate.Format {
                day()
                char('-')
                monthNumber()
                char('-')
                year()
            }
    }
}
