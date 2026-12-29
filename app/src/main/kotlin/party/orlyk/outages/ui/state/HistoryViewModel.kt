package party.orlyk.outages.ui.state

import android.content.res.Resources
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import party.orlyk.outages.core.api.HistoryResponse
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.data.LanguageStore
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.sync.ServerApi
import party.orlyk.outages.sync.ServerException
import party.orlyk.outages.sync.SourceList
import kotlin.time.Clock

/** What the history screen shows. */
sealed interface HistoryUiState {
    data object Loading : HistoryUiState

    /** The server could not be read, and there is no earlier answer to show. */
    data object Failed : HistoryUiState

    data class Loaded(
        val view: HistoryView,
    ) : HistoryUiState
}

/** The history of the place that the screen passes to [load]. It comes from the server alone and is not stored. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class HistoryViewModel(
    private val places: PlaceRepository,
    private val sources: SourceList,
    private val api: ServerApi,
    languages: LanguageStore,
    private val resources: Resources,
    private val clock: Clock,
) : ViewModel() {
    private sealed interface Answer {
        data object Awaited : Answer

        data object Missing : Answer

        data class Received(
            val history: HistoryResponse,
            val source: SourceInfo?,
        ) : Answer
    }

    private val answer = MutableStateFlow<Answer>(Answer.Awaited)
    private var loading: Job? = null

    val state: StateFlow<HistoryUiState> =
        // The state holds texts, which are made again in a new language.
        combine(answer, languages.language, minuteTicks(clock).map { it.kyivDate() }.distinctUntilChanged()) { answer, _, today ->
            when (answer) {
                Answer.Awaited -> {
                    HistoryUiState.Loading
                }

                Answer.Missing -> {
                    HistoryUiState.Failed
                }

                is Answer.Received -> {
                    HistoryUiState.Loaded(HistoryViewFactory(resources).view(answer.history, answer.source, today))
                }
            }
        }.stateIn(viewModelScope, WhileScreenVisible, HistoryUiState.Loading)

    /** Fetches the history of the place [placeId]. What is shown stays until the answer is here, and when there is none. */
    fun load(placeId: Long) {
        loading?.cancel()
        loading =
            viewModelScope.launch {
                val place = places.place(placeId) ?: return@launch
                if (answer.value == Answer.Missing) answer.value = Answer.Awaited
                try {
                    val history = api.history(place.sourceId, place.groupId)
                    answer.value = Answer.Received(history, sources.current().find { it.id == place.sourceId })
                } catch (e: ServerException) {
                    Log.w(TAG, "The history was not received", e)
                    if (answer.value == Answer.Awaited) answer.value = Answer.Missing
                }
            }
    }

    private companion object {
        const val TAG = "HistoryViewModel"
    }
}
