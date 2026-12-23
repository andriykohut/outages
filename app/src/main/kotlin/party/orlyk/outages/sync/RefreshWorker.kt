package party.orlyk.outages.sync

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import party.orlyk.outages.data.ChangeDispatcher
import party.orlyk.outages.di.WorkerInstanceFactory
import party.orlyk.outages.di.WorkerKey
import party.orlyk.outages.push.TopicSync
import java.util.concurrent.TimeUnit

/**
 * Refreshes the schedules in the background and tells the change listeners what changed, then refreshes the
 * [SourceList] and renews the topic subscriptions if they are due. It always succeeds: whatever could not be read or
 * synced is tried again in the next period.
 */
@AssistedInject
class RefreshWorker(
    context: Context,
    @Assisted params: WorkerParameters,
    private val sync: SyncEngine,
    private val dispatcher: ChangeDispatcher,
    private val sources: SourceList,
    private val topicSync: TopicSync,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Changes are committed before they are dispatched, and a re-apply reports nothing, so a stop in between would lose them.
        withContext(NonCancellable) { dispatcher.dispatch(sync.refresh(inputData.getString(SourceId)).changes) }
        // Network work, so unlike the dispatch above it stays cancellable.
        attempt("Source list refresh") { sources.refresh() }
        attempt("Topic sync") { topicSync.syncIfDue() }
        return Result.success()
    }

    private suspend fun attempt(
        name: String,
        block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$name failed; the next refresh tries again", e)
        }
    }

    @WorkerKey(RefreshWorker::class)
    @ContributesIntoMap(AppScope::class, binding<WorkerInstanceFactory<*>>())
    @AssistedFactory
    interface Factory : WorkerInstanceFactory<RefreshWorker>

    companion object {
        /** The input with the id of a source to refresh even if no place uses it. */
        const val SourceId = "sourceId"
        private const val TAG = "RefreshWorker"
    }
}

/** Schedules [RefreshWorker]. */
@Inject
class RefreshScheduler(
    private val application: Application,
    private val push: PushAvailability,
) {
    private val needsNetwork = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /**
     * Makes sure a refresh repeats in the background: every 60 minutes as a safety net when push is available, every
     * 15 minutes (the shortest period WorkManager allows) when it is not. A schedule left by an earlier run with
     * the other period is replaced.
     */
    fun ensurePeriodic() {
        val minutes = if (push.enabled()) PushPeriodMinutes else PollPeriodMinutes
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(minutes, TimeUnit.MINUTES).setConstraints(needsNetwork).build()
        WorkManager.getInstance(application).enqueueUniquePeriodicWork(PeriodicName, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /**
     * Queues one refresh as soon as there is a network, unless one is already queued or running. It is not expedited:
     * expedited work below API 31 needs foreground-service info.
     */
    fun refreshNow() {
        val request = OneTimeWorkRequestBuilder<RefreshWorker>().setConstraints(needsNetwork).build()
        WorkManager.getInstance(application).enqueueUniqueWork(NowName, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Queues a refresh as [refreshNow] does, one that also reads [sourceId] while no place uses it yet. It has a queue
     * of its own, so a plain refresh that is waiting does not stand in for it.
     */
    fun refreshSource(sourceId: String) {
        val request =
            OneTimeWorkRequestBuilder<RefreshWorker>()
                .setConstraints(needsNetwork)
                .setInputData(workDataOf(RefreshWorker.SourceId to sourceId))
                .build()
        WorkManager.getInstance(application).enqueueUniqueWork("$SourceName-$sourceId", ExistingWorkPolicy.KEEP, request)
    }

    private companion object {
        const val PeriodicName = "refresh"
        const val NowName = "refresh-now"
        const val SourceName = "refresh-source"
        const val PushPeriodMinutes = 60L
        const val PollPeriodMinutes = 15L
    }
}
