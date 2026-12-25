package party.orlyk.outages.notify

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import org.junit.Test
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.data.Settings
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class QuietHoursTest {
    private val defaults = Settings()

    private fun at(
        hour: Int,
        minute: Int,
        zone: TimeZone = Kyiv.zone,
    ): Instant = LocalDateTime(2026, 12, 16, hour, minute).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE)

    @Test
    fun wrapsMidnight() {
        assertTrue(isQuiet(at(23, 30), defaults, Kyiv.zone))
        assertTrue(isQuiet(at(0, 0), defaults, Kyiv.zone))
        assertTrue(isQuiet(at(6, 59), defaults, Kyiv.zone))
        assertFalse(isQuiet(at(7, 0), defaults, Kyiv.zone))
        assertFalse(isQuiet(at(22, 59), defaults, Kyiv.zone))
        assertTrue(isQuiet(at(23, 0), defaults, Kyiv.zone))
    }

    @Test
    fun disabledNeverQuiet() {
        assertFalse(isQuiet(at(23, 30), defaults.copy(quietHoursEnabled = false), Kyiv.zone))
    }

    @Test
    fun equalBoundsNeverQuiet() {
        val settings = defaults.copy(quietStart = LocalTime(8, 0), quietEnd = LocalTime(8, 0))

        assertFalse(isQuiet(at(8, 0), settings, Kyiv.zone))
        assertFalse(isQuiet(at(3, 0), settings, Kyiv.zone))
    }

    @Test
    fun nonWrappingWindow() {
        val settings = defaults.copy(quietStart = LocalTime(13, 0), quietEnd = LocalTime(15, 0))

        assertTrue(isQuiet(at(14, 0), settings, Kyiv.zone))
        assertTrue(isQuiet(at(13, 0), settings, Kyiv.zone))
        assertFalse(isQuiet(at(15, 0), settings, Kyiv.zone))
        assertFalse(isQuiet(at(12, 59), settings, Kyiv.zone))
    }

    @Test
    fun followsTheGivenZone() {
        val evening = Instant.parse("2026-12-16T15:00:00Z")

        assertFalse(isQuiet(evening, defaults, Kyiv.zone))
        assertTrue(isQuiet(evening, defaults, TimeZoneContext.System.get("Asia/Tokyo")))
    }
}
