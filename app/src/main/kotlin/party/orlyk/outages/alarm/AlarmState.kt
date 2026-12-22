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
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * What the alarms have already announced. [headsUpsHandledUntil] is the instant up to which the heads-ups that came
 * due have been posted or passed over, and [powerBacksHandledUntil] the same for the power-back alerts; each is null
 * until the first plan. A heads-up that is posted early is handled up to its due instant, so [headsUpsHandledUntil] can
 * be up to [AlarmPlanner.EarliestStage] ahead of the clock. [lastSummaryDate] is the date, in the device zone, of the
 * last morning summary that was posted or passed over, and is null until one was.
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
    /** What has been handled by [now]. An instant that was recorded while the device's clock was ahead reads as null. */
    suspend fun read(now: Instant): HandledAlarms {
        val preferences = dataStore.data.first()
        return HandledAlarms(
            headsUpsHandledUntil = preferences.handledUntil(HeadsUpsHandledUntil, now + AlarmPlanner.EarliestStage),
            lastSummaryDate = preferences[LastSummaryDate]?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            powerBacksHandledUntil = preferences.handledUntil(PowerBacksHandledUntil, now),
        )
    }

    /**
     * Records that the heads-ups due up to [until] are handled and returns what was recorded before, or null if nothing
     * was. Two callers at about the same time never get the same answer for a moving record, so only one of them posts
     * a heads-up that both would find due; the record does not move back for the one that is behind. A record from a
     * clock that was ahead is replaced, and counts as none.
     */
    suspend fun advanceHeadsUps(until: Instant): Instant? = advance(HeadsUpsHandledUntil, until, until + AlarmPlanner.EarliestStage)

    /** Records that the power-back alerts due up to [until] are handled, as [advanceHeadsUps] does for heads-ups. */
    suspend fun advancePowerBacks(until: Instant): Instant? = advance(PowerBacksHandledUntil, until, until)

    private suspend fun advance(
        key: Preferences.Key<Long>,
        until: Instant,
        latest: Instant,
    ): Instant? {
        var before: Instant? = null
        dataStore.edit { preferences ->
            before = preferences.handledUntil(key, latest)
            preferences[key] = maxOf(before ?: until, until).toEpochMilliseconds()
        }
        return before
    }

    /** The instant under [key], or null when there is none or it is after [latest], which only a wrong clock records. */
    private fun Preferences.handledUntil(
        key: Preferences.Key<Long>,
        latest: Instant,
    ): Instant? = this[key]?.let(Instant::fromEpochMilliseconds)?.takeIf { it <= latest + ConcurrentCallers }

    /** Records that the summary of [date] is handled. */
    suspend fun recordSummary(date: LocalDate) {
        dataStore.edit { it[LastSummaryDate] = date.toString() }
    }

    private companion object {
        /** How far apart the clock readings of two callers at about the same time can be. */
        val ConcurrentCallers = 1.minutes
        val HeadsUpsHandledUntil = longPreferencesKey("headsUpsHandledUntil")
        val LastSummaryDate = stringPreferencesKey("lastSummaryDate")
        val PowerBacksHandledUntil = longPreferencesKey("powerBacksHandledUntil")
    }
}
