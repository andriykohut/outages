package party.orlyk.outages.core.api

import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SourceInfo
import kotlin.time.Instant

/**
 * The [Json] configuration shared by the server and the app for the HTTP API and push payloads.
 * It ignores unknown keys so older clients keep decoding responses that gain fields.
 */
object ApiJson {
    val json: Json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
}

/**
 * The schedules a source currently publishes: one entry of [days] per date it has published. A day that
 * waits for its schedule after emergency shutdowns has an entry with neither groups nor emergency.
 * [checkedAt] is when the server last fetched the source successfully, or null if it never has.
 */
@Serializable
data class ScheduleResponse(
    val source: SourceInfo,
    val checkedAt: Instant?,
    val days: List<ScheduleVersion>,
)

/**
 * One past or present day of a group, on which its source was read.
 *
 * [ranges] are the hours without power by the day's schedule, null when the day ended without a schedule for the group.
 * [emergency] is true when the group was under emergency shutdowns at any time of the day, also when hours came back
 * afterwards. With neither, the source published nothing for the group: a day without scheduled outages.
 */
@Serializable
data class HistoryDay(
    val date: LocalDate,
    val ranges: List<TimeRange>?,
    val emergency: Boolean = false,
)

/**
 * The history of [group] of the source [sourceId] up to [today], the Kyiv date when the server answered.
 *
 * [days] has an entry, ascending by date, for each day of the last year on which the source was read. A date missing
 * between two of them is a day of which nothing is known. [versions] are the schedules published for [today], the latest
 * last, with no other group in them and without the hours in which an outage is only possible.
 */
@Serializable
data class HistoryResponse(
    val sourceId: String,
    val group: String,
    val today: LocalDate,
    val days: List<HistoryDay>,
    val versions: List<ScheduleVersion>,
)

/** Why a poll of a source failed. */
@Serializable
enum class SourceErrorKind {
    /** It gave no usable answer: it is down, blocks the server or limits its requests. */
    @SerialName("unreachable")
    UNREACHABLE,

    /** It answered with a document that the server does not understand. */
    @SerialName("format")
    FORMAT,

    /** The server itself failed in a way it does not expect, while it read the source or while it sent the pushes. */
    @SerialName("internal")
    INTERNAL,
}

/**
 * The fetch status of one source: when it last succeeded, and the message, time and kind of its last failure.
 * Each field is null while the corresponding event has not happened. For [SourceErrorKind.INTERNAL] the message is only
 * the exception's class. [lastErrorKind] is also null for a failure recorded by a server that did not keep kinds.
 */
@Serializable
data class SourceHealth(
    val id: String,
    val lastSuccess: Instant?,
    val lastError: String?,
    val lastErrorAt: Instant?,
    val lastErrorKind: SourceErrorKind? = null,
)

/** The server's health report; [push] names the active sender, "fcm" or "logging". */
@Serializable
data class HealthResponse(
    val push: String,
    val sources: List<SourceHealth>,
)
