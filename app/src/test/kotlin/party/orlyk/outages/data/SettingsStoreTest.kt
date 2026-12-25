package party.orlyk.outages.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import party.orlyk.outages.di.preferencesDataStore
import kotlin.test.assertEquals

class SettingsStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun store() = SettingsStore(PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("t.preferences_pb") }))

    @Test
    fun defaults() =
        runTest {
            assertEquals(Settings(true, LocalTime(23, 0), LocalTime(7, 0), true, ThemeMode.SYSTEM, showPossible = false), store().current())
        }

    @Test
    fun updateRoundTrips() =
        runTest {
            val store = store()

            store.update { it.copy(quietEnd = LocalTime(8, 30), theme = ThemeMode.DARK, showPossible = true) }

            val expected = Settings(true, LocalTime(23, 0), LocalTime(8, 30), true, ThemeMode.DARK, showPossible = true)
            assertEquals(expected, store.current())
            assertEquals(expected, store.settings.first())
        }

    @Test
    fun malformedTimesFallBackToDefaults() =
        runTest {
            val dataStore = PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("bad.preferences_pb") })
            dataStore.edit {
                it[stringPreferencesKey("quiet_start")] = "not-a-time"
                it[stringPreferencesKey("quiet_end")] = "99:99"
            }

            val settings = SettingsStore(dataStore).current()

            assertEquals(LocalTime(23, 0), settings.quietStart)
            assertEquals(LocalTime(7, 0), settings.quietEnd)
        }

    @Test
    fun corruptedFileFallsBackToDefaults() =
        runTest {
            val file = tmp.newFile("corrupt.preferences_pb")
            file.writeBytes(byteArrayOf(0xFF.toByte(), 0x00, 0x7F, 0x42))
            val store = SettingsStore(preferencesDataStore { file })

            assertEquals(Settings(), store.current())
        }
}
