package party.orlyk.outages

import android.app.Application
import dev.zacsweers.metro.createGraphFactory
import party.orlyk.outages.di.AppGraph
import kotlin.time.Clock

class OutagesApp : Application() {
    /** The application-wide object graph; tests that need a fixed time replace it with one built on a mutable clock. */
    lateinit var graph: AppGraph

    override fun onCreate() {
        super.onCreate()
        graph = createGraphFactory<AppGraph.Factory>().create(this, Clock.System)
    }
}
