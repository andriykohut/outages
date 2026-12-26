package party.orlyk.outages.server.api

import party.orlyk.outages.core.api.SourceErrorKind
import party.orlyk.outages.core.api.SourceHealth
import party.orlyk.outages.core.source.loe.LoeSource
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.time.Instant

class MetricsTest {
    private val startedAt = Instant.parse("2026-12-16T10:00:00Z")

    private fun at(minute: Int) = Instant.parse("2026-12-16T09:${minute.toString().padStart(2, '0')}:00Z")

    private fun loe(
        lastSuccess: Instant? = null,
        lastErrorAt: Instant? = null,
        lastErrorKind: SourceErrorKind? = null,
    ) = LoeSource.INFO to SourceHealth("loe", lastSuccess, lastErrorAt?.let { "an error" }, lastErrorAt, lastErrorKind)

    private fun assertLoe(
        time: Long,
        result: String,
        health: SourceHealth,
    ) {
        val text = metricsText(listOf(LoeSource.INFO to health), startedAt)
        assertContains(text, "outages_source_last_success_timestamp_seconds{source=\"loe\",operator=\"Львівобленерго\"} $time\n")
        assertContains(text, "outages_source_last_poll_info{source=\"loe\",result=\"$result\"} 1\n")
    }

    @Test
    fun oneLinePerSourceAndMetric() {
        val other = LoeSource.INFO.copy(id = "other", name = "Інший") to SourceHealth("other", at(20), "x", at(58), SourceErrorKind.FORMAT)

        assertEquals(
            """
            # HELP outages_source_last_success_timestamp_seconds When the source was last read, or when the server started if it never was.
            # TYPE outages_source_last_success_timestamp_seconds gauge
            outages_source_last_success_timestamp_seconds{source="loe",operator="Львівобленерго"} 1797414900
            outages_source_last_success_timestamp_seconds{source="other",operator="Інший"} 1797412800
            # HELP outages_source_last_poll_info How the last poll of the source ended: ok, unreachable, format, internal, or none before the first.
            # TYPE outages_source_last_poll_info gauge
            outages_source_last_poll_info{source="loe",result="ok"} 1
            outages_source_last_poll_info{source="other",result="format"} 1

            """.trimIndent(),
            metricsText(listOf(loe(lastSuccess = at(55)), other), startedAt),
        )
    }

    @Test
    fun aSourceThatRecoveredIsOk() = assertLoe(1797414900, "ok", loe(at(55), at(50), SourceErrorKind.UNREACHABLE).second)

    @Test
    fun aSourceNeverReadCountsFromTheStart() {
        assertLoe(1797415200, "unreachable", loe(null, at(59), SourceErrorKind.UNREACHABLE).second)
        assertLoe(1797415200, "none", loe().second)
    }

    @Test
    fun anInternalErrorIsNotOk() = assertLoe(1797412800, "internal", loe(at(20), at(58), SourceErrorKind.INTERNAL).second)

    @Test
    fun anErrorAtTheTimeOfTheLastSuccessIsNotOk() = assertLoe(1797415080, "internal", loe(at(58), at(58), SourceErrorKind.INTERNAL).second)

    @Test
    fun anErrorWithoutAKindIsOk() = assertLoe(1797412800, "ok", loe(at(20), at(58), null).second)
}
