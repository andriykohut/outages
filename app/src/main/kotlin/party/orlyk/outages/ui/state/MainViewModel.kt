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
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.db.SourceSync
import party.orlyk.outages.text.dateHeader
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * What the main screen shows: the Kyiv date as [dateHeader], one [sourceLines] entry for each source the places use,
 * and a card per place. [loaded] is false until the saved places have been read, so that a screen does not mistake
 * the wait for having no places.
 */
data class MainUiState(
    val dateHeader: String,
    val sourceLines: List<String>,
    val places: List<PlaceCard>,
    val loaded: Boolean,
)

/**
 * The state of the main screen and the place screen, which share one instance by living in the Activity's
 * ViewModelStore.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class MainViewModel(
    places: PlaceRepository,
    store: ScheduleStore,
    private val cards: PlaceCardFactory,
    clock: Clock,
    private val resources: Resources,
) : ViewModel() {
    /**
     * The places in creation order, rebuilt every minute and whenever a place, a schedule or a source's freshness
     * changes. When Kyiv's date changes it moves to the new day by itself: yesterday's tomorrow becomes today, and
     * the day after is unknown until it is published.
     */
    val state: StateFlow<MainUiState> =
        combine(minuteTicksWithDay(clock, places::observePlaceDays), store.observeSync()) { (now, days), syncs ->
            uiState(now, days, syncs)
        }.stateIn(
            viewModelScope,
            WhileScreenVisible,
            MainUiState(resources.dateHeader(clock.now().kyivDate()), sourceLines = emptyList(), places = emptyList(), loaded = false),
        )

    /** The card of place [placeId]; null once the places are loaded and there is none with that id, such as after a delete. */
    fun card(placeId: Long): Flow<PlaceCard?> =
        state
            .filter { it.loaded }
            .map { state -> state.places.firstOrNull { it.placeId == placeId } }
            .distinctUntilChanged()

    private fun uiState(
        now: Instant,
        days: List<PlaceDays>,
        syncs: List<SourceSync>,
    ): MainUiState {
        val syncBySource = syncs.associateBy { it.sourceId }
        val placeCards = days.map { cards.card(it, syncBySource[it.place.sourceId], now) }
        return MainUiState(
            dateHeader = resources.dateHeader(now.kyivDate()),
            sourceLines = placeCards.map { it.sourceLine }.distinct(),
            places = placeCards,
            loaded = true,
        )
    }
}
