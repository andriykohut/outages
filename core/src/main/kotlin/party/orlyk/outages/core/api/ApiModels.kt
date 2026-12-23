package party.orlyk.outages.core.api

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

/**
 * The fetch status of one source: when it last succeeded, and the message and time of its last failure.
 * Each field is null while the corresponding event has not happened.
 */
@Serializable
data class SourceHealth(
    val id: String,
    val lastSuccess: Instant?,
    val lastError: String?,
    val lastErrorAt: Instant?,
)

/** The server's health report; [push] names the active sender, "fcm" or "logging". */
@Serializable
data class HealthResponse(
    val push: String,
    val sources: List<SourceHealth>,
)
