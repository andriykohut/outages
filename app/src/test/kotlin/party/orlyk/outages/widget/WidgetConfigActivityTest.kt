package party.orlyk.outages.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.children
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import party.orlyk.outages.MainActivity
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.data.ThemeMode
import party.orlyk.outages.di.AppGraph
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.TestOutagesApp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Instant

/**
 * The screen a home screen opens to choose the place of a new widget, and the widget's own tap that opens it, on the
 * real graph and database.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestOutagesApp::class, qualifiers = "uk-w360dp-h780dp-xhdpi")
class WidgetConfigActivityTest {
    private val app = ApplicationProvider.getApplicationContext<OutagesApp>()

    /**
     * Runs before the activity starts: the work the application queued when it started is cancelled, and the widget
     * update that a choice queues goes to a WorkManager that runs nothing by itself. Glance keeps a widget's state in
     * a store that outlives the test's application, so widget 7 starts with none. Every database is closed when its
     * use ends.
     */
    @get:Rule(order = 0)
    val environment =
        object : ExternalResource() {
            override fun before() {
                val startedByTheApplication = WorkManagerImpl.getInstance(app)
                startedByTheApplication.cancelAllWork().result.get()
                startedByTheApplication.closeDatabase()
                WorkManagerTestInitHelper.initializeTestWorkManager(app)
                app.graph = createGraphFactory<AppGraph.Factory>().create(app, MutableClock(Instant.parse("2026-12-16T12:05:00Z")))
                runBlocking { updateAppWidgetState(app, PreferencesGlanceStateDefinition, glanceId(7)) { emptyPreferences() } }
            }

            override fun after() {
                app.graph.database.close()
                WorkManagerImpl.getInstance(app).closeDatabase()
                WorkManagerImpl.setDelegate(null)
            }
        }

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    @Test
    fun choosingPlaceStoresItAndReturnsOk() {
        val home = addPlace("Дім", "3.1")
        addPlace("Робота", "2.1")

        ActivityScenario.launchActivityForResult<WidgetConfigActivity>(configureIntent(7)).use { scenario ->
            compose.waitUntilExactlyOneExists(hasText("Дім"), timeoutMillis = 5_000)
            compose.onNodeWithText("Дім").performClick()
            // The choice is stored off the main thread before the activity finishes.
            compose.waitUntil(timeoutMillis = 5_000) { scenario.isFinishing() }

            assertEquals(Activity.RESULT_OK, scenario.result.resultCode)
            assertEquals(7, scenario.result.resultData.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
            assertEquals(home, storedPlaceId(7))
        }
    }

    @Test
    fun noPlacesExplains() {
        ActivityScenario.launchActivityForResult<WidgetConfigActivity>(configureIntent(7)).use {
            compose.waitUntilExactlyOneExists(hasText("Спочатку додайте місце в застосунку"), timeoutMillis = 5_000)
        }
    }

    @Test
    fun backCancels() {
        addPlace("Дім", "3.1")

        ActivityScenario.launchActivityForResult<WidgetConfigActivity>(configureIntent(7)).use { scenario ->
            compose.waitUntilExactlyOneExists(hasText("Дім"), timeoutMillis = 5_000)
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

            assertEquals(Activity.RESULT_CANCELED, scenario.result.resultCode)
            assertEquals(7, scenario.result.resultData.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
            assertEquals(null, storedPlaceId(7))
        }
    }

    @Test
    fun followsTheThemeOfTheAppsSettings() {
        addPlace("Дім", "3.1")
        runBlocking { app.graph.settingsStore.update { it.copy(theme = ThemeMode.DARK) } }

        ActivityScenario.launchActivityForResult<WidgetConfigActivity>(configureIntent(7)).use { scenario ->
            compose.waitUntilExactlyOneExists(hasText("Дім"), timeoutMillis = 5_000)
            scenario.onActivity {
                val bars = WindowCompat.getInsetsController(it.window, it.window.decorView)
                assertFalse(bars.isAppearanceLightStatusBars, "the bars' icons are the light ones of the dark theme")
            }
        }
    }

    @Test
    fun itHasATaskOfItsOwnThatRecentsDoNotList() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, WidgetConfigActivity::class.java), 0)

        // In the app's task a tap on a widget would bring the app forward under this screen, and closing it would
        // leave the user there and not on the home screen.
        assertEquals(null, info.taskAffinity)
        assertEquals(ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS, info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS)
    }

    @Test
    fun widgetWithoutAPlaceOpensThisScreenForItself() {
        tapWidget(7)

        val started = shadowOf(app).nextStartedActivity
        assertEquals(WidgetConfigActivity::class.java.name, started.component?.className)
        assertEquals(7, started.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID))
    }

    @Test
    fun widgetOfADeletedPlaceOpensTheApp() {
        val home = addPlace("Дім", "3.1")
        runBlocking {
            updateAppWidgetState(app, glanceId(7)) { it[PlaceIdKey] = home }
            app.graph.placeRepository.delete(home)
        }

        tapWidget(7)

        assertEquals(MainActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
    }

    /** Taps the widget [appWidgetId] as a home screen shows it after an update. */
    private fun tapWidget(appWidgetId: Int) {
        val update = runBlocking { PlaceWidget().compose(app, glanceId(appWidgetId), size = DpSize(332.dp, 156.dp)) }
        checkNotNull(update.apply(app, FrameLayout(app)).clickable()) { "the widget has nothing to tap" }.performClick()
    }

    private fun View.clickable(): View? =
        if (hasOnClickListeners()) this else (this as? ViewGroup)?.children?.firstNotNullOfOrNull { it.clickable() }

    private fun addPlace(
        name: String,
        group: String,
    ): Long = runBlocking { app.graph.placeRepository.add(name, LoeSource.INFO.id, group, changeAlerts = true, headsUpMinutes = 30) }

    /** The intent a home screen starts the activity with for the new widget [appWidgetId]. */
    private fun configureIntent(appWidgetId: Int) =
        Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
            .setClass(app, WidgetConfigActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)

    private fun ActivityScenario<WidgetConfigActivity>.isFinishing(): Boolean {
        var finishing = false
        onActivity { finishing = it.isFinishing }
        return finishing
    }

    private fun glanceId(appWidgetId: Int) = checkNotNull(GlanceAppWidgetManager(app).getGlanceIdBy(configureIntent(appWidgetId)))

    private fun storedPlaceId(appWidgetId: Int): Long? =
        runBlocking {
            PlaceWidget().getAppWidgetState<Preferences>(app, glanceId(appWidgetId))[PlaceIdKey]
        }
}
