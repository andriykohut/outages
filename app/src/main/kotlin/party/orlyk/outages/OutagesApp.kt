package party.orlyk.outages

import android.app.Application
import androidx.work.Configuration
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.launch
import party.orlyk.outages.di.AppGraph
import party.orlyk.outages.notify.Channels
import kotlin.time.Clock

open class OutagesApp :
    Application(),
    Configuration.Provider {
    /** The application-wide object graph; tests that need a fixed time replace it with one built on a mutable clock. */
    lateinit var graph: AppGraph

    /** WorkManager starts on demand with the graph's worker factory; the manifest removes its automatic initializer. */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(graph.workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        graph = createGraphFactory<AppGraph.Factory>().create(this, Clock.System)
        Channels.create(this)
        graph.refreshScheduler.ensurePeriodic()
        planAlarms()
    }

    /**
     * Asks every change listener, the alarm scheduler among them, to plan again. A force stop cancels the alarms
     * without a broadcast, so every start of the process does it. It is open for tests that install a second graph:
     * the listeners read the settings, and two graphs cannot hold the same DataStore file open.
     */
    protected open fun planAlarms() {
        val dispatcher = graph.changeDispatcher
        graph.appScope.launch { dispatcher.dispatch() }
    }
}
