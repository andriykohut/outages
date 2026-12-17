package party.orlyk.outages.core.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ScheduleVersionTest {
    private val morning = TimeRange(360, 570)
    private val evening = TimeRange(990, 1200)

    private fun version(
        groups: Map<String, List<TimeRange>>,
        publishedAt: LocalDateTime = LocalDateTime(2026, 12, 16, 18, 0),
    ) = ScheduleVersion("loe", LocalDate(2026, 12, 17), publishedAt, groups)

    @Test
    fun hashIgnoresPublishedAtAndMapOrder() {
        val first = version(linkedMapOf("3.1" to listOf(morning, evening), "1.1" to listOf(morning)))
        val second =
            version(
                linkedMapOf("1.1" to listOf(morning), "3.1" to listOf(morning, evening)),
                publishedAt = LocalDateTime(2026, 12, 17, 7, 45),
            )

        assertEquals(first.contentHash, second.contentHash)
    }

    @Test
    fun hashChangesWithRanges() {
        val before = version(mapOf("3.1" to listOf(morning, evening)))
        val after = version(mapOf("3.1" to listOf(morning, TimeRange(1020, 1230))))

        assertNotEquals(before.contentHash, after.contentHash)
    }

    @Test
    fun hashChangesWithGroupAssignment() {
        val first = version(mapOf("3.1" to listOf(morning), "3.2" to listOf(evening)))
        val swapped = version(mapOf("3.1" to listOf(evening), "3.2" to listOf(morning)))

        assertNotEquals(first.contentHash, swapped.contentHash)
    }

    @Test
    fun hashChangesWithSourceAndDate() {
        val groups = mapOf("3.1" to listOf(morning))
        val base = version(groups)

        assertNotEquals(base.contentHash, base.copy(sourceId = "other").contentHash)
        assertNotEquals(base.contentHash, base.copy(date = LocalDate(2026, 12, 18)).contentHash)
    }

    @Test
    fun hashIsLowercaseSha256Hex() {
        assertTrue(Regex("[0-9a-f]{64}").matches(version(emptyMap()).contentHash))
    }

    @Test
    fun roundTripsThroughJson() {
        val original = version(mapOf("3.1" to listOf(morning, evening), "1.2" to emptyList()))

        val json = Json.encodeToString(original)

        assertEquals(original, Json.decodeFromString<ScheduleVersion>(json))
        assertFalse("contentHash" in Json.parseToJsonElement(json).jsonObject)
    }
}
