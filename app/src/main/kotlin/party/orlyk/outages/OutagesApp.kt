package party.orlyk.outages

import android.app.Application
import androidx.work.Configuration
import dev.zacsweers.metro.createGraphFactory
import party.orlyk.outages.di.AppGraph
import party.orlyk.outages.notify.Channels
import kotlin.time.Clock

class OutagesApp :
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
    }
}
