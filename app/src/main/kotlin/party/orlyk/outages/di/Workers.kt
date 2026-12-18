package party.orlyk.outages.di

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.MapKey
import kotlin.reflect.KClass

/** The key under which a worker's [WorkerInstanceFactory] joins the map that [MetroWorkerFactory] reads. */
@MapKey
annotation class WorkerKey(
    val value: KClass<out ListenableWorker>,
)

/**
 * Builds a worker of type [T] from the [WorkerParameters] that WorkManager supplies. A worker's nested
 * `@AssistedFactory` extends this and is contributed with `@ContributesIntoMap(AppScope::class,
 * binding<WorkerInstanceFactory<*>>())` under its [WorkerKey].
 */
interface WorkerInstanceFactory<T : ListenableWorker> {
    fun create(params: WorkerParameters): T
}

/**
 * Creates the workers that have a [WorkerKey] factory. For any other class it returns null, so WorkManager falls back
 * to its default reflective factory.
 */
@Inject
@ContributesBinding(AppScope::class)
class MetroWorkerFactory(
    private val factories: Map<KClass<out ListenableWorker>, WorkerInstanceFactory<*>>,
) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? =
        factories.entries
            .firstOrNull { it.key.java.name == workerClassName }
            ?.value
            ?.create(workerParameters)
}
