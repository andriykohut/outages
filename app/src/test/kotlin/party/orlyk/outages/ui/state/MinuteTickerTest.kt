@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.ui.state

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import party.orlyk.outages.testing.SchedulerClock
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class MinuteTickerTest {
    @Test
    fun emitsNowThenMinuteBoundaries() =
        runTest {
            val clock = SchedulerClock(testScheduler, Instant.parse("2026-12-16T12:05:30Z"))
            val ticks = mutableListOf<Instant>()
            backgroundScope.launch { minuteTicks(clock).toList(ticks) }

            runCurrent()
            advanceTimeBy(90.seconds)
            runCurrent()

            val expected = listOf("2026-12-16T12:05:30Z", "2026-12-16T12:06:00Z", "2026-12-16T12:07:00Z").map(Instant::parse)
            assertEquals(expected, ticks)
        }
}
