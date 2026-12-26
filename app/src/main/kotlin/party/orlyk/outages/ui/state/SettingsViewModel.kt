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
import party.orlyk.outages.alarm.RescheduleReceiver
import party.orlyk.outages.data.AppLanguage
import party.orlyk.outages.data.ChangeDispatcher
import party.orlyk.outages.data.LanguageStore
import party.orlyk.outages.data.Settings
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.ThemeMode
import party.orlyk.outages.text.clockText

/**
 * What the settings screen shows. The quiet hours and the morning summary are on the device's clock; [summaryTitle]
 * names the time the summary is sent, which is the end of quiet hours. [exactAlarmsAllowed] and [notificationsAllowed]
 * are what the system allowed when the screen last asked. [language] is null where the app can only follow the phone.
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
    val language: AppLanguage?,
    val exactAlarmsAllowed: Boolean,
    val notificationsAllowed: Boolean,
    val versionName: String,
    val repositoryUrl: String,
    val privacyUrl: String,
)

/**
 * The state of the settings screen. Every change but that of the language is stored and then announced to the change
 * listeners.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class SettingsViewModel(
    private val settings: SettingsStore,
    private val languages: LanguageStore,
    private val dispatcher: ChangeDispatcher,
    private val permissions: SystemPermissions,
    private val resources: Resources,
) : ViewModel() {
    private val grants = MutableStateFlow(readGrants())

    val state: StateFlow<SettingsUiState> =
        combine(settings.settings, grants, languages.language) { saved, granted, language -> uiState(saved, granted, language) }
            .stateIn(viewModelScope, WhileScreenVisible, uiState(Settings(), grants.value, languages.current()))

    fun setQuietHours(on: Boolean) = change { it.copy(quietHoursEnabled = on) }

    fun setQuietStart(time: LocalTime) = change { it.copy(quietStart = time) }

    fun setQuietEnd(time: LocalTime) = change { it.copy(quietEnd = time) }

    fun setSummary(on: Boolean) = change { it.copy(morningSummary = on) }

    fun setTheme(mode: ThemeMode) = change { it.copy(theme = mode) }

    /** Changes the language of the whole app. The system keeps the choice and announces it to [RescheduleReceiver]. */
    fun setLanguage(language: AppLanguage) = languages.choose(language)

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
        language: AppLanguage?,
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
            language = language,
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
