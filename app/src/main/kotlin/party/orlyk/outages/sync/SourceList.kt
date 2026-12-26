package party.orlyk.outages.sync

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import party.orlyk.outages.core.api.ApiJson
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.cherkasy.CherkasySource
import party.orlyk.outages.core.source.chernivtsi.ChernivtsiSource
import party.orlyk.outages.core.source.khmelnytskyi.KhmelnytskyiSource
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.core.source.mykolaiv.MykolaivSource
import party.orlyk.outages.core.source.poltava.PoltavaSource
import party.orlyk.outages.core.source.prykarpattia.PrykarpattiaSource
import party.orlyk.outages.core.source.rivne.RivneSource
import party.orlyk.outages.core.source.sumy.SumySource
import party.orlyk.outages.core.source.ternopil.TernopilSource
import party.orlyk.outages.core.source.volyn.VolynSource
import party.orlyk.outages.core.source.yasno.YasnoSource
import party.orlyk.outages.core.source.zakarpattia.ZakarpattiaSource
import party.orlyk.outages.core.source.zaporizhzhia.ZaporizhzhiaSource

/**
 * The outage-schedule sources the app offers: the server's list, so that a region added there appears without an app
 * update, and [BuiltIn] until that list has been read once. The stored list replaces [BuiltIn] as a whole.
 */
@Inject
@SingleIn(AppScope::class)
class SourceList(
    @Named("sources") private val store: DataStore<Preferences>,
    private val api: ServerApi,
) {
    /** Emits the sources, again after every change. */
    fun observe(): Flow<List<SourceInfo>> = store.data.map { decode(it[Key]) }.distinctUntilChanged()

    /** The sources right now, waiting for the stored list to be read. */
    suspend fun current(): List<SourceInfo> = observe().first()

    /**
     * Stores the server's list. An empty one is ignored.
     *
     * @throws ServerException when the server cannot be read, as [ServerApi.sources]; the stored list stays.
     */
    suspend fun refresh() {
        val sources = api.sources()
        if (sources.isEmpty()) return
        store.edit { it[Key] = ApiJson.json.encodeToString(Serializer, sources) }
    }

    private fun decode(stored: String?): List<SourceInfo> {
        if (stored == null) return BuiltIn
        return try {
            ApiJson.json.decodeFromString(Serializer, stored)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The stored source list does not decode; using the built-in one", e)
            BuiltIn
        }
    }

    companion object {
        /** The sources the app knows without the server: the ones it can also read itself. */
        val BuiltIn: List<SourceInfo> =
            listOf(LoeSource.INFO) +
                YasnoSource.OPERATORS.map { it.info } +
                listOf(
                    CherkasySource.INFO,
                    RivneSource.INFO,
                    PrykarpattiaSource.INFO,
                    KhmelnytskyiSource.INFO,
                    VolynSource.INFO,
                    SumySource.INFO,
                    MykolaivSource.INFO,
                    ChernivtsiSource.INFO,
                    TernopilSource.MAIN.info,
                    TernopilSource.SOUTH.info,
                    ZakarpattiaSource.INFO,
                    PoltavaSource.INFO,
                    ZaporizhzhiaSource.INFO,
                )

        private val Key = stringPreferencesKey("sources")
        private val Serializer = ListSerializer(SourceInfo.serializer())
        private const val TAG = "SourceList"
    }
}
