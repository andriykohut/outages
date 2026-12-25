package party.orlyk.outages.alarm

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.toKyivInstant
import party.orlyk.outages.di.preferencesDataStore
import party.orlyk.outages.status.Outage
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class AlarmStateTest {
    private val now = Instant.parse("2026-12-16T20:00:00Z")

    @get:Rule
    val tmp = TemporaryFolder()

    private fun state() = AlarmState(PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("t.preferences_pb") }))

    /** The heads-up of the outage at the place [placeId] that starts at [start] on 17 December in Kyiv, due 30 minutes before. */
    private fun headsUp(
        placeId: Long,
        start: LocalTime = LocalTime(3, 30),
    ): HeadsUp {
        val outage = Outage(LocalDateTime(LocalDate(2026, 12, 17), start), LocalDateTime(2026, 12, 17, 23, 0))
        return HeadsUp(placeId, outage.start.toKyivInstant() - 30.minutes, outage)
    }

    private suspend fun AlarmState.handledHeadsUps(at: Instant = now) = read(at).headsUps

    @Test
    fun nothingIsHandledToStartWith() =
        runTest {
            assertEquals(HandledAlarms(headsUps = null, lastSummaryDate = null, powerBacksHandledUntil = null), state().read(now))
        }

    @Test
    fun aPlanThatFindsNothingDueIsRecordedToo() =
        runTest {
            val state = state()

            state.claimHeadsUps(emptyList(), now)

            assertEquals(emptySet(), state.handledHeadsUps())
        }

    @Test
    fun aHeadsUpIsClaimedOnce() =
        runTest {
            val state = state()
            val home = headsUp(placeId = 1)
            val work = headsUp(placeId = 2)
            val later = headsUp(placeId = 1, start = LocalTime(14, 0))

            assertEquals(listOf(home), state.claimHeadsUps(listOf(home), now))
            assertEquals(listOf(work, later), state.claimHeadsUps(listOf(home, work, later), now))
            assertEquals(emptyList(), state.claimHeadsUps(listOf(home, work, later), now))
            assertEquals(setOf(home.key, work.key, later.key), state.handledHeadsUps())
        }

    /** A longer lead or a later end does not make it another outage. */
    @Test
    fun aClaimedHeadsUpStaysClaimedWhenItsLeadOrEndChanges() =
        runTest {
            val state = state()
            val headsUp = headsUp(placeId = 1)
            state.claimHeadsUps(listOf(headsUp), now)

            val changed =
                headsUp.copy(
                    at = headsUp.at - 30.minutes,
                    outage = headsUp.outage.copy(end = LocalDateTime(2026, 12, 17, 23, 30)),
                )

            assertEquals(emptyList(), state.claimHeadsUps(listOf(changed), now))
        }

    @Test
    fun aRecordFromAClockThatWasAheadCountsAsNone() =
        runTest {
            val state = state()
            val headsUp = headsUp(placeId = 1)
            state.claimHeadsUps(listOf(headsUp), now + 2.hours)

            assertEquals(emptySet(), state.handledHeadsUps())
            assertEquals(listOf(headsUp), state.claimHeadsUps(listOf(headsUp), now))
            assertEquals(setOf(headsUp.key), state.handledHeadsUps())
        }

    @Test
    fun aHeadsUpIsForgottenWhenItsOutageStartsOrOnRequest() =
        runTest {
            val state = state()
            val first = headsUp(placeId = 1)
            val second = headsUp(placeId = 1, start = LocalTime(14, 0))
            state.claimHeadsUps(listOf(first, second), now)

            assertEquals(setOf(second.key), state.handledHeadsUps(at = Instant.parse("2026-12-17T01:30:00Z")))
            state.forgetHeadsUps(setOf(second.key))
            assertEquals(setOf(first.key), state.handledHeadsUps())
        }

    @Test
    fun aMalformedHeadsUpIsLeftOut() =
        runTest {
            val dataStore = PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("bad.preferences_pb") })
            dataStore.edit { it[stringSetPreferencesKey("headsUps")] = setOf("", "1 noon 5", "x 2026-12-17T03:30 5", "1 2026-12-17T03:30") }

            assertEquals(emptySet(), AlarmState(dataStore).handledHeadsUps())
        }

    @Test
    fun handledPowerBacksDoNotMoveBackForACallerThatIsBehind() =
        runTest {
            val state = state()

            assertNull(state.advancePowerBacks(Instant.parse("2026-12-16T14:00:08Z")))
            assertEquals(Instant.parse("2026-12-16T14:00:08Z"), state.advancePowerBacks(Instant.parse("2026-12-16T14:00:00Z")))
            assertEquals(Instant.parse("2026-12-16T14:00:08Z"), state.read(now).powerBacksHandledUntil)
        }

    @Test
    fun handledPowerBacksOfAClockThatWasAheadCountAsNone() =
        runTest {
            val state = state()
            state.advancePowerBacks(now + 65.minutes)

            assertNull(state.read(now).powerBacksHandledUntil)
            assertNull(state.advancePowerBacks(now))
            assertEquals(now, state.read(now).powerBacksHandledUntil)
        }

    private suspend fun AlarmState.dismissedCountdowns(at: Instant = now) = updateDismissedCountdowns(at) { it }

    private val hidden = DismissedCountdown(7, LocalDateTime(2026, 12, 16, 21, 30), LocalDateTime(2026, 12, 17, 2, 0))

    @Test
    fun aDismissedCountdownIsKeptUntilItsOutageEnds() =
        runTest {
            val state = state()

            state.dismissCountdown(hidden, now)

            assertEquals(setOf(hidden), state.dismissedCountdowns())
            assertEquals(setOf(hidden), state.dismissedCountdowns(Instant.parse("2026-12-16T23:59:59Z")))
            assertEquals(emptySet(), state.dismissedCountdowns(Instant.parse("2026-12-17T00:00:00Z")))
        }

    @Test
    fun dismissedCountdownsAddUpAndTheOnesThatAreOverGo() =
        runTest {
            val state = state()
            val other = hidden.copy(placeId = 8)
            val later = DismissedCountdown(7, LocalDateTime(2026, 12, 17, 14, 0), LocalDateTime(2026, 12, 17, 17, 30))
            state.dismissCountdown(hidden, now)
            state.dismissCountdown(other, now)
            assertEquals(setOf(hidden, other), state.dismissedCountdowns())

            state.dismissCountdown(later, Instant.parse("2026-12-17T12:00:00Z"))

            assertEquals(setOf(later), state.dismissedCountdowns())
        }

    @Test
    fun anUpdateOfTheDismissedCountdownsIsKept() =
        runTest {
            val state = state()
            state.dismissCountdown(hidden, now)

            assertEquals(
                setOf(hidden.copy(placeId = 8)),
                state.updateDismissedCountdowns(now) { old -> old.map { it.copy(placeId = 8) }.toSet() },
            )

            assertEquals(setOf(hidden.copy(placeId = 8)), state.dismissedCountdowns())
        }

    @Test
    fun aMalformedDismissalIsLeftOut() =
        runTest {
            val dataStore = PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("bad.preferences_pb") })
            dataStore.edit {
                it[
                    stringSetPreferencesKey(
                        "dismissedCountdowns",
                    ),
                ] = setOf("", "7 noon 2026-12-17T02:00", "7 2026-12-16T21:30")
            }

            assertEquals(emptySet(), AlarmState(dataStore).dismissedCountdowns())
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

            assertEquals(HandledAlarms(headsUps = null, lastSummaryDate = null, powerBacksHandledUntil = null), state.read(now))
        }
}
