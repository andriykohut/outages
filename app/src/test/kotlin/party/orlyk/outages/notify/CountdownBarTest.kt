package party.orlyk.outages.notify

import org.junit.Test
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.testing.HOME_TODAY
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CountdownBarTest {
    @Test
    fun partsAlternateOverTheWholeDay() {
        assertEquals(
            listOf(BarPart(360, false), BarPart(210, true), BarPart(420, false), BarPart(210, true), BarPart(240, false)),
            barParts(HOME_TODAY, nowMinute = 945),
        )
    }

    @Test
    fun outagesAtTheEdgesLeaveNoEmptyParts() {
        assertEquals(
            listOf(BarPart(120, true), BarPart(1260, false), BarPart(60, true)),
            barParts(listOf(TimeRange(0, 120), TimeRange(1380, 1440)), nowMinute = 60),
        )
        assertEquals(listOf(BarPart(1440, false)), barParts(emptyList(), nowMinute = 60))
    }

    @Test
    fun rangesThatTouchAreOnePart() {
        assertEquals(
            listOf(BarPart(60, false), BarPart(120, true), BarPart(1260, false)),
            barParts(listOf(TimeRange(60, 120), TimeRange(120, 180)), nowMinute = 0),
        )
    }

    /** Android draws a bar of more than 10 parts as one plain part. */
    @Test
    fun aDayWithTooManyOutagesKeepsTheCurrentOne() {
        val hours = listOf(2, 5, 8, 11, 14, 17)
        val ranges = hours.map { TimeRange(it * 60, it * 60 + 60) }

        for (current in hours) {
            val parts = barParts(ranges, nowMinute = current * 60 + 30)

            assertTrue(parts.size <= 10, "${parts.size} parts at $current:30")
            assertEquals(1440, parts.sumOf { it.minutes })
            val starts = parts.runningFold(0) { start, part -> start + part.minutes }
            assertTrue(BarPart(60, true) == parts[starts.indexOf(current * 60)], "no outage at $current:00 in $parts")
        }
    }
}
