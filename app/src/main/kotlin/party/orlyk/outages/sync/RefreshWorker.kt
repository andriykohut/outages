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
 * Refreshes the schedules in the background and tells the change listeners what changed, then renews the topic
 * subscriptions if they are due. It always succeeds: a source that could not be read, or a topic sync that failed, is
 * tried again in the next period.
 */
@AssistedInject
class RefreshWorker(
    context: Context,
    @Assisted params: WorkerParameters,
    private val sync: SyncEngine,
    private val dispatcher: ChangeDispatcher,
    private val topicSync: TopicSync,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Changes are committed before they are dispatched, and a re-apply reports nothing, so a stop in between would lose them.
        withContext(NonCancellable) { dispatcher.dispatch(sync.refresh().changes) }
        // Network work, so unlike the dispatch above it stays cancellable.
        try {
            topicSync.syncIfDue()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Topic sync failed; the next refresh tries again", e)
        }
        return Result.success()
    }

    @WorkerKey(RefreshWorker::class)
    @ContributesIntoMap(AppScope::class, binding<WorkerInstanceFactory<*>>())
    @AssistedFactory
    interface Factory : WorkerInstanceFactory<RefreshWorker>

    private companion object {
        const val TAG = "RefreshWorker"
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

    private companion object {
        const val PeriodicName = "refresh"
        const val NowName = "refresh-now"
        const val PushPeriodMinutes = 60L
        const val PollPeriodMinutes = 15L
    }
}
