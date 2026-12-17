package party.orlyk.outages.core.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock
import kotlin.time.Instant

class KyivTest {
    private fun fixedClock(instant: String) = object : Clock {
        override fun now(): Instant = Instant.parse(instant)
    }

    @Test
    fun todayUsesKyivNotUtc() =
        assertEquals(LocalDate(2026, 12, 17), Kyiv.today(fixedClock("2026-12-16T22:30:00Z")))

    @Test
    fun todayBeforeKyivMidnight() =
        assertEquals(LocalDate(2026, 12, 16), Kyiv.today(fixedClock("2026-12-16T21:59:00Z")))

    @Test
    fun resolveZoneSkipsUnknownIds() =
        assertEquals(TimeZone.of("Europe/Kyiv"), resolveZone(listOf("Not/AZone", "Europe/Kyiv")))

    @Test
    fun resolveZonePrefersTheFirstKnownId() =
        assertEquals(TimeZone.UTC, resolveZone(listOf("UTC", "Europe/Kyiv")))

    @Test
    fun resolveZoneRejectsWhenNoIdIsKnown() {
        assertFailsWith<IllegalArgumentException> { resolveZone(listOf("Not/AZone", "Also/NotAZone")) }
    }
}
