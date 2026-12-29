package party.orlyk.outages.sync

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import io.ktor.client.HttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readBuffer
import kotlinx.io.readByteArray
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import party.orlyk.outages.core.api.ApiJson
import party.orlyk.outages.core.api.HistoryResponse
import party.orlyk.outages.core.api.ScheduleResponse
import party.orlyk.outages.core.source.SourceInfo
import kotlin.coroutines.cancellation.CancellationException

/** The server could not be read: it was unreachable, answered with an error status, or sent a body that is not what was asked for. */
class ServerException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** The app's client for our server's HTTP API. */
@Inject
class ServerApi(
    private val http: HttpClient,
    @Named("serverUrl") private val baseUrl: String,
    @Named("userAgent") private val userAgent: String,
) {
    /**
     * Fetches the schedules that the server currently holds for [sourceId].
     *
     * The body is untrusted: it is read through a cap of 1 MiB and decoded with [ApiJson].
     *
     * @throws ServerException for a non-2xx status, a transport failure, a body over the cap or a body that is not
     * a [ScheduleResponse]. Cancellation passes through.
     */
    suspend fun schedule(sourceId: String): ScheduleResponse =
        get("$baseUrl/v1/sources/$sourceId/schedule", ScheduleResponse.serializer(), "a schedule")

    /**
     * Fetches the history of [group], one of the groups of [sourceId]. The body is treated as that of [schedule] is.
     *
     * @throws ServerException as [schedule] does, for a body that is not a [HistoryResponse].
     */
    suspend fun history(
        sourceId: String,
        group: String,
    ): HistoryResponse = get("$baseUrl/v1/sources/$sourceId/groups/$group/history", HistoryResponse.serializer(), "a history")

    /**
     * Fetches the sources the server covers. The body is treated as that of [schedule] is.
     *
     * @throws ServerException as [schedule] does, for a body that is not a list of [SourceInfo].
     */
    suspend fun sources(): List<SourceInfo> = get("$baseUrl/v1/sources", ListSerializer(SourceInfo.serializer()), "a list of sources")

    private suspend fun <T> get(
        url: String,
        serializer: KSerializer<T>,
        expected: String,
    ): T {
        val body =
            try {
                http
                    .prepareGet(url) {
                        header(HttpHeaders.UserAgent, userAgent)
                        accept(ContentType.Application.Json)
                    }.execute { response ->
                        if (response.status.value !in
                            200..299
                        ) {
                            throw ServerException("Server answered HTTP ${response.status.value} for $url")
                        }
                        response.readCapped(url)
                    }
            } catch (e: ServerException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ServerException("Request to $url failed: ${e.message}", e)
            }
        return try {
            ApiJson.json.decodeFromString(serializer, body)
        } catch (e: IllegalArgumentException) {
            // Covers SerializationException and the validation errors that the model types throw while decoding.
            throw ServerException("Server answered with a body that is not $expected", e)
        }
    }

    private suspend fun HttpResponse.readCapped(url: String): String {
        // One byte past the cap tells "exactly MaxBytes" from "more than MaxBytes" without reading the rest.
        val bytes = bodyAsChannel().readBuffer(MaxBytes + 1).readByteArray()
        if (bytes.size > MaxBytes) throw ServerException("Response for $url exceeds $MaxBytes bytes")
        return bytes.decodeToString()
    }

    private companion object {
        const val MaxBytes = 1L shl 20
    }
}
