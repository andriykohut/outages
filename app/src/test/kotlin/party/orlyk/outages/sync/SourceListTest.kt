package party.orlyk.outages.sync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import party.orlyk.outages.testing.NEW_REGION
import party.orlyk.outages.testing.sourcesBody
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@RunWith(RobolectricTestRunner::class)
class SourceListTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var status = HttpStatusCode.OK
    private var body = sourcesBody(NEW_REGION)
    private val api =
        ServerApi(HttpClient(MockEngine { respond(body, status) }), "https://server.test", "outages-android/test")

    private fun TestScope.store(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { tmp.newFile("sources.preferences_pb") })

    @Test
    fun startsWithTheBuiltInSources() =
        runTest {
            val sources = SourceList(store(), api)

            assertEquals(
                listOf(
                    "loe",
                    "dtek-kem",
                    "dtek-dnem",
                    "cek",
                    "cherkasy",
                    "rivne",
                    "prykarpattia",
                    "khmelnytskyi",
                    "volyn",
                    "sumy",
                    "mykolaiv",
                    "chernivtsi",
                    "ternopil",
                    "ternopil-south",
                    "zakarpattia",
                    "poltava",
                    "zaporizhzhia",
                ),
                SourceList.BuiltIn.map { it.id },
            )
            assertEquals(SourceList.BuiltIn, sources.current())
            assertEquals(SourceList.BuiltIn, sources.observe().first())
        }

    @Test
    fun aRefreshStoresTheServersList() =
        runTest {
            val store = store()
            val sources = SourceList(store, api)

            sources.refresh()

            assertEquals(listOf(NEW_REGION), sources.current())
            assertEquals(listOf(NEW_REGION), SourceList(store, api).current())
        }

    @Test
    fun aServerThatFailsKeepsTheList() =
        runTest {
            val sources = SourceList(store(), api)
            sources.refresh()

            status = HttpStatusCode.ServiceUnavailable
            assertFailsWith<ServerException> { sources.refresh() }

            assertEquals(listOf(NEW_REGION), sources.current())
        }

    @Test
    fun anEmptyListKeepsTheList() =
        runTest {
            val sources = SourceList(store(), api)
            sources.refresh()

            body = "[]"
            sources.refresh()

            assertEquals(listOf(NEW_REGION), sources.current())
        }

    @Test
    fun aBodyThatIsNotAListKeepsTheList() =
        runTest {
            val sources = SourceList(store(), api)
            sources.refresh()

            body = "<html>Just a moment...</html>"
            assertFailsWith<ServerException> { sources.refresh() }

            assertEquals(listOf(NEW_REGION), sources.current())
        }

    @Test
    fun storedTextThatDoesNotDecodeGivesTheBuiltInSources() =
        runTest {
            val store = store()
            store.edit { it[stringPreferencesKey("sources")] = "[{\"id\":" }

            assertEquals(SourceList.BuiltIn, SourceList(store, api).current())
        }
}
