package party.orlyk.outages.core.source

import kotlinx.serialization.Serializable
import party.orlyk.outages.core.model.ScheduleVersion

/**
 * Thrown when a source document is not fully understood by its parser.
 *
 * Source data is untrusted, so a parser rejects the whole document on the first deviation
 * from the format it knows instead of guessing; the message names the offending line.
 */
class ScheduleParseException(
    message: String,
) : Exception(message)

/**
 * Thrown when a fetch from a source failed: the request could not be completed (connection
 * error, timeout), the source answered with an error status, or its body was not the document
 * it should be. The cause is attached when there is one.
 */
open class SourceFetchException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Thrown when a source answers HTTP 429; the caller is expected to back off before the next request. */
class SourceRateLimitedException(
    message: String,
) : SourceFetchException(message)

/**
 * What a [ScheduleSource] offers beyond its current schedule.
 *
 * It travels in every [SourceInfo], and an installed app that does not know a value rejects the whole list of sources
 * and every schedule answer that carries it. So the server may send another value only once the installed versions of
 * the app know it.
 */
enum class Capability { SCHEDULE, ADDRESS_LOOKUP, LIVE_OUTAGES, ARCHIVE }

/**
 * Describes one outage-schedule source: [id] is the stable identifier used in storage and push
 * topics, [name] and [region] are display strings, and [groups] lists the group ids its
 * schedules use, such as "3.1".
 *
 * With [announcesLate] the source has a regular schedule of hours in which outages are only
 * [possible][ScheduleVersion.possible], and announces each outage shortly before it starts. A day without
 * outages then only means that none was announced so far, so the possible ones have to be shown with it.
 */
@Serializable
data class SourceInfo(
    val id: String,
    val name: String,
    val region: String,
    val groups: List<String>,
    val capabilities: Set<Capability>,
    val announcesLate: Boolean = false,
)

/** A region's schedule publisher. */
interface ScheduleSource {
    val info: SourceInfo

    /**
     * Fetches the schedules the source currently publishes, one version per date. A date the
     * source has not published yet is absent from the result, or its version has neither groups
     * nor emergency when the source itself says that the date waits for its schedule.
     *
     * A published document that is not in the format the parser knows, meaning the source changed
     * its format, does not fail the call: its [ScheduleParseException] is returned in
     * [CurrentResult.parseFailures] next to the versions of the documents that did parse.
     *
     * @throws SourceFetchException when the fetch itself failed, so the source's data is unknown;
     * [SourceRateLimitedException] when the source asks the caller to slow down.
     */
    suspend fun fetchCurrent(): CurrentResult
}

/**
 * What [ScheduleSource.fetchCurrent] read: the [versions] whose documents parsed, one per date, and
 * a [ScheduleParseException] for each published document that did not. Callers report
 * [parseFailures] separately from fetch failures.
 */
data class CurrentResult(
    val versions: List<ScheduleVersion>,
    val parseFailures: List<ScheduleParseException>,
)

/** A source that can also list the schedules it published earlier. */
interface ArchiveSource {
    /**
     * Fetches every archived schedule version; documents that cannot be parsed are counted in
     * [ArchiveResult.unparseable] instead of failing the call.
     *
     * @throws SourceFetchException as for [ScheduleSource.fetchCurrent].
     */
    suspend fun fetchArchive(): ArchiveResult
}

/** The archived [versions] a source could parse and the number of archived documents it could not. */
data class ArchiveResult(
    val versions: List<ScheduleVersion>,
    val unparseable: Int,
)
