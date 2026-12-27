package party.orlyk.outages.ui.state

import android.content.res.Resources
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import party.orlyk.outages.R
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.data.ChangeDispatcher
import party.orlyk.outages.data.LanguageStore
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.db.GroupDay
import party.orlyk.outages.data.db.knownRanges
import party.orlyk.outages.sync.RefreshScheduler
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.text.DayLabel
import java.text.Collator
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Instant

/** The minutes before an outage that a heads-up can be set to, in the order the stepper goes through them. */
val HEADS_UP_STEPS = listOf(5, 10, 15, 30, 45, 60, 90, 120)

/** The most characters that the name of a place can have. */
internal const val MaxNameLength = 40

/** A region the user can pick a place in: the [region] that [sourceName]'s schedules cover. */
data class RegionOption(
    val sourceId: String,
    val region: String,
    val sourceName: String,
)

/** The regions to pick from, in Ukrainian alphabetical order by region and then operator, in every device language. */
internal fun regionOptions(sources: List<SourceInfo>): List<RegionOption> {
    val collator = Collator.getInstance(Locale.forLanguageTag("uk"))
    return sources
        .map { RegionOption(it.id, it.region, it.name) }
        .sortedWith(compareBy<RegionOption, String>(collator) { it.region }.thenBy(collator) { it.sourceName })
}

/**
 * The place being added or edited. [placeId] is null for a place that is not saved yet; [sourceId] and [groupId] are
 * null until the user picks them.
 */
data class PlaceDraft(
    val placeId: Long?,
    val name: String,
    val sourceId: String?,
    val groupId: String?,
    val changeAlerts: Boolean,
    val headsUpMinutes: Int,
    val powerBackAlerts: Boolean,
    val countdown: Boolean,
)

/**
 * What the screens of the place flow show. [draft] is null until [PlaceFlowViewModel.startNew] or
 * [PlaceFlowViewModel.startEdit] has loaded it; [loading] tells a draft that is still to come from one that there is
 * not, and is also true until the stored schedules are read. [groupPreview] is today's schedule of the draft's group, and is null
 * until a group is picked; the text lines are empty until what they name is picked.
 */
data class PlaceFlowState(
    val regions: List<RegionOption>,
    val draft: PlaceDraft?,
    val groups: List<String>,
    val regionLine: String,
    val groupPreview: DayView?,
    val groupLine: String,
    val headsUpText: String,
    val canDecrease: Boolean,
    val canIncrease: Boolean,
    val canSave: Boolean,
    val isNew: Boolean,
    val loading: Boolean = false,
)

private val PlaceDraft.canSave get() = groupId != null && sourceId != null && name.trim().length in 1..MaxNameLength

/**
 * The draft of the place that the region, group and editor screens share, which they do by living in the Activity's
 * ViewModelStore. A screen starts the flow with [startNew] or [startEdit], changes the draft, and ends it with [save]
 * or [delete].
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class PlaceFlowViewModel(
    private val places: PlaceRepository,
    store: ScheduleStore,
    private val dispatcher: ChangeDispatcher,
    private val refresh: RefreshScheduler,
    private val cards: PlaceCardFactory,
    sources: SourceList,
    languages: LanguageStore,
    private val resources: Resources,
    clock: Clock,
) : ViewModel() {
    private val draft = MutableStateFlow<PlaceDraft?>(null)
    private val loadingDraft = MutableStateFlow(false)
    private var loading: Job? = null
    private var loadGeneration = 0
    private val saving = Mutex()

    val state: StateFlow<PlaceFlowState> =
        combine(
            draft,
            loadingDraft,
            minuteTicksWithDay(clock, store::observeFrom),
            sources.observe(),
            // The state holds texts, which are made again in a new language.
            languages.language,
        ) { draft, isLoading, (now, days), list, _ ->
            flowState(draft, isLoading, days, now, list)
        }.stateIn(viewModelScope, WhileScreenVisible, flowState(null, true, emptyList(), clock.now(), SourceList.BuiltIn))

    /** Starts a draft for a new place, named "Дім" for the first place and "Місце N" for the Nth. */
    fun startNew() =
        load {
            val number = places.places().size + 1
            val name =
                when (number) {
                    1 -> resources.getString(R.string.default_place_first)
                    else -> resources.getString(R.string.default_place_n, number)
                }
            draft.value =
                PlaceDraft(
                    placeId = null,
                    name,
                    sourceId = null,
                    groupId = null,
                    changeAlerts = true,
                    headsUpMinutes = 30,
                    powerBackAlerts = false,
                    countdown = false,
                )
        }

    /** Starts a draft from the saved place [placeId]; the draft stays null if there is no such place. */
    fun startEdit(placeId: Long) =
        load {
            draft.value =
                places.place(placeId)?.let {
                    PlaceDraft(
                        it.id,
                        it.name,
                        it.sourceId,
                        it.groupId,
                        it.changeAlerts,
                        it.headsUpMinutes,
                        it.powerBackAlerts,
                        it.countdown,
                    )
                }
        }

    /**
     * Picks the region of the draft and requests its schedule, which the group preview shows. The group is cleared when
     * the region differs from the one picked before, because groups belong to a source.
     */
    fun chooseRegion(sourceId: String) {
        edit { draft -> draft.copy(sourceId = sourceId, groupId = if (sourceId == draft.sourceId) draft.groupId else null) }
        refresh.refreshSource(sourceId)
    }

    fun chooseGroup(groupId: String) = edit { it.copy(groupId = groupId) }

    fun setName(name: String) = edit { it.copy(name = name) }

    fun setChangeAlerts(on: Boolean) = edit { it.copy(changeAlerts = on) }

    fun setPowerBackAlerts(on: Boolean) = edit { it.copy(powerBackAlerts = on) }

    fun setCountdown(on: Boolean) = edit { it.copy(countdown = on) }

    /** Moves the heads-up to the next longer step of [HEADS_UP_STEPS]; the longest step stays. */
    fun increaseLead() =
        edit { draft ->
            HEADS_UP_STEPS.firstOrNull { it > draft.headsUpMinutes }?.let { draft.copy(headsUpMinutes = it) }
                ?: draft
        }

    /** Moves the heads-up to the next shorter step of [HEADS_UP_STEPS]; the shortest step stays. */
    fun decreaseLead() =
        edit { draft ->
            HEADS_UP_STEPS.lastOrNull { it < draft.headsUpMinutes }?.let { draft.copy(headsUpMinutes = it) }
                ?: draft
        }

    /**
     * Saves the draft as a new place or over the place it was started from, and returns the place's id. The change
     * listeners hear about it, and a refresh is queued because the place's group may have no stored schedule yet.
     *
     * Calls take turns, and the draft takes the id of a place it inserted, so a repeated call saves the same place again
     * instead of inserting a second one. A call that changes nothing in a stored place writes, dispatches and
     * refreshes nothing. Once the place is stored, cancelling the call does not stop the dispatch and the refresh.
     *
     * @throws IllegalStateException if the draft cannot be saved: see [PlaceFlowState.canSave].
     */
    suspend fun save(): Long =
        saving.withLock {
            withContext(NonCancellable) {
                val current = draft.value
                check(current != null && current.canSave) { "A place needs a group and a name of 1 to $MaxNameLength characters." }
                val sourceId = checkNotNull(current.sourceId)
                val groupId = checkNotNull(current.groupId)
                val name = current.name.trim()
                val id: Long
                if (current.placeId == null) {
                    id =
                        places.add(
                            name,
                            sourceId,
                            groupId,
                            current.changeAlerts,
                            current.headsUpMinutes,
                            current.powerBackAlerts,
                            current.countdown,
                        )
                    draft.update { it?.copy(placeId = id) }
                } else {
                    id = current.placeId
                    val saved = places.place(id) ?: return@withContext id
                    val edited =
                        saved.copy(
                            name = name,
                            sourceId = sourceId,
                            groupId = groupId,
                            changeAlerts = current.changeAlerts,
                            headsUpMinutes = current.headsUpMinutes,
                            powerBackAlerts = current.powerBackAlerts,
                            countdown = current.countdown,
                        )
                    if (edited == saved) return@withContext id
                    places.update(edited)
                }
                dispatcher.dispatch()
                refresh.refreshNow()
                id
            }
        }

    /**
     * Deletes the place the draft was started from, clears the draft and tells the change listeners; a draft of a new
     * place has nothing to delete. Once started, cancelling the caller does not tear apart the delete and dispatch.
     */
    suspend fun delete() {
        saving.withLock {
            withContext(NonCancellable) {
                val id = draft.value?.placeId ?: return@withContext
                places.delete(id)
                draft.value = null
                dispatcher.dispatch()
            }
        }
    }

    /** Clears the draft and runs [block], which sets it; an earlier [block] that is still running is dropped. */
    private fun load(block: suspend () -> Unit) {
        loading?.cancel()
        draft.value = null
        val generation = ++loadGeneration
        loadingDraft.value = true
        loading =
            viewModelScope.launch {
                try {
                    block()
                } finally {
                    if (loadGeneration == generation) loadingDraft.value = false
                }
            }
    }

    private fun edit(change: (PlaceDraft) -> PlaceDraft) = draft.update { it?.let(change) }

    private fun flowState(
        draft: PlaceDraft?,
        loading: Boolean,
        days: List<GroupDay>,
        now: Instant,
        sources: List<SourceInfo>,
    ): PlaceFlowState {
        val source = sources.firstOrNull { it.id == draft?.sourceId }
        val groupId = draft?.groupId
        val lead = draft?.headsUpMinutes
        val preview =
            if (source != null && groupId != null) {
                val today = now.kyivDate()
                val stored = days.firstOrNull { it.sourceId == source.id && it.groupId == groupId && it.date == today }
                val possible = stored?.possible?.takeIf { source.announcesLate }.orEmpty()
                cards.dayView(DayLabel.TODAY, stored?.knownRanges, now, stored?.emergency == true, possible, source.announcesLate)
            } else {
                null
            }
        return PlaceFlowState(
            regions = regionOptions(sources),
            draft = draft,
            groups = source?.groups.orEmpty(),
            regionLine = source?.let { resources.getString(R.string.region_line, it.region, it.name) }.orEmpty(),
            groupPreview = preview,
            groupLine = groupLine(draft, source),
            headsUpText = lead?.let { resources.getString(R.string.minutes_short, it) }.orEmpty(),
            canDecrease = lead != null && lead > HEADS_UP_STEPS.first(),
            canIncrease = lead != null && lead < HEADS_UP_STEPS.last(),
            canSave = draft?.canSave == true,
            isNew = draft?.placeId == null,
            loading = loading,
        )
    }

    private fun groupLine(
        draft: PlaceDraft?,
        source: SourceInfo?,
    ): String {
        val sourceId = draft?.sourceId ?: return ""
        val groupId = draft.groupId ?: return ""
        return resources.getString(R.string.group_line, groupId, source?.name ?: sourceId)
    }
}
