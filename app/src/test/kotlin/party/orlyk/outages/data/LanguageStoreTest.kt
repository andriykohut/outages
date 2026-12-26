package party.orlyk.outages.data

import android.app.Application
import android.app.LocaleManager
import android.os.LocaleList
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.testing.changeLanguage
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LanguageStoreTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = LanguageStore(app)

    private var systemsChoice: LocaleList
        get() = app.getSystemService(LocaleManager::class.java).applicationLocales
        set(value) {
            app.getSystemService(LocaleManager::class.java).applicationLocales = value
        }

    @Test
    fun choiceIsKeptByTheSystem() =
        runTest {
            assertEquals(AppLanguage.SYSTEM, store.language.first())

            store.choose(AppLanguage.UKRAINIAN)
            assertEquals(LocaleList.forLanguageTags("uk"), systemsChoice)
            assertEquals(AppLanguage.UKRAINIAN, store.language.first())

            store.choose(AppLanguage.SYSTEM)
            assertEquals(LocaleList.getEmptyLocaleList(), systemsChoice)
            assertEquals(AppLanguage.SYSTEM, store.language.first())
        }

    @Test
    fun choiceInAndroidsSettingsCanHaveARegion() =
        runTest {
            systemsChoice = LocaleList.forLanguageTags("en-GB")

            assertEquals(AppLanguage.ENGLISH, store.language.first())
        }

    @Test
    fun everyChoiceAndEveryChangeOfTheConfigurationIsEmitted() =
        runTest {
            val emitted = mutableListOf<AppLanguage?>()
            backgroundScope.launch { store.language.toList(emitted) }
            runCurrent()

            store.choose(AppLanguage.ENGLISH)
            runCurrent()
            app.changeLanguage("en")
            runCurrent()

            assertEquals(listOf<AppLanguage?>(AppLanguage.SYSTEM, AppLanguage.ENGLISH, AppLanguage.ENGLISH), emitted)
        }

    @Test
    @Config(sdk = [30])
    fun beforeAndroid13ThereIsNoChoice() =
        runTest {
            store.choose(AppLanguage.ENGLISH)

            assertEquals(null, store.language.first())
        }
}
