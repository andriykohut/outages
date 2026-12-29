package party.orlyk.outages.server.api

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import party.orlyk.outages.core.api.ApiJson
import party.orlyk.outages.core.api.HealthResponse
import party.orlyk.outages.core.api.HistoryResponse
import party.orlyk.outages.core.api.ScheduleResponse
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.server.poll.RETENTION_DAYS
import party.orlyk.outages.server.store.VersionStore
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/** When no source was fetched successfully for longer than this, `/health` answers 503. */
private val HEALTH_MAX_AGE = 30.minutes

/** An address in an error message; its group is the host. */
private val ADDRESS = Regex("""https?://([^\s/:,"]+)[^\s,"]*""")

/** Prometheus rejects a scrape whose content type it does not know. */
private val PROMETHEUS_TEXT = ContentType.parse("text/plain; version=0.0.4; charset=utf-8")

/**
 * Serves the read-only HTTP API from [store]:
 * - `GET /v1/sources`: the [SourceInfo] of every one of [sources];
 * - `GET /v1/sources/{id}/schedule`: a [ScheduleResponse] with the stored schedules dated today (in Kyiv, by
 *   [clock]) or later, 404 for an unknown id;
 * - `GET /v1/sources/{id}/groups/{group}/history`: a [HistoryResponse] for one group up to today, 404 for an unknown id or
 *   a group that the source does not have;
 * - `GET /health`: a [HealthResponse] reporting [pushMode], with status 503 when no source at all was fetched
 *   successfully in the last 30 minutes, which points to this server or its network and not to an operator. The
 *   errors do not name the addresses that were asked, which can be private; the log does;
 * - `GET /metrics`: the state of each source in Prometheus' text format (see [metricsText]).
 *
 * JSON bodies are encoded with [ApiJson] and the generated serializers, not through Ktor's content negotiation,
 * which finds serializers by reflection on the response's type. `Cache-Control` tells Cloudflare and the app
 * how long a response may be reused.
 */
fun Application.module(
    store: VersionStore,
    sources: List<ScheduleSource>,
    pushMode: String,
    clock: Clock,
) {
    val startedAt = clock.now()
    routing {
        get("/v1/sources") {
            call.response.header(HttpHeaders.CacheControl, "public, max-age=3600")
            call.respondJson(ListSerializer(SourceInfo.serializer()), sources.map { it.info })
        }

        get("/v1/sources/{id}/schedule") {
            val info = sources.firstOrNull { it.info.id == call.parameters["id"] }?.info
            if (info == null) {
                call.respond(HttpStatusCode.NotFound)
                return@get
            }
            val response =
                ScheduleResponse(
                    source = info,
                    checkedAt = store.health(info.id).lastSuccess,
                    days = store.currentDays(info.id, Kyiv.today(clock)),
                )
            call.response.header(HttpHeaders.CacheControl, "public, max-age=60")
            call.respondJson(ScheduleResponse.serializer(), response)
        }

        get("/v1/sources/{id}/groups/{group}/history") {
            val info = sources.firstOrNull { it.info.id == call.parameters["id"] }?.info
            val group = call.parameters["group"]?.takeIf { it in info?.groups.orEmpty() }
            if (info == null || group == null) {
                call.respond(HttpStatusCode.NotFound)
                return@get
            }
            val today = Kyiv.today(clock)
            val firstDay = today.minus(RETENTION_DAYS, DateTimeUnit.DAY)
            val versions = store.groupVersions(info.id, group, firstDay, today)
            val response =
                HistoryResponse(
                    sourceId = info.id,
                    group = group,
                    today = today,
                    days = historyDays(versions, store.readDays(info.id, firstDay, today), group),
                    versions = versions.filter { it.date == today },
                )
            call.response.header(HttpHeaders.CacheControl, "public, max-age=60")
            call.respondJson(HistoryResponse.serializer(), response)
        }

        get("/health") {
            val now = clock.now()
            val sourceHealth =
                sources.map { source ->
                    store.health(source.info.id).let { it.copy(lastError = it.lastError?.let(::withoutAddresses)) }
                }
            val healthy = sourceHealth.any { health -> health.lastSuccess?.let { now - it <= HEALTH_MAX_AGE } == true }
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondJson(
                HealthResponse.serializer(),
                HealthResponse(push = pushMode, sources = sourceHealth),
                status = if (healthy) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable,
            )
        }

        get("/metrics") {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondText(metricsText(sources.map { it.info to store.health(it.info.id) }, startedAt), PROMETHEUS_TEXT)
        }
    }
}

/** Returns [message] with every address in it, and every other mention of the host of one, replaced by "<address>". */
private fun withoutAddresses(message: String): String {
    val hosts = ADDRESS.findAll(message).map { it.groupValues[1] }
    return hosts.fold(ADDRESS.replace(message, "<address>")) { text, host -> text.replace(host, "<address>") }
}

private suspend fun <T> ApplicationCall.respondJson(
    serializer: SerializationStrategy<T>,
    value: T,
    status: HttpStatusCode = HttpStatusCode.OK,
) = respondText(ApiJson.json.encodeToString(serializer, value), ContentType.Application.Json, status)
