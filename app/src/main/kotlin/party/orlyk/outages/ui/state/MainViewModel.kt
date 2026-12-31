package party.orlyk.outages.ui.state

import android.content.res.Resources
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.data.LanguageStore
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.text.dateHeader
import party.orlyk.outages.text.formatTime
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * What the main screen shows: the Kyiv date as [dateHeader], one [sourceLines] entry for each source the places use,
 * and a card per place. [loaded] is false until the saved places have been read, so that a screen does not mistake
 * the wait for having no places. [nowMinute] (minutes after midnight, Kyiv) and [nowLabel] (such as "14:05") are the
 * present, for a day bar that has no place to take it from.
 */
data class MainUiState(
    val dateHeader: String,
    val sourceLines: List<String>,
    val places: List<PlaceCard>,
    val loaded: Boolean,
    val nowMinute: Int,
    val nowLabel: String,
)

/**
 * The state of the main screen and the place screen, which share one instance by living in the Activity's
 * ViewModelStore.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class MainViewModel(
    private val places: PlaceRepository,
    store: ScheduleStore,
    private val cards: PlaceCardFactory,
    sources: SourceList,
    private val settings: SettingsStore,
    languages: LanguageStore,
    clock: Clock,
    private val resources: Resources,
) : ViewModel() {
    /**
     * The places in the user's order, rebuilt every minute and whenever a place, a schedule, a source's freshness, the
     * [SourceList], the choice to show possible outages or the app's language changes. When Kyiv's date changes it
     * moves to the new day by itself: yesterday's tomorrow becomes today, and the day after is unknown until it is
     * published.
     */
    val state: StateFlow<MainUiState> =
        combine(
            minuteTicksWithDay(clock, places::observePlaceDays),
            store.observeSync(),
            sources.observe(),
            settings.settings.map { it.showPossible }.distinctUntilChanged(),
            languages.language,
        ) { (now, days), syncs, list, showPossible, _ ->
            val syncBySource = syncs.associateBy { it.sourceId }
            uiState(now, days.map { cards.card(it, syncBySource[it.place.sourceId], now, list, showPossible) }, loaded = true)
        }.stateIn(viewModelScope, WhileScreenVisible, uiState(clock.now(), places = emptyList(), loaded = false))

    /** The card of place [placeId]; null once the places are loaded and there is none with that id, such as after a delete. */
    fun card(placeId: Long): Flow<PlaceCard?> =
        state
            .filter { it.loaded }
            .map { state -> state.places.firstOrNull { it.placeId == placeId } }
            .distinctUntilChanged()

    /** Shows the hours in which an outage is only possible on every place whose source marks them, or hides them. */
    fun setShowPossible(on: Boolean) {
        viewModelScope.launch { settings.update { it.copy(showPossible = on) } }
    }

    /** Saves the order of [ids], which names every place, as the order of the places. */
    fun reorder(ids: List<Long>) {
        viewModelScope.launch { places.reorder(ids) }
    }

    private fun uiState(
        now: Instant,
        places: List<PlaceCard>,
        loaded: Boolean,
    ): MainUiState {
        val wallClock = now.toLocalDateTime(Kyiv.zone)
        return MainUiState(
            dateHeader = resources.dateHeader(wallClock.date),
            sourceLines = places.map { it.sourceLine }.distinct(),
            places = places,
            loaded = loaded,
            nowMinute = wallClock.hour * 60 + wallClock.minute,
            nowLabel = formatTime(wallClock, wallClock.date, resources),
        )
    }
}
