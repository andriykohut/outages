package party.orlyk.outages.core.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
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
    fun hashWithoutEmergencyIsTheOneAlreadyStored() {
        assertEquals(
            "19f2381debbd687ac782b0ad0a05679f3be2b17e5f15b0a068ce046c64ed388d",
            version(mapOf("3.1" to listOf(evening))).contentHash,
        )
    }

    @Test
    fun emergencyIsPartOfTheContent() {
        val emergency = version(emptyMap()).copy(emergency = linkedSetOf("3.1", "1.1"))

        assertNotEquals(version(mapOf("3.1" to emptyList(), "1.1" to emptyList())).contentHash, emergency.contentHash)
        assertNotEquals(version(emptyMap()).contentHash, emergency.contentHash)
        assertEquals(emergency.copy(emergency = linkedSetOf("1.1", "3.1")).contentHash, emergency.contentHash)
    }

    @Test
    fun noticeIsPartOfTheContent() {
        val hours = version(mapOf("3.1" to listOf(evening)))
        val notice = hours.copy(emergencyNoticeAt = LocalDateTime(2026, 12, 17, 9, 32, 30))

        assertNotEquals(hours.contentHash, notice.contentHash)
        assertNotEquals(notice.copy(emergencyNoticeAt = LocalDateTime(2026, 12, 17, 12, 0)).contentHash, notice.contentHash)
    }

    @Test
    fun possibleHoursArePartOfTheContent() {
        val hours = version(mapOf("3.1" to listOf(evening), "1.1" to emptyList()))
        val none = hours.copy(possible = mapOf("3.1" to emptyList(), "1.1" to emptyList()))
        val some = hours.copy(possible = mapOf("3.1" to listOf(morning), "1.1" to emptyList()))

        assertEquals(3, setOf(hours.contentHash, none.contentHash, some.contentHash).size)
        assertEquals(some.contentHash, some.copy(possible = mapOf("1.1" to emptyList(), "3.1" to listOf(morning))).contentHash)
        assertNotEquals(some.contentHash, some.copy(possible = mapOf("3.1" to emptyList(), "1.1" to listOf(morning))).contentHash)
    }

    @Test
    fun aGroupCannotHaveHoursAndEmergency() {
        assertFailsWith<IllegalArgumentException> { version(mapOf("3.1" to listOf(morning))).copy(emergency = setOf("3.1")) }
    }

    @Test
    fun jsonWithoutEmergencyDecodes() {
        val json = """{"sourceId":"loe","date":"2026-12-17","publishedAt":"2026-12-16T18:00","groups":{}}"""

        assertEquals(emptySet(), Json.decodeFromString<ScheduleVersion>(json).emergency)
    }

    @Test
    fun jsonWithoutNoticeDecodes() {
        val json = """{"sourceId":"loe","date":"2026-12-17","publishedAt":"2026-12-16T18:00","groups":{},"emergency":[]}"""

        assertNull(Json.decodeFromString<ScheduleVersion>(json).emergencyNoticeAt)
    }

    @Test
    fun jsonWithoutPossibleHoursDecodes() {
        val json = """{"sourceId":"loe","date":"2026-12-17","publishedAt":"2026-12-16T18:00","groups":{}}"""

        assertNull(Json.decodeFromString<ScheduleVersion>(json).possible)
    }

    @Test
    fun roundTripsThroughJson() {
        val original =
            version(mapOf("3.1" to listOf(morning, evening), "1.2" to emptyList()))
                .copy(
                    emergencyNoticeAt = LocalDateTime(2026, 12, 17, 9, 32, 30),
                    possible = mapOf("3.1" to emptyList(), "1.2" to listOf(morning)),
                )

        val json = Json.encodeToString(original)

        assertEquals(original, Json.decodeFromString<ScheduleVersion>(json))
        assertFalse("contentHash" in Json.parseToJsonElement(json).jsonObject)
    }
}
