package party.orlyk.outages.core.source.dtek

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded
import party.orlyk.outages.core.source.withNotice
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * A distribution network of ДТЕК: the name of the [file] with what its shutdowns page says, and the [names] by which the
 * headlines of ДТЕК's channel call its region.
 */
class DtekNetwork(
    val info: SourceInfo,
    val file: String,
    val names: Regex,
)

/**
 * The schedules of one [network] of ДТЕК, from a file in the folder [filesUrl].
 *
 * This class never asks ДТЕК's site. A program outside this repository reads the site's shutdowns page and renews the file
 * after every good reading, also when nothing changed; [DtekFileParser] describes the file. One fetch is a request for the
 * file and one for the page of ДТЕК's Telegram channel, each read through a cap of 1 MiB. A file that is older than
 * 20 minutes by [clock], or whose page is not of the day on which it was read, is a [SourceFetchException], because its
 * hours can be out of date.
 *
 * During emergency shutdowns the page can keep its hours, and then only the banner above them tells of these, or have no
 * schedule at all. Shutdowns in the whole network put every group in
 * [emergency][party.orlyk.outages.core.model.ScheduleVersion.emergency], on today and on every published day. Those in some
 * places, or in words that are not known, are today's
 * [emergencyNoticeAt][party.orlyk.outages.core.model.ScheduleVersion.emergencyNoticeAt], if today has hours. The page
 * does not say when they began, so the notice has the time of the day's first reading since which every file had it. It is
 * kept in memory: after a restart it is the time of the next file.
 *
 * The banner does not show all emergency shutdowns, so those that ДТЕК announces in its channel are such a notice too, with
 * the time of the message, even if they are in the whole region; [DtekChannelParser] tells which count. With both, the
 * notice has the earlier time. When the channel cannot be read, there are no hours either, because they could be ones that
 * do not apply.
 */
class DtekSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val filesUrl: String,
    private val network: DtekNetwork,
) : ScheduleSource {
    override val info: SourceInfo get() = network.info

    @Volatile
    private var noticeAt: LocalDateTime? = null

    override suspend fun fetchCurrent(): CurrentResult {
        val url = "${filesUrl.trimEnd('/')}/${network.file}"
        val document = document(http.getBounded(PROVIDER, url, userAgent, MAX_BYTES), url)
        val file =
            try {
                DtekFileParser.parse(info, document)
            } catch (e: ScheduleParseException) {
                return CurrentResult(emptyList(), listOf(e))
            }
        if (clock.now() - file.readAt !in -MAX_AHEAD..MAX_AGE) {
            throw SourceFetchException("$PROVIDER: ${network.file} was read at ${file.readAt}")
        }
        val readAt = file.readAt.toLocalDateTime(Kyiv.zone)
        if (file.today != readAt.date) {
            throw SourceFetchException("$PROVIDER: ${network.file} of $readAt has the page of ${file.today}")
        }
        val announcements =
            try {
                DtekChannelParser.parse(network.names, file.today, channelPage())
            } catch (e: ScheduleParseException) {
                return CurrentResult(emptyList(), listOf(e))
            }
        noticeAt = if (file.notice) noticeAt?.takeIf { it.date == readAt.date } ?: readAt else null
        return CurrentResult(
            file.versions.map { version ->
                if (version.date != file.today || version.groups.isEmpty()) return@map version
                val announced = version.withNotice(announcements)
                announced.copy(emergencyNoticeAt = listOfNotNull(announced.emergencyNoticeAt, noticeAt).minOrNull())
            },
            emptyList(),
        )
    }

    private suspend fun channelPage(): String =
        http.getBounded(CHANNEL_PROVIDER, CHANNEL_URL, userAgent, MAX_BYTES, accept = ContentType.Text.Html)

    private fun document(
        body: String,
        url: String,
    ): JsonObject =
        try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (e: SerializationException) {
            throw SourceFetchException("$PROVIDER: the body is not JSON for $url", e)
        } ?: throw SourceFetchException("$PROVIDER: the body is not a JSON object for $url")

    companion object {
        val NETWORKS: List<DtekNetwork> =
            listOf(
                network("dtek-oem", "ДТЕК Одеські електромережі", "Одеська область", "odesa.json", "Оде(?:щин|с)"),
                network(
                    "dtek-krem",
                    "ДТЕК Київські регіональні електромережі",
                    "Київська область",
                    "kyiv-region.json",
                    // "Київ" alone is the city, which is another network. A headline can name only districts of the region, and
                    // without "район" such a name can be a street in the city.
                    """Київщин|Київськ\p{L}+(?:(?:,| та| і| й) \p{L}+)* област|""" +
                        """(?:Білоцерківськ|Бориспільськ|Броварськ|Бучанськ|Вишгородськ|Обухівськ|Фастівськ)""" +
                        """\p{L}+(?:(?:,| та| і| й) \p{L}+)* район""",
                ),
            )

        private const val PROVIDER = "The files of DTEK's pages"
        private const val CHANNEL_PROVIDER = "DTEK's channel"
        private const val CHANNEL_URL = "https://t.me/s/${DtekChannelParser.CHANNEL}"
        private const val MAX_BYTES = 1L shl 20

        private val MAX_AGE = 20.minutes

        /** How far the clock of the program that writes the files may be ahead. */
        private val MAX_AHEAD = 5.minutes

        private fun network(
            id: String,
            name: String,
            region: String,
            file: String,
            names: String,
        ) = DtekNetwork(
            SourceInfo(id, name, region, SIX_QUEUES, setOf(Capability.SCHEDULE)),
            file,
            Regex(names, RegexOption.IGNORE_CASE),
        )
    }
}
