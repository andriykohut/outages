package party.orlyk.outages.core.api

import kotlinx.serialization.encodeToString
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
}
