@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.ui.state

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.data.AppLanguage
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.ChangeDispatcher
import party.orlyk.outages.data.ChangeListener
import party.orlyk.outages.data.LanguageStore
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.ThemeMode
import party.orlyk.outages.testing.MainDispatcherRule
import party.orlyk.outages.testing.changeLanguage
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class SettingsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val res = app.resources
    private val received = mutableListOf<List<AppliedChange>>()

    private class FakePermissions(
        var exactAlarms: Boolean,
        var notifications: Boolean,
    ) : SystemPermissions {
        override fun canScheduleExactAlarms() = exactAlarms

        override fun notificationsEnabled() = notifications
    }

    /** A view model whose state is being collected, so that its state flow runs. */
    private fun TestScope.viewModel(permissions: SystemPermissions = FakePermissions(true, true)): SettingsViewModel {
        val store =
            SettingsStore(
                PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { tmp.newFile("settings.preferences_pb") }),
            )
        val viewModel =
            SettingsViewModel(store, LanguageStore(app), ChangeDispatcher(setOf(ChangeListener { received += it })), permissions, res)
        backgroundScope.launch { viewModel.state.collect {} }
        runCurrent()
        return viewModel
    }

    @Test
    fun summaryTitleFollowsQuietEnd() =
        runTest {
            val viewModel = viewModel()
            assertEquals("Ранкове зведення о 07:00", viewModel.state.value.summaryTitle)

            viewModel.setQuietEnd(LocalTime(8, 30))
            runCurrent()

            assertEquals("Ранкове зведення о 08:30", viewModel.state.value.summaryTitle)
            assertEquals(LocalTime(8, 30), viewModel.state.value.quietEnd)
            assertEquals("08:30", viewModel.state.value.quietEndText)
        }

    @Test
    fun changesDispatch() =
        runTest {
            val viewModel = viewModel()

            viewModel.setQuietHours(false)
            runCurrent()

            assertFalse(viewModel.state.value.quietHoursEnabled)
            assertEquals(1, received.size)
        }

    @Test
    fun everySettingIsStoredAndDispatched() =
        runTest {
            val viewModel = viewModel()

            viewModel.setQuietStart(LocalTime(22, 15))
            viewModel.setQuietEnd(LocalTime(6, 45))
            viewModel.setSummary(false)
            viewModel.setTheme(ThemeMode.DARK)
            runCurrent()

            val state = viewModel.state.value
            assertEquals(LocalTime(22, 15), state.quietStart)
            assertEquals("22:15", state.quietStartText)
            assertEquals(LocalTime(6, 45), state.quietEnd)
            assertFalse(state.summaryEnabled)
            assertEquals(ThemeMode.DARK, state.theme)
            assertEquals(4, received.size)
        }

    @Test
    fun chosenLanguageIsReflected() =
        runTest {
            val viewModel = viewModel()
            assertEquals(AppLanguage.SYSTEM, viewModel.state.value.language)

            viewModel.setLanguage(AppLanguage.UKRAINIAN)
            runCurrent()

            assertEquals(AppLanguage.UKRAINIAN, viewModel.state.value.language)
        }

    @Test
    fun textsFollowAChangeOfTheLanguage() =
        runTest {
            val viewModel = viewModel()

            app.changeLanguage("en")
            runCurrent()

            assertEquals("Morning summary at 07:00", viewModel.state.value.summaryTitle)
        }

    @Test
    fun permissionsReflected() =
        runTest {
            val permissions = FakePermissions(exactAlarms = false, notifications = true)
            val viewModel = viewModel(permissions)
            assertFalse(viewModel.state.value.exactAlarmsAllowed)
            assertTrue(viewModel.state.value.notificationsAllowed)

            permissions.exactAlarms = true
            permissions.notifications = false
            viewModel.refreshPermissions()
            runCurrent()

            assertTrue(viewModel.state.value.exactAlarmsAllowed)
            assertFalse(viewModel.state.value.notificationsAllowed)
        }
}
