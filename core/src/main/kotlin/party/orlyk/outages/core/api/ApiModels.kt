package party.orlyk.outages.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import party.orlyk.outages.core.model.ScheduleVersion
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
