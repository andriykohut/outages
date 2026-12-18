package party.orlyk.outages.push

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CancellationException
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.ChangeListener
import party.orlyk.outages.di.WorkerInstanceFactory
import party.orlyk.outages.di.WorkerKey
import party.orlyk.outages.sync.PushAvailability

/** Brings the topic subscriptions in line with the saved places, and asks WorkManager to try again when FCM cannot be reached. */
@AssistedInject
class TopicSyncWorker(
    context: Context,
    @Assisted params: WorkerParameters,
    private val topicSync: TopicSync,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        try {
            topicSync.sync()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Topic sync failed; it will be retried", e)
            Result.retry()
        }

    @WorkerKey(TopicSyncWorker::class)
    @ContributesIntoMap(AppScope::class, binding<WorkerInstanceFactory<*>>())
    @AssistedFactory
    interface Factory : WorkerInstanceFactory<TopicSyncWorker>

    private companion object {
        const val TAG = "TopicSyncWorker"
    }
}

/**
 * Queues a [TopicSyncWorker] when the saved places' groups no longer match the subscribed topics. Listeners run where
 * the caller cannot cancel them, so this only reads local state and enqueues; the network work is the worker's.
 */
@Inject
@ContributesIntoSet(AppScope::class)
class TopicSyncListener(
    private val topicSync: TopicSync,
    private val application: Application,
    private val push: PushAvailability,
) : ChangeListener {
    override suspend fun onChange(changes: List<AppliedChange>) {
        if (!push.enabled() || topicSync.desired() == topicSync.subscribed()) return
        val request =
            OneTimeWorkRequestBuilder<TopicSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
        // REPLACE: a queued or retrying sync of an older place set must not outlive this one.
        WorkManager.getInstance(application).enqueueUniqueWork(WorkName, ExistingWorkPolicy.REPLACE, request)
    }

    private companion object {
        const val WorkName = "topics"
    }
}
