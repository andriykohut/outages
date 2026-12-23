package party.orlyk.outages.push

import android.util.Log
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import party.orlyk.outages.core.api.PushPayload
import party.orlyk.outages.data.ChangeDispatcher
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.groupSchedule
import party.orlyk.outages.sync.RefreshScheduler
import party.orlyk.outages.sync.SourceList

/**
 * Applies a pushed schedule through the same [ScheduleStore] as a fetch. The push's type is informational: whether
 * anyone is alerted comes from the store's change detection, so a push and a fetch of the same change alert once, and
 * a replayed or older push alerts nobody.
 */
@Inject
class PushHandler(
    private val store: ScheduleStore,
    private val dispatcher: ChangeDispatcher,
    private val refresh: RefreshScheduler,
    private val sources: SourceList,
) {
    /**
     * Stores the schedule that [data] announces and tells the change listeners what changed.
     *
     * A payload that [PushPayload.fromData] rejects (malformed, or a type from a newer server) is dropped and a
     * refresh is requested instead, so the schedule still arrives. A payload for a source that is not in the
     * [SourceList] is ignored. Storing and dispatching finish even if the caller is cancelled meanwhile.
     */
    suspend fun handle(data: Map<String, String>) {
        val payload =
            try {
                PushPayload.fromData(data)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Dropped a push that could not be decoded; requesting a refresh", e)
                refresh.refreshNow()
                return
            }
        if (sources.current().none { it.id == payload.sourceId }) {
            Log.w(TAG, "Ignored a push for the unknown source ${payload.sourceId}")
            return
        }
        // Rows are committed before the changes are dispatched and a re-apply reports nothing, so a cancel in between would lose the alert.
        withContext(NonCancellable) { dispatcher.dispatch(store.apply(listOf(payload.groupSchedule()))) }
    }

    private companion object {
        const val TAG = "PushHandler"
    }
}
