package party.orlyk.outages.core.api

import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import party.orlyk.outages.core.model.TimeRange
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.time.Instant

class ApiModelsTest {
    @Test
    fun instantsSerializeAsIsoStrings() {
        val health = SourceHealth("loe", Instant.parse("2026-12-16T12:05:00Z"), null, null)

        val json = ApiJson.json.encodeToString(health)

        assertEquals("""{"id":"loe","lastSuccess":"2026-12-16T12:05:00Z","lastError":null,"lastErrorAt":null,"lastErrorKind":null}""", json)
        assertEquals(health, ApiJson.json.decodeFromString<SourceHealth>(json))
    }

    @Test
    fun errorKindsSerializeInLowerCase() {
        val names =
            mapOf(
                SourceErrorKind.UNREACHABLE to "unreachable",
                SourceErrorKind.FORMAT to "format",
                SourceErrorKind.INTERNAL to "internal",
            )
        for ((kind, name) in names) {
            val json = ApiJson.json.encodeToString(SourceHealth("loe", null, null, null, kind))

            assertContains(json, "\"lastErrorKind\":\"$name\"")
            assertEquals(kind, ApiJson.json.decodeFromString<SourceHealth>(json).lastErrorKind)
        }
    }

    @Test
    fun historySerializes() {
        val history =
            HistoryResponse(
                sourceId = "loe",
                group = "3.1",
                today = LocalDate(2026, 12, 29),
                days =
                    listOf(
                        HistoryDay(LocalDate(2026, 12, 28), listOf(TimeRange(360, 570))),
                        HistoryDay(LocalDate(2026, 12, 29), ranges = null, emergency = true),
                    ),
                versions = emptyList(),
            )

        val json = ApiJson.json.encodeToString(history)

        assertEquals(
            """{"sourceId":"loe","group":"3.1","today":"2026-12-29","days":[""" +
                """{"date":"2026-12-28","ranges":[{"start":360,"end":570}],"emergency":false},""" +
                """{"date":"2026-12-29","ranges":null,"emergency":true}],"versions":[]}""",
            json,
        )
        assertEquals(history, ApiJson.json.decodeFromString<HistoryResponse>(json))
    }
}
