package party.orlyk.outages.core.source.zhytomyr

import io.ktor.client.HttpClient
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * The schedules of Житомиробленерго, from the file at [fileUrl].
 *
 * This class never asks the operator's site, which gives some programs a table with other hours. A program outside this
 * repository reads the site's page in two ways and renews the file after every good reading, also when nothing changed;
 * [ZhytomyrFileParser] describes the file. One fetch is one request, read through a 1 MiB cap. A file that is older than
 * 20 minutes by [clock] is a [SourceFetchException], because its hours can be out of date.
 *
 * While the site says that emergency shutdowns replace the schedules, every group is in
 * [emergency][party.orlyk.outages.core.model.ScheduleVersion.emergency] today.
 */
class ZhytomyrSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val fileUrl: String,
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val text = http.getBounded(PROVIDER, fileUrl, userAgent, MAX_BYTES)
        val file =
            try {
                ZhytomyrFileParser.parse(info, text)
            } catch (e: ScheduleParseException) {
                return CurrentResult(emptyList(), listOf(e))
            }
        if (clock.now() - file.readAt !in -MAX_AHEAD..MAX_AGE) {
            throw SourceFetchException("$PROVIDER was read at ${file.readAt}")
        }
        return CurrentResult(file.versions, emptyList())
    }

    companion object {
        val INFO: SourceInfo =
            SourceInfo("zhytomyr", "Житомиробленерго", "Житомирська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val PROVIDER = "The file of Zhytomyroblenergo's page"
        private const val MAX_BYTES = 1L shl 20

        private val MAX_AGE = 20.minutes

        /** How far the clock of the program that writes the file may be ahead. */
        private val MAX_AHEAD = 5.minutes
    }
}
