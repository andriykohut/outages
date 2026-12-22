package party.orlyk.outages.alarm

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import party.orlyk.outages.di.preferencesDataStore
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class AlarmStateTest {
    private val now = Instant.parse("2026-12-16T20:00:00Z")

    @get:Rule
    val tmp = TemporaryFolder()

    private fun state() = AlarmState(PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("t.preferences_pb") }))

    @Test
    fun nothingIsHandledToStartWith() =
        runTest {
            assertEquals(
                HandledAlarms(headsUpsHandledUntil = null, lastSummaryDate = null, powerBacksHandledUntil = null),
                state().read(now),
            )
        }

    @Test
    fun handledHeadsUpsDoNotMoveBackForACallerThatIsBehind() =
        runTest {
            val state = state()

            assertNull(state.advanceHeadsUps(Instant.parse("2026-12-16T14:00:08Z")))
            assertEquals(Instant.parse("2026-12-16T14:00:08Z"), state.advanceHeadsUps(Instant.parse("2026-12-16T14:00:00Z")))
            assertEquals(Instant.parse("2026-12-16T14:00:08Z"), state.read(now).headsUpsHandledUntil)
        }

    @Test
    fun aRecordFromAClockThatWasAheadCountsAsNone() =
        runTest {
            val state = state()
            state.advanceHeadsUps(now + 7.days)

            assertNull(state.read(now).headsUpsHandledUntil)
            assertNull(state.advanceHeadsUps(now))
            assertEquals(now, state.read(now).headsUpsHandledUntil)
        }

    /** A heads-up that is posted before it is due is handled up to its due instant, which is still ahead of the clock. */
    @Test
    fun onlyHeadsUpsAreHandledAheadOfTheClock() =
        runTest {
            val state = state()
            state.advanceHeadsUps(now + 65.minutes)
            state.advancePowerBacks(now + 65.minutes)

            assertEquals(now + 65.minutes, state.read(now).headsUpsHandledUntil)
            assertNull(state.read(now).powerBacksHandledUntil)
        }

    @Test
    fun powerBacksAreHandledApartFromHeadsUps() =
        runTest {
            val state = state()
            state.advanceHeadsUps(Instant.parse("2026-12-16T19:00:00Z"))

            assertNull(state.advancePowerBacks(Instant.parse("2026-12-16T18:00:00Z")))
            assertEquals(Instant.parse("2026-12-16T18:00:00Z"), state.advancePowerBacks(Instant.parse("2026-12-16T18:30:00Z")))
            assertEquals(Instant.parse("2026-12-16T18:30:00Z"), state.read(now).powerBacksHandledUntil)
            assertEquals(Instant.parse("2026-12-16T19:00:00Z"), state.read(now).headsUpsHandledUntil)
        }

    @Test
    fun summaryDateRoundTrips() =
        runTest {
            val state = state()

            state.recordSummary(LocalDate(2026, 12, 16))

            assertEquals(LocalDate(2026, 12, 16), state.read(now).lastSummaryDate)
        }

    @Test
    fun malformedSummaryDateReadsAsNull() =
        runTest {
            val dataStore = PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("bad.preferences_pb") })
            dataStore.edit { it[stringPreferencesKey("lastSummaryDate")] = "not-a-date" }

            assertNull(AlarmState(dataStore).read(now).lastSummaryDate)
        }

    @Test
    fun corruptedFileReadsAsEmpty() =
        runTest {
            val file = tmp.newFile("corrupt.preferences_pb")
            file.writeBytes(byteArrayOf(0xFF.toByte(), 0x00, 0x7F, 0x42))
            val state = AlarmState(preferencesDataStore { file })

            assertEquals(HandledAlarms(headsUpsHandledUntil = null, lastSummaryDate = null, powerBacksHandledUntil = null), state.read(now))
        }
}
