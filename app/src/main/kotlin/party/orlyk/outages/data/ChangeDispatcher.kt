package party.orlyk.outages.data

import android.util.Log
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException

/**
 * Something that reacts to stored schedules or places changing: it posts alerts, plans alarms or redraws widgets.
 * Implementations join the graph with `@ContributesIntoSet(AppScope::class)`.
 */
fun interface ChangeListener {
    /** Called with the [changes] that [ScheduleStore.apply] reported; empty when only places or settings changed. */
    suspend fun onChange(changes: List<AppliedChange>)
}

/** Tells every [ChangeListener] about a change. */
@Inject
@SingleIn(AppScope::class)
class ChangeDispatcher(
    private val listeners: Set<ChangeListener>,
) {
    /**
     * Calls every listener in turn with [changes]. A listener that throws is logged and the rest still run; only
     * cancellation stops the dispatch.
     */
    suspend fun dispatch(changes: List<AppliedChange> = emptyList()) {
        for (listener in listeners) {
            try {
                listener.onChange(changes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "A change listener failed", e)
            }
        }
    }

    private companion object {
        const val TAG = "ChangeDispatcher"
    }
}
