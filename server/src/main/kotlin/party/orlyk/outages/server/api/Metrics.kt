package party.orlyk.outages.server.api

import party.orlyk.outages.core.api.SourceErrorKind
import party.orlyk.outages.core.api.SourceHealth
import party.orlyk.outages.core.source.SourceInfo
import kotlin.time.Instant

private const val LAST_SUCCESS = "outages_source_last_success_timestamp_seconds"
private const val LAST_POLL = "outages_source_last_poll_info"

/**
 * Returns the state of [sources] in Prometheus' text format: when each was last read, and how its last poll ended.
 *
 * A source that was never read has [startedAt], the time the server started, so that its age counts from there. The
 * result of a poll is a label with the constant value 1, and every source has exactly one such line: with two for one
 * source, a query that joins the two metrics by source fails for all of them.
 */
internal fun metricsText(
    sources: List<Pair<SourceInfo, SourceHealth>>,
    startedAt: Instant,
): String =
    buildString {
        append("# HELP $LAST_SUCCESS When the source was last read, or when the server started if it never was.\n")
        append("# TYPE $LAST_SUCCESS gauge\n")
        for ((info, health) in sources) {
            val time = (health.lastSuccess ?: startedAt).epochSeconds
            append("$LAST_SUCCESS{source=\"${info.id}\",operator=\"${info.name}\"} $time\n")
        }
        append("# HELP $LAST_POLL How the last poll of the source ended: ok, unreachable, format, internal, or none before the first.\n")
        append("# TYPE $LAST_POLL gauge\n")
        for ((info, health) in sources) {
            append("$LAST_POLL{source=\"${info.id}\",result=\"${result(health)}\"} 1\n")
        }
    }

/**
 * The store keeps the last error after a success, so an error counts only if it is the later of the two. With equal times
 * it is: a poll can fail after its success was stored, but no poll starts at the moment another one failed.
 */
private fun result(health: SourceHealth): String {
    val lastSuccess = health.lastSuccess
    val lastErrorAt = health.lastErrorAt
    val failing = lastErrorAt != null && (lastSuccess == null || lastErrorAt >= lastSuccess)
    return when (health.lastErrorKind.takeIf { failing }) {
        SourceErrorKind.UNREACHABLE -> "unreachable"
        SourceErrorKind.FORMAT -> "format"
        SourceErrorKind.INTERNAL -> "internal"
        null -> if (lastSuccess == null) "none" else "ok"
    }
}
