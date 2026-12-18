package party.orlyk.outages.data

import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import party.orlyk.outages.testing.HOME_TODAY
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class ChangeDispatcherTest {
    private val changes: List<AppliedChange> =
        listOf(
            AppliedChange.FirstPublished(
                GroupSchedule("loe", "3.1", LocalDate(2026, 12, 16), LocalDateTime(2026, 12, 16, 8, 0), HOME_TODAY),
                previousDayKnown = false,
            ),
        )

    @Test
    fun callsEveryListenerEvenIfOneThrows() =
        runTest {
            val received = mutableListOf<List<AppliedChange>>()
            val throwing = ChangeListener { error("listener failed") }
            val recording = ChangeListener { received += it }

            ChangeDispatcher(setOf(throwing, recording)).dispatch(changes)

            assertEquals(listOf(changes), received)
        }

    @Test
    fun dispatchWithoutChangesStillCallsListeners() =
        runTest {
            val received = mutableListOf<List<AppliedChange>>()

            ChangeDispatcher(setOf(ChangeListener { received += it })).dispatch()

            assertEquals(listOf(emptyList<AppliedChange>()), received)
        }
}
