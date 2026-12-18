package party.orlyk.outages

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.di.userAgent
import kotlin.test.assertEquals
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
class AppSetupTest {
    @Test
    fun serverUrl() = assertEquals("https://outages.orlyk.party", BuildConfig.SERVER_URL)

    @Test
    fun applicationId() = assertEquals("party.orlyk.outages.dev", BuildConfig.APPLICATION_ID)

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
    }
}
