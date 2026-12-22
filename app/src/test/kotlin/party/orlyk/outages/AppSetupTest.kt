package party.orlyk.outages

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.alarm.AlarmKind
import party.orlyk.outages.di.MetroWorkerFactory
import party.orlyk.outages.di.userAgent
import party.orlyk.outages.testing.TestOutagesApp
import party.orlyk.outages.testing.alarmOf
import party.orlyk.outages.testing.awaitAppScopeWork
import party.orlyk.outages.testing.scheduledAlarms
import party.orlyk.outages.widget.PlaceWidgetReceiver
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class AppSetupTest {
    @Test
    fun serverUrl() = assertEquals("https://outages.orlyk.party", BuildConfig.SERVER_URL)

    @Test
    fun applicationId() = assertEquals("io.github.andriykohut.outages", BuildConfig.APPLICATION_ID)

    @Test
    fun userAgentNamesRepository() =
        assertEquals("outages-android/0.1.0 (+https://github.com/o/r)", userAgent("0.1.0", "https://github.com/o/r"))

    @Test
    @Config(application = OutagesApp::class)
    fun startsWithoutFirebase() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { activity ->
                val graph = (activity.applicationContext as OutagesApp).graph
                assertSame(graph.httpClient, graph.httpClient)
            }
        }
        // The main screen and the start-up read the database; an open one makes Robolectric log when it is collected.
        val graph = ApplicationProvider.getApplicationContext<OutagesApp>().graph
        graph.awaitAppScopeWork()
        graph.database.close()
    }

    @Test
    @Config(application = OutagesApp::class)
    fun startPlansTheAlarms() {
        val app = ApplicationProvider.getApplicationContext<OutagesApp>()

        app.graph.awaitAppScopeWork()

        // Without a place the morning summary is the only alarm to plan.
        assertNotNull(app.alarmOf(AlarmKind.SUMMARY))
        assertEquals(1, app.scheduledAlarms().size)
        app.graph.database.close()
    }

    @Test
    @Config(application = TestOutagesApp::class)
    fun widgetsFollowAChangeOfTheLanguage() {
        val app = ApplicationProvider.getApplicationContext<OutagesApp>()

        val receivers = app.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_LOCALE_CHANGED).setPackage(app.packageName), 0)

        assertTrue(PlaceWidgetReceiver::class.java.name in receivers.map { it.activityInfo.name })
    }

    @Test
    @Config(application = TestOutagesApp::class)
    fun workManagerConfigurationUsesTheGraphsWorkerFactory() {
        val app = ApplicationProvider.getApplicationContext<OutagesApp>()

        assertIs<MetroWorkerFactory>(app.workManagerConfiguration.workerFactory)
    }

    @Test
    fun manifestLeavesWorkManagerToTheApplication() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val provider = ComponentName(context, "androidx.startup.InitializationProvider")
        val initializers =
            context.packageManager
                .getProviderInfo(provider, PackageManager.GET_META_DATA)
                .metaData
                .keySet()

        assertFalse("androidx.work.WorkManagerInitializer" in initializers, "WorkManager would start before the graph exists")
        assertTrue(initializers.isNotEmpty(), "the other androidx.startup initializers must stay")
    }
}
