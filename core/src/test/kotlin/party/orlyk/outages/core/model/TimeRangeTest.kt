package party.orlyk.outages.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TimeRangeTest {
    @Test
    fun formatsHalfHours() = assertEquals("06:00–09:30", TimeRange(360, 570).format())

    @Test
    fun formatsMidnightEnd() = assertEquals("21:30–24:00", TimeRange(1290, 1440).format())

    @Test
    fun formatsList() =
        assertEquals(
            "06:00–09:30, 16:30–20:00",
            listOf(TimeRange(360, 570), TimeRange(990, 1200)).formatRanges(),
        )

    @Test
    fun formatsEmpty() = assertEquals("без відключень", emptyList<TimeRange>().formatRanges())

    @Test
    fun rejectsBadRanges() {
        assertFailsWith<IllegalArgumentException> { TimeRange(600, 600) }
        assertFailsWith<IllegalArgumentException> { TimeRange(-30, 60) }
        assertFailsWith<IllegalArgumentException> { TimeRange(0, 1470) }
    }
}
