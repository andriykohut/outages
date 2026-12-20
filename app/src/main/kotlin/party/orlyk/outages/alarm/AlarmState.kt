package party.orlyk.outages.alarm

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/**
 * What the alarms have already announced. [headsUpsHandledUntil] is the instant up to which the heads-ups that came
 * due have been posted or passed over, and [powerBacksHandledUntil] the same for the power-back alerts; each is null
 * until the first plan. [lastSummaryDate] is the date, in the device zone, of the last morning summary that was posted
 * or passed over, and is null until one was.
 */
data class HandledAlarms(
    val headsUpsHandledUntil: Instant?,
    val lastSummaryDate: LocalDate?,
    val powerBacksHandledUntil: Instant?,
)

/**
 * The record of [HandledAlarms], kept in a preferences DataStore. A plan reads it, so that an alarm that is delivered
 * late is still known to be due and one that was delivered is not due again; a receiver writes it before it posts, so
 * a post that fails is not tried again.
 */
@Inject
@SingleIn(AppScope::class)
class AlarmState(
    @Named("alarmState") private val dataStore: DataStore<Preferences>,
) {
    /** What has been handled so far. */
    suspend fun read(): HandledAlarms {
        val preferences = dataStore.data.first()
        return HandledAlarms(
            headsUpsHandledUntil = preferences[HeadsUpsHandledUntil]?.let(Instant::fromEpochMilliseconds),
            lastSummaryDate = preferences[LastSummaryDate]?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            powerBacksHandledUntil = preferences[PowerBacksHandledUntil]?.let(Instant::fromEpochMilliseconds),
        )
    }

    /**
     * Records that the heads-ups due up to [until] are handled and returns what was recorded before, or null if nothing
     * was. It never moves the record back, and two callers never get the same answer for a moving record, so only one
     * of them posts a heads-up that both would find due.
     */
    suspend fun advanceHeadsUps(until: Instant): Instant? = advance(HeadsUpsHandledUntil, until)

    /** Records that the power-back alerts due up to [until] are handled, as [advanceHeadsUps] does for heads-ups. */
    suspend fun advancePowerBacks(until: Instant): Instant? = advance(PowerBacksHandledUntil, until)

    private suspend fun advance(
        key: Preferences.Key<Long>,
        until: Instant,
    ): Instant? {
        var before: Long? = null
        dataStore.edit { preferences ->
            before = preferences[key]
            preferences[key] = maxOf(before ?: Long.MIN_VALUE, until.toEpochMilliseconds())
        }
        return before?.let(Instant::fromEpochMilliseconds)
    }

    /** Records that the summary of [date] is handled. */
    suspend fun recordSummary(date: LocalDate) {
        dataStore.edit { it[LastSummaryDate] = date.toString() }
    }

    private companion object {
        val HeadsUpsHandledUntil = longPreferencesKey("headsUpsHandledUntil")
        val LastSummaryDate = stringPreferencesKey("lastSummaryDate")
        val PowerBacksHandledUntil = longPreferencesKey("powerBacksHandledUntil")
    }
}
