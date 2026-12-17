package party.orlyk.outages.core.api

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.TimeRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
        val original = payload(previous = null).copy(type = PushType.TOMORROW_PUBLISHED)

        assertEquals(original, PushPayload.fromData(original.toData()))
    }

    @Test
    fun sixRangesStayUnderFcmDataLimit() {
        val six = (0 until 6).map { TimeRange(it * 240, it * 240 + 120) }

        val data = payload(ranges = six, previous = six).toData()

        val bytes = data.entries.sumOf { it.key.toByteArray().size + it.value.toByteArray().size }
        assertTrue(bytes < 4096, "payload was $bytes bytes")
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
