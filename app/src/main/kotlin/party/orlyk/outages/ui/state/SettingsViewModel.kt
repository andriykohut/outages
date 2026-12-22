package party.orlyk.outages.ui.state

import android.content.res.Resources
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalTime
import party.orlyk.outages.BuildConfig
import party.orlyk.outages.R
import party.orlyk.outages.data.ChangeDispatcher
import party.orlyk.outages.data.Settings
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.ThemeMode
import party.orlyk.outages.text.clockText

/**
 * What the settings screen shows. The quiet hours and the morning summary are on the device's clock; [summaryTitle]
 * names the time the summary is sent, which is the end of quiet hours. [exactAlarmsAllowed] and [notificationsAllowed]
 * are what the system allowed when the screen last asked.
 */
data class SettingsUiState(
    val quietHoursEnabled: Boolean,
    val quietStart: LocalTime,
    val quietEnd: LocalTime,
    val quietStartText: String,
    val quietEndText: String,
    val summaryEnabled: Boolean,
    val summaryTitle: String,
    val theme: ThemeMode,
    val exactAlarmsAllowed: Boolean,
    val notificationsAllowed: Boolean,
    val versionName: String,
    val repositoryUrl: String,
    val privacyUrl: String,
)

/** The state of the settings screen. Every change is stored and then announced to the change listeners. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class SettingsViewModel(
    private val settings: SettingsStore,
    private val dispatcher: ChangeDispatcher,
    private val permissions: SystemPermissions,
    private val resources: Resources,
) : ViewModel() {
    private val grants = MutableStateFlow(readGrants())

    val state: StateFlow<SettingsUiState> =
        combine(settings.settings, grants) { saved, granted -> uiState(saved, granted) }
            .stateIn(viewModelScope, WhileScreenVisible, uiState(Settings(), grants.value))

    fun setQuietHours(on: Boolean) = change { it.copy(quietHoursEnabled = on) }

    fun setQuietStart(time: LocalTime) = change { it.copy(quietStart = time) }

    fun setQuietEnd(time: LocalTime) = change { it.copy(quietEnd = time) }

    fun setSummary(on: Boolean) = change { it.copy(morningSummary = on) }

    fun setTheme(mode: ThemeMode) = change { it.copy(theme = mode) }

    /** Reads the permissions again; the screen calls it when it resumes, because the user may have changed them in the system settings. */
    fun refreshPermissions() {
        grants.value = readGrants()
    }

    private fun change(transform: (Settings) -> Settings) {
        viewModelScope.launch {
            settings.update(transform)
            dispatcher.dispatch()
        }
    }

    private fun readGrants() = Grants(permissions.canScheduleExactAlarms(), permissions.notificationsEnabled())

    private fun uiState(
        settings: Settings,
        grants: Grants,
    ): SettingsUiState {
        val quietEndText = settings.quietEnd.clock()
        return SettingsUiState(
            quietHoursEnabled = settings.quietHoursEnabled,
            quietStart = settings.quietStart,
            quietEnd = settings.quietEnd,
            quietStartText = settings.quietStart.clock(),
            quietEndText = quietEndText,
            summaryEnabled = settings.morningSummary,
            summaryTitle = resources.getString(R.string.summary_title, quietEndText),
            theme = settings.theme,
            exactAlarmsAllowed = grants.exactAlarms,
            notificationsAllowed = grants.notifications,
            versionName = BuildConfig.VERSION_NAME,
            repositoryUrl = BuildConfig.REPOSITORY_URL,
            privacyUrl = "${BuildConfig.REPOSITORY_URL}/blob/main/PRIVACY.md",
        )
    }

    private data class Grants(
        val exactAlarms: Boolean,
        val notifications: Boolean,
    )

    private fun LocalTime.clock() = clockText(hour * 60 + minute)
}
