package party.orlyk.outages.status

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Test
import party.orlyk.outages.core.model.TimeRange
import kotlin.test.assertEquals

class OutagesTest {
    private val today = LocalDate(2026, 12, 16)

    @Test
    fun mergesTouchingRanges() {
        val outages = mergedOutages(today, listOf(TimeRange(360, 540), TimeRange(540, 600)), tomorrowRanges = emptyList())

        assertEquals(listOf(Outage(LocalDateTime(2026, 12, 16, 6, 0), LocalDateTime(2026, 12, 16, 10, 0))), outages)
    }

    @Test
    fun mergesAcrossMidnight() {
        val outages = mergedOutages(today, listOf(TimeRange(1290, 1440)), listOf(TimeRange(0, 120)))

        assertEquals(listOf(Outage(LocalDateTime(2026, 12, 16, 21, 30), LocalDateTime(2026, 12, 17, 2, 0))), outages)
    }

    @Test
    fun keepsGapAcrossMidnight() {
        val outages = mergedOutages(today, listOf(TimeRange(1290, 1440)), listOf(TimeRange(30, 120)))

        assertEquals(
            listOf(
                Outage(LocalDateTime(2026, 12, 16, 21, 30), LocalDateTime(2026, 12, 17, 0, 0)),
                Outage(LocalDateTime(2026, 12, 17, 0, 30), LocalDateTime(2026, 12, 17, 2, 0)),
            ),
            outages,
        )
    }

    @Test
    fun unknownTomorrowEndsAtMidnight() {
        val outages = mergedOutages(today, listOf(TimeRange(1290, 1440)), tomorrowRanges = null)

        assertEquals(listOf(Outage(LocalDateTime(2026, 12, 16, 21, 30), LocalDateTime(2026, 12, 17, 0, 0))), outages)
    }
}
