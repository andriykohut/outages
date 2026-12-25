package party.orlyk.outages.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalTime

/** Which colour scheme the app uses: the phone's ([SYSTEM]) or a fixed one. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * The user's preferences. Quiet hours span from [quietStart] to [quietEnd] on the device's clock, and cross midnight
 * when [quietEnd] is the earlier time. With [showPossible] the screens also show the hours in which an outage is only possible.
 */
data class Settings(
    val quietHoursEnabled: Boolean = true,
    val quietStart: LocalTime = LocalTime(23, 0),
    val quietEnd: LocalTime = LocalTime(7, 0),
    val morningSummary: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val showPossible: Boolean = false,
)

/** The [Settings], kept in a preferences DataStore. A key that was never written reads as its default. */
@Inject
@SingleIn(AppScope::class)
class SettingsStore(
    @Named("settings") private val dataStore: DataStore<Preferences>,
) {
    /** Emits the settings, again after every change. */
    val settings: Flow<Settings> = dataStore.data.map { it.toSettings() }

    /** The settings right now. */
    suspend fun current(): Settings = settings.first()

    /** Replaces the settings with what [transform] makes of them, atomically with respect to other updates. */
    suspend fun update(transform: (Settings) -> Settings) {
        dataStore.edit { preferences ->
            val updated = transform(preferences.toSettings())
            preferences[QUIET_HOURS_ENABLED] = updated.quietHoursEnabled
            preferences[QUIET_START] = updated.quietStart.toString()
            preferences[QUIET_END] = updated.quietEnd.toString()
            preferences[MORNING_SUMMARY] = updated.morningSummary
            preferences[THEME] = updated.theme.name
            preferences[SHOW_POSSIBLE] = updated.showPossible
        }
    }

    private fun Preferences.toSettings(): Settings {
        val defaults = Settings()
        return Settings(
            quietHoursEnabled = this[QUIET_HOURS_ENABLED] ?: defaults.quietHoursEnabled,
            quietStart = this[QUIET_START]?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: defaults.quietStart,
            quietEnd = this[QUIET_END]?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: defaults.quietEnd,
            morningSummary = this[MORNING_SUMMARY] ?: defaults.morningSummary,
            theme = ThemeMode.entries.firstOrNull { it.name == this[THEME] } ?: defaults.theme,
            showPossible = this[SHOW_POSSIBLE] ?: defaults.showPossible,
        )
    }

    private companion object {
        val QUIET_HOURS_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val QUIET_START = stringPreferencesKey("quiet_start")
        val QUIET_END = stringPreferencesKey("quiet_end")
        val MORNING_SUMMARY = booleanPreferencesKey("morning_summary")
        val THEME = stringPreferencesKey("theme")
        val SHOW_POSSIBLE = booleanPreferencesKey("show_possible")
    }
}
