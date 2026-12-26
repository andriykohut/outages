package party.orlyk.outages.core.source

import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.formatRanges
import kotlin.test.Test
import kotlin.test.assertEquals

class TimeRangesTest {
    @Test
    fun rangesWithoutOthers() {
        val ranges = listOf(TimeRange(8 * 60, 12 * 60), TimeRange(14 * 60, 16 * 60))
        val others = listOf(TimeRange(9 * 60, 10 * 60), TimeRange(14 * 60, 24 * 60))
        assertEquals("08:00–09:00, 10:00–12:00", ranges.without(others).formatRanges())
    }
}
