package party.orlyk.outages.status

import kotlinx.datetime.LocalDateTime
import org.junit.Test
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class PowerStatusTest {
    @Test
    fun onUntilNextOutage() {
        val status = powerStatus(Instant.parse("2026-12-16T12:05:00Z"), HOME_TODAY, tomorrow = null)

        assertEquals(PowerStatus.On(LocalDateTime(2026, 12, 16, 16, 30)), status)
    }

    @Test
    fun offUntilEnd() {
        val status = powerStatus(Instant.parse("2026-12-16T16:20:00Z"), HOME_TODAY, tomorrow = null)

        assertEquals(PowerStatus.Off(LocalDateTime(2026, 12, 16, 20, 0)), status)
    }

    @Test
    fun startInclusiveEndExclusive() {
        val atStart = powerStatus(Instant.parse("2026-12-16T14:30:00Z"), HOME_TODAY, tomorrow = null)
        val atEnd = powerStatus(Instant.parse("2026-12-16T18:00:00Z"), HOME_TODAY, tomorrow = null)

        assertEquals(PowerStatus.Off(LocalDateTime(2026, 12, 16, 20, 0)), atStart)
        assertEquals(PowerStatus.On(until = null), atEnd)
    }

    @Test
    fun onUntilTomorrow() {
        val status = powerStatus(Instant.parse("2026-12-16T20:00:00Z"), HOME_TODAY, HOME_TOMORROW)

        assertEquals(PowerStatus.On(LocalDateTime(2026, 12, 17, 3, 30)), status)
    }

    @Test
    fun offAcrossMidnight() {
        val status = powerStatus(Instant.parse("2026-12-16T21:00:00Z"), listOf(TimeRange(1290, 1440)), listOf(TimeRange(0, 120)))

        assertEquals(PowerStatus.Off(LocalDateTime(2026, 12, 17, 2, 0)), status)
    }

    @Test
    fun unknownWithoutToday() {
        val status = powerStatus(Instant.parse("2026-12-16T12:05:00Z"), today = null, tomorrow = HOME_TOMORROW)

        assertEquals(PowerStatus.Unknown, status)
    }

    @Test
    fun emergencyTodaySaysNeitherOnNorOff() {
        val status = powerStatus(Instant.parse("2026-12-16T12:05:00Z"), today = null, HOME_TOMORROW, emergency = true)

        assertEquals(PowerStatus.Emergency, status)
    }

    @Test
    fun onlyOnAndOffAreKnown() {
        val until = LocalDateTime(2026, 12, 16, 20, 0)

        assertTrue(PowerStatus.On(until = null).isKnown)
        assertTrue(PowerStatus.Off(until).isKnown)
        assertFalse(PowerStatus.Unknown.isKnown)
        assertFalse(PowerStatus.Emergency.isKnown)
    }
}
