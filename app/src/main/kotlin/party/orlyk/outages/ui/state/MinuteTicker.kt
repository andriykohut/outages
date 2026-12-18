package party.orlyk.outages.ui.state

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import kotlin.time.Clock
import kotlin.time.Instant

private const val MillisPerMinute = 60_000L

/**
 * How a screen's state flow is shared: it ticks and queries only while a collector is there, and for 5 seconds after
 * the last one leaves, so that a configuration change does not restart it.
 */
internal val WhileScreenVisible = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000)

/** The calendar date in Europe/Kyiv at this instant. */
internal fun Instant.kyivDate(): LocalDate = toLocalDateTime(Kyiv.zone).date

/**
 * Emits the time of [clock] now, then again at each following minute boundary, so that a screen stays correct to the
 * minute and moves to the next Kyiv day at midnight. Collecting it never ends; the collector cancels it.
 */
fun minuteTicks(clock: Clock): Flow<Instant> =
    flow {
        while (true) {
            val now = clock.now()
            emit(now)
            delay(MillisPerMinute - now.toEpochMilliseconds() % MillisPerMinute)
        }
    }

/**
 * Pairs the time of every [minuteTicks] tick with what [query] returns for the Kyiv date of that time, and emits again
 * when the query does. The query starts again when the Kyiv date changes.
 *
 * A tick that is handled before the query of its new date has answered, or after, is skipped: a time is only ever
 * paired with a result for its own date, so a screen never draws one day's clock against another day's schedule.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T> minuteTicksWithDay(
    clock: Clock,
    query: (LocalDate) -> Flow<T>,
): Flow<Pair<Instant, T>> {
    val ticks = minuteTicks(clock)
    val results =
        ticks
            .map { it.kyivDate() }
            .distinctUntilChanged()
            .flatMapLatest { date -> query(date).map { date to it } }
    return combine(ticks, results) { now, (date, result) -> if (now.kyivDate() == date) now to result else null }.filterNotNull()
}
