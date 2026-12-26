package party.orlyk.outages.di

import android.app.Application
import android.content.Context
import android.content.res.Resources
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModel
import androidx.room3.Room
import androidx.work.WorkerFactory
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.firebase.FirebaseApp
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Multibinds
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import party.orlyk.outages.BuildConfig
import party.orlyk.outages.alarm.AlarmScheduler
import party.orlyk.outages.alarm.AlarmState
import party.orlyk.outages.core.source.cherkasy.CherkasySource
import party.orlyk.outages.core.source.chernivtsi.ChernivtsiSource
import party.orlyk.outages.core.source.khmelnytskyi.KhmelnytskyiSource
import party.orlyk.outages.core.source.loe.LoeClient
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.core.source.mykolaiv.MykolaivSource
import party.orlyk.outages.core.source.poltava.PoltavaSource
import party.orlyk.outages.core.source.prykarpattia.PrykarpattiaSource
import party.orlyk.outages.core.source.rivne.RivneSource
import party.orlyk.outages.core.source.sumy.SumySource
import party.orlyk.outages.core.source.ternopil.TernopilSource
import party.orlyk.outages.core.source.volyn.VolynSource
import party.orlyk.outages.core.source.yasno.YasnoClient
import party.orlyk.outages.core.source.yasno.YasnoSource
import party.orlyk.outages.core.source.zakarpattia.ZakarpattiaSource
import party.orlyk.outages.core.source.zaporizhzhia.ZaporizhzhiaSource
import party.orlyk.outages.data.ChangeDispatcher
import party.orlyk.outages.data.ChangeListener
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.db.GroupDayDao
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.db.PlaceDao
import party.orlyk.outages.data.db.SourceSyncDao
import party.orlyk.outages.notify.Notifier
import party.orlyk.outages.push.PushHandler
import party.orlyk.outages.push.TopicSync
import party.orlyk.outages.sync.FallbackReaders
import party.orlyk.outages.sync.PushAvailability
import party.orlyk.outages.sync.RefreshScheduler
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.ui.state.AndroidSystemPermissions
import party.orlyk.outages.ui.state.PlaceCardFactory
import party.orlyk.outages.ui.state.SystemPermissions
import java.io.File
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

/** Push can run only when Firebase is initialised and Google Play Services is available on this device. */
internal fun isPushAvailable(
    hasFirebaseApp: Boolean,
    playServicesResult: Int,
): Boolean = hasFirebaseApp && playServicesResult == ConnectionResult.SUCCESS

/** Creates a preferences DataStore that resets to empty preferences if the file on disk is corrupted. */
internal fun preferencesDataStore(produceFile: () -> File): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        produceFile = produceFile,
    )

/**
 * The application-wide object graph. The clock comes in through [Factory] so that tests can build a graph on a
 * mutable clock.
 */
@DependencyGraph(AppScope::class)
interface AppGraph : ViewModelGraph {
    val viewModelFactory: MetroViewModelFactory

    val httpClient: HttpClient

    // Entry points for the Android components that the graph does not construct.
    val scheduleStore: ScheduleStore

    val placeRepository: PlaceRepository

    val placeCardFactory: PlaceCardFactory

    val sourceList: SourceList

    val settingsStore: SettingsStore

    val changeDispatcher: ChangeDispatcher

    val alarmScheduler: AlarmScheduler

    val alarmState: AlarmState

    val zone: DeviceZone

    val notifier: Notifier

    val clock: Clock

    /** Runs work that outlives any screen, such as what the broadcast receivers hand off. A child that fails does not cancel the others. */
    val appScope: CoroutineScope

    val refreshScheduler: RefreshScheduler

    val pushHandler: PushHandler

    val topicSync: TopicSync

    val workerFactory: WorkerFactory

    /** The app keeps its database open for as long as it runs; a test closes the one its graph opened. */
    val database: OutagesDatabase

    @Provides
    @SingleIn(AppScope::class)
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    fun deviceZone(): DeviceZone = DeviceZone { TimeZoneContext.System.currentTimeZone() }

    @Provides
    fun context(application: Application): Context = application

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

    @Provides
    @Named("serverUrl")
    fun serverUrl(): String = BuildConfig.SERVER_URL

    /** One source for the whole app: it caches the ids of LOE's menu items, which it looks up when they change. */
    @Provides
    @SingleIn(AppScope::class)
    fun loeSource(
        http: HttpClient,
        @Named("userAgent") userAgent: String,
    ): LoeSource = LoeSource(LoeClient(http, userAgent))

    /** One client for the three YASNO sources, so that their requests take turns. */
    @Provides
    @SingleIn(AppScope::class)
    fun yasnoClient(
        http: HttpClient,
        @Named("userAgent") userAgent: String,
    ): YasnoClient = YasnoClient(http, userAgent)

    @Provides
    fun fallbackReaders(
        loe: LoeSource,
        yasno: YasnoClient,
        http: HttpClient,
        @Named("userAgent") userAgent: String,
        clock: Clock,
    ): FallbackReaders {
        val oblenergos =
            listOf(
                CherkasySource(http, userAgent, clock),
                RivneSource(http, userAgent),
                PrykarpattiaSource(http, userAgent),
                KhmelnytskyiSource(http, userAgent, clock),
                VolynSource(http, userAgent, clock),
                SumySource(http, userAgent, clock),
                MykolaivSource(http, userAgent),
                ChernivtsiSource(http, userAgent),
                TernopilSource(http, userAgent, clock, TernopilSource.MAIN),
                TernopilSource(http, userAgent, clock, TernopilSource.SOUTH),
                ZakarpattiaSource(http, userAgent, clock),
                PoltavaSource(http, userAgent, clock),
                ZaporizhzhiaSource(http, userAgent, clock),
            )
        val readers = (listOf(loe) + YasnoSource.OPERATORS.map { YasnoSource(yasno, it) } + oblenergos).associateBy { it.info.id }
        return FallbackReaders { readers[it] }
    }

    @Provides
    fun systemPermissions(application: Application): SystemPermissions = AndroidSystemPermissions(application)

    @Provides
    fun pushAvailability(application: Application): PushAvailability =
        PushAvailability {
            isPushAvailable(
                hasFirebaseApp = FirebaseApp.getApps(application).isNotEmpty(),
                playServicesResult = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(application),
            )
        }

    /** Everything that reacts to a change; empty until some feature contributes a listener. */
    @Multibinds(allowEmpty = true)
    val changeListeners: Set<ChangeListener>

    @Provides
    @SingleIn(AppScope::class)
    fun database(application: Application): OutagesDatabase = Room.databaseBuilder<OutagesDatabase>(application, "outages.db").build()

    @Provides
    fun placeDao(database: OutagesDatabase): PlaceDao = database.placeDao()

    @Provides
    fun groupDayDao(database: OutagesDatabase): GroupDayDao = database.groupDayDao()

    @Provides
    fun sourceSyncDao(database: OutagesDatabase): SourceSyncDao = database.sourceSyncDao()

    @Provides
    @SingleIn(AppScope::class)
    @Named("settings")
    fun settingsDataStore(application: Application): DataStore<Preferences> =
        preferencesDataStore { application.preferencesDataStoreFile("settings") }

    @Provides
    @SingleIn(AppScope::class)
    @Named("pushState")
    fun pushStateDataStore(application: Application): DataStore<Preferences> =
        preferencesDataStore { application.preferencesDataStoreFile("push_state") }

    @Provides
    @SingleIn(AppScope::class)
    @Named("alarmState")
    fun alarmStateDataStore(application: Application): DataStore<Preferences> =
        preferencesDataStore { application.preferencesDataStoreFile("alarm_state") }

    @Provides
    @SingleIn(AppScope::class)
    @Named("sources")
    fun sourcesDataStore(application: Application): DataStore<Preferences> =
        preferencesDataStore { application.preferencesDataStoreFile("sources") }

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
