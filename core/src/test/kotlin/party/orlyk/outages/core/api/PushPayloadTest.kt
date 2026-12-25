package party.orlyk.outages.core.api

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.TimeRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PushPayloadTest {
    private fun payload(
        ranges: List<TimeRange> = listOf(TimeRange(360, 570), TimeRange(990, 1200)),
        previous: List<TimeRange>? = listOf(TimeRange(360, 570)),
    ) = PushPayload(
        type = PushType.SCHEDULE_CHANGED,
        sourceId = "loe",
        group = "3.1",
        date = LocalDate(2026, 12, 16),
        publishedAt = LocalDateTime(2026, 12, 15, 21, 32),
        ranges = ranges,
        previous = previous,
    )

    @Test
    fun payloadRoundTrips() {
        val original = payload()

        val data = original.toData()

        assertEquals(setOf("payload"), data.keys)
        assertEquals(original, PushPayload.fromData(data))
    }

    @Test
    fun payloadWithoutPreviousRoundTrips() {
        val original = payload(previous = null).copy(type = PushType.PUBLISHED)

        assertEquals(original, PushPayload.fromData(original.toData()))
    }

    @Test
    fun emergencyRoundTrips() {
        val original = payload(ranges = emptyList()).copy(emergency = true)

        assertEquals(original, PushPayload.fromData(original.toData()))
    }

    @Test
    fun payloadWithoutEmergencyDecodes() {
        val json =
            """{"type":"PUBLISHED","sourceId":"loe","group":"3.1","date":"2026-12-16",""" +
                """"publishedAt":"2026-12-15T21:32","ranges":[],"previous":null}"""

        assertFalse(PushPayload.fromData(mapOf("payload" to json)).emergency)
    }

    @Test
    fun noticeRoundTrips() {
        val original = payload().copy(emergencyNoticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30))

        assertEquals(original, PushPayload.fromData(original.toData()))
    }

    @Test
    fun payloadWithoutNoticeDecodes() {
        val json =
            """{"type":"PUBLISHED","sourceId":"loe","group":"3.1","date":"2026-12-16",""" +
                """"publishedAt":"2026-12-15T21:32","ranges":[],"previous":null,"emergency":false}"""

        assertNull(PushPayload.fromData(mapOf("payload" to json)).emergencyNoticeAt)
    }

    @Test
    fun possibleHoursRoundTrip() {
        val original = payload().copy(possible = listOf(TimeRange(600, 720)))

        assertEquals(original, PushPayload.fromData(original.toData()))
    }

    @Test
    fun payloadWithoutPossibleHoursDecodes() {
        val json =
            """{"type":"PUBLISHED","sourceId":"loe","group":"3.1","date":"2026-12-16",""" +
                """"publishedAt":"2026-12-15T21:32","ranges":[],"previous":null}"""

        assertNull(PushPayload.fromData(mapOf("payload" to json)).possible)
    }

    @Test
    fun emergencyWithRangesIsRejected() {
        assertFailsWith<IllegalArgumentException> { payload().copy(emergency = true) }
    }

    @Test
    fun worstCaseStaysWithinFcmTopicDataLimit() {
        // The most a day can hold at a granularity of 30 minutes: 30-minute outages separated by 30-minute gaps, in each of
        // which an outage is possible.
        val worstCase = (0 until 24).map { TimeRange(it * 60, it * 60 + 30) }

        val data =
            payload(ranges = worstCase, previous = worstCase)
                .copy(
                    publishedAt = LocalDateTime(2026, 12, 16, 9, 32, 30, 1_000_000),
                    emergencyNoticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30),
                    possible = worstCase.map { TimeRange(it.end, it.end + 30) },
                ).toData()

        val bytes = data.entries.sumOf { it.key.toByteArray().size + it.value.toByteArray().size }
        assertTrue(bytes <= 2048, "payload was $bytes bytes")
    }

    @Test
    fun missingPayloadKeyIsRejected() {
        assertFailsWith<IllegalArgumentException> { PushPayload.fromData(mapOf("other" to "{}")) }
    }

    @Test
    fun malformedPayloadIsRejected() {
        assertFailsWith<IllegalArgumentException> { PushPayload.fromData(mapOf("payload" to "not json")) }
    }

    @Test
    fun topicName() = assertEquals("loe-3.1", topicFor("loe", "3.1"))
}
