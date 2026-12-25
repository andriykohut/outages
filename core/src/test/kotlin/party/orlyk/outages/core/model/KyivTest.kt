package party.orlyk.outages.core.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock
import kotlin.time.Instant

class KyivTest {
    private fun fixedClock(instant: String) =
        object : Clock {
            override fun now(): Instant = Instant.parse(instant)
        }

    @Test
    fun todayUsesKyivNotUtc() = assertEquals(LocalDate(2026, 12, 17), Kyiv.today(fixedClock("2026-12-16T22:30:00Z")))

    @Test
    fun todayBeforeKyivMidnight() = assertEquals(LocalDate(2026, 12, 16), Kyiv.today(fixedClock("2026-12-16T21:59:00Z")))

    @Test
    fun aTimeThatAClockChangeSkipsOrRepeats() {
        assertEquals(Instant.parse("2027-03-28T01:30:00Z"), LocalDateTime(2027, 3, 28, 3, 30).toKyivInstant())
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), LocalDateTime(2026, 10, 25, 3, 30).toKyivInstant())
    }

    @Test
    fun resolveZoneSkipsUnknownIds() =
        assertEquals(TimeZoneContext.System.get("Europe/Kyiv"), resolveZone(listOf("Not/AZone", "Europe/Kyiv")))

    @Test
    fun resolveZonePrefersTheFirstKnownId() = assertEquals(TimeZone.UTC, resolveZone(listOf("UTC", "Europe/Kyiv")))

    @Test
    fun resolveZoneRejectsWhenNoIdIsKnown() {
        assertFailsWith<IllegalArgumentException> { resolveZone(listOf("Not/AZone", "Also/NotAZone")) }
    }
}
