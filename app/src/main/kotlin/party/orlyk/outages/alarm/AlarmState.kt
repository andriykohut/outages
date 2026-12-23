package party.orlyk.outages.alarm

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import party.orlyk.outages.core.model.Kyiv
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * What the alarms have already announced. [headsUps] are the heads-ups that have been posted or passed over and whose
 * outage has not started, and [powerBacksHandledUntil] is the instant up to which the power-back alerts that
 * came due have been; each is null until the first plan. [lastSummaryDate] is the date, in the device zone, of the last
 * morning summary that was posted or passed over, and is null until one was.
 */
data class HandledAlarms(
    val headsUps: Set<HeadsUpKey>?,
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
    /** What has been handled by [now]. What was recorded while the device's clock was ahead counts as not handled. */
    suspend fun read(now: Instant): HandledAlarms {
        val preferences = dataStore.data.first()
        return HandledAlarms(
            headsUps = preferences[HeadsUps]?.let { entries -> entries.standing(now).mapTo(mutableSetOf()) { it.key } },
            lastSummaryDate = preferences[LastSummaryDate]?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            powerBacksHandledUntil = preferences.powerBacksHandledUntil(now),
        )
    }

    /**
     * Records at [now] that [due] are handled, and returns those of them that were not handled before. Of two callers at
     * about the same time only one gets a heads-up that both find due, so only one of them posts it.
     */
    suspend fun claimHeadsUps(
        due: List<HeadsUp>,
        now: Instant,
    ): List<HeadsUp> {
        var claimed = emptyList<HeadsUp>()
        dataStore.edit { preferences ->
            val standing = preferences[HeadsUps].orEmpty().standing(now)
            val handled = standing.mapTo(mutableSetOf()) { it.key }
            claimed = due.filter { it.key !in handled }
            preferences[HeadsUps] = (standing + claimed.map { HandledHeadsUp(it.key, now) }).mapTo(mutableSetOf()) { it.encoded() }
        }
        return claimed
    }

    /** Forgets that [keys] were handled, so that a heads-up for the same start is due again if its outage comes back. */
    suspend fun forgetHeadsUps(keys: Set<HeadsUpKey>) {
        dataStore.edit { preferences ->
            preferences[HeadsUps] = preferences[HeadsUps].orEmpty().filterTo(mutableSetOf()) { HandledHeadsUp.decode(it)?.key !in keys }
        }
    }

    /**
     * Records that the power-back alerts due up to [until] are handled and returns what was recorded before, or null if
     * nothing was. Two callers at about the same time never get the same answer for a moving record, so only one of them
     * posts an alert that both would find due; the record does not move back for the one that is behind. A record from a
     * clock that was ahead is replaced, and counts as none.
     */
    suspend fun advancePowerBacks(until: Instant): Instant? {
        var before: Instant? = null
        dataStore.edit { preferences ->
            before = preferences.powerBacksHandledUntil(until)
            preferences[PowerBacksHandledUntil] = maxOf(before ?: until, until).toEpochMilliseconds()
        }
        return before
    }

    /** Records at [now] that the user put away the countdown of [dismissed], and forgets the ones whose outage is over. */
    suspend fun dismissCountdown(
        dismissed: DismissedCountdown,
        now: Instant,
    ) {
        dataStore.edit { preferences ->
            preferences[DismissedCountdowns] =
                (preferences.dismissedCountdowns().filterNot { it.isOver(now) } + dismissed).mapTo(mutableSetOf()) { it.encoded() }
        }
    }

    /**
     * Replaces the countdowns that the user put away and whose outage is not over by [now] with what [update] makes of
     * them, and returns the result. One that is put away at the same time is either given to [update] or recorded after it.
     */
    suspend fun updateDismissedCountdowns(
        now: Instant,
        update: (Set<DismissedCountdown>) -> Set<DismissedCountdown>,
    ): Set<DismissedCountdown> {
        var updated = emptySet<DismissedCountdown>()
        dataStore.edit { preferences ->
            updated = update(preferences.dismissedCountdowns().filterNotTo(mutableSetOf()) { it.isOver(now) })
            preferences[DismissedCountdowns] = updated.mapTo(mutableSetOf()) { it.encoded() }
        }
        return updated
    }

    private fun DismissedCountdown.isOver(now: Instant) = end.toInstant(Kyiv.zone) <= now

    private fun DismissedCountdown.encoded() = "$placeId $start $end"

    /** What [encoded] wrote; an entry that it did not write is left out. */
    private fun Preferences.dismissedCountdowns(): List<DismissedCountdown> =
        this[DismissedCountdowns].orEmpty().mapNotNull { text ->
            runCatching {
                val (placeId, start, end) = text.split(' ')
                DismissedCountdown(placeId.toLong(), LocalDateTime.parse(start), LocalDateTime.parse(end))
            }.getOrNull()
        }

    private fun Preferences.powerBacksHandledUntil(now: Instant): Instant? =
        this[PowerBacksHandledUntil]?.let(Instant::fromEpochMilliseconds)?.takeIf { it <= now + ConcurrentCallers }

    /** The entries that count at [now]: not recorded by a clock that was ahead, and about an outage that has not started. */
    private fun Set<String>.standing(now: Instant): List<HandledHeadsUp> =
        mapNotNull(HandledHeadsUp::decode)
            .filter { it.at <= now + ConcurrentCallers && it.key.start.toInstant(Kyiv.zone) > now }

    /** The heads-up [key], handled at the instant [at] by the device's clock. */
    private class HandledHeadsUp(
        val key: HeadsUpKey,
        val at: Instant,
    ) {
        fun encoded(): String = "${key.placeId} ${key.start} ${at.toEpochMilliseconds()}"

        companion object {
            /** The entry that [encoded] wrote as [text], or null when [text] is not one. */
            fun decode(text: String): HandledHeadsUp? =
                runCatching {
                    val (placeId, start, at) = text.split(' ')
                    HandledHeadsUp(HeadsUpKey(placeId.toLong(), LocalDateTime.parse(start)), Instant.fromEpochMilliseconds(at.toLong()))
                }.getOrNull()
        }
    }

    /** Records that the summary of [date] is handled. */
    suspend fun recordSummary(date: LocalDate) {
        dataStore.edit { it[LastSummaryDate] = date.toString() }
    }

    private companion object {
        /** How far apart the clock readings of two callers at about the same time can be. */
        val ConcurrentCallers = 1.minutes
        val HeadsUps = stringSetPreferencesKey("headsUps")
        val DismissedCountdowns = stringSetPreferencesKey("dismissedCountdowns")
        val LastSummaryDate = stringPreferencesKey("lastSummaryDate")
        val PowerBacksHandledUntil = longPreferencesKey("powerBacksHandledUntil")
    }
}
