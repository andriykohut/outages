package party.orlyk.outages.di

import android.app.Application
import android.content.res.Resources
import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.MetroViewModelFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.datetime.TimeZone
import party.orlyk.outages.BuildConfig
import kotlin.reflect.KClass
import kotlin.time.Clock

/** The time zone of the device, which quiet hours and the morning summary follow. */
fun interface DeviceZone {
    /** The zone the device is in right now; it changes when the user travels or edits the setting. */
    fun current(): TimeZone
}

/** The User-Agent that names the app, its version and where its source and contact are. */
fun userAgent(
    versionName: String,
    repositoryUrl: String,
): String = "outages-android/$versionName (+$repositoryUrl)"

/**
 * The application-wide object graph. The clock comes in through [Factory] so that tests can build a graph on a
 * mutable clock.
 */
@DependencyGraph(AppScope::class)
interface AppGraph : ViewModelGraph {
    val viewModelFactory: MetroViewModelFactory

    val httpClient: HttpClient

    @Provides
    fun deviceZone(): DeviceZone = DeviceZone { TimeZone.currentSystemDefault() }

    @Provides
    fun resources(application: Application): Resources = application.resources

    /** One client for the whole app; it never throws on an HTTP error status, callers read the status themselves. */
    @Provides
    @SingleIn(AppScope::class)
    fun httpClient(): HttpClient =
        HttpClient(OkHttp) {
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
                requestTimeoutMillis = 30_000
            }
        }

    @Provides
    @Named("userAgent")
    fun userAgentValue(): String = userAgent(BuildConfig.VERSION_NAME, BuildConfig.REPOSITORY_URL)

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(
            @Provides application: Application,
            @Provides clock: Clock,
        ): AppGraph
    }
}

/** Creates ViewModels from the providers that the graph's multibindings collect. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class OutagesViewModelFactory(
    override val viewModelProviders: Map<KClass<out ViewModel>, () -> ViewModel>,
    override val assistedFactoryProviders: Map<KClass<out ViewModel>, () -> ViewModelAssistedFactory>,
    override val manualAssistedFactoryProviders: Map<
        KClass<out ManualViewModelAssistedFactory>,
        () -> ManualViewModelAssistedFactory,
    >,
) : MetroViewModelFactory()
