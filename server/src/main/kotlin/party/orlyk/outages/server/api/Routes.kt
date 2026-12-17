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
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import party.orlyk.outages.core.api.ApiJson
import party.orlyk.outages.core.api.HealthResponse
import party.orlyk.outages.core.api.ScheduleResponse
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.server.store.VersionStore
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/** A source whose last successful fetch is older than this makes `/health` answer 503. */
private val HEALTH_MAX_AGE = 30.minutes

/**
 * Serves the read-only HTTP API from [store]:
 * - `GET /v1/sources`: the [SourceInfo] of every one of [sources];
 * - `GET /v1/sources/{id}/schedule`: a [ScheduleResponse] with the stored schedules dated today (in Kyiv, by
 *   [clock]) or later, 404 for an unknown id;
 * - `GET /health`: a [HealthResponse] reporting [pushMode], with status 503 when any source has never been fetched
 *   successfully or last succeeded more than 30 minutes ago.
 *
 * Bodies are encoded with [ApiJson] and the generated serializers, not through Ktor's content negotiation,
 * which finds serializers by reflection on the response's type. `Cache-Control` tells Cloudflare and the app
 * how long a response may be reused.
 */
fun Application.module(
    store: VersionStore,
    sources: List<ScheduleSource>,
    pushMode: String,
    clock: Clock,
) {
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

        get("/health") {
            val now = clock.now()
            val sourceHealth = sources.map { store.health(it.info.id) }
            val healthy = sourceHealth.all { health -> health.lastSuccess?.let { now - it <= HEALTH_MAX_AGE } == true }
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondJson(
                HealthResponse.serializer(),
                HealthResponse(push = pushMode, sources = sourceHealth),
                status = if (healthy) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable,
            )
        }
    }
}

private suspend fun <T> ApplicationCall.respondJson(
    serializer: SerializationStrategy<T>,
    value: T,
    status: HttpStatusCode = HttpStatusCode.OK,
) = respondText(ApiJson.json.encodeToString(serializer, value), ContentType.Application.Json, status)
