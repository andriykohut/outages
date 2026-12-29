package party.orlyk.outages.ui.nav

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** A screen on the back stack. The keys are serializable so that the stack outlives the process. */
@Serializable
sealed interface Key : NavKey {
    @Serializable
    data object Main : Key

    /** The screen of the saved place [placeId]. */
    @Serializable
    data class Place(
        val placeId: Long,
    ) : Key

    /** The history and statistics of the saved place [placeId]. */
    @Serializable
    data class History(
        val placeId: Long,
    ) : Key

    /** Step 1 of adding a place. */
    @Serializable
    data object Region : Key

    /** The groups of source [sourceId]: step 2 of adding a place, or a change of group from the editor. */
    @Serializable
    data class Group(
        val sourceId: String,
    ) : Key

    /** The editor of the place flow's draft, new or saved. */
    @Serializable
    data object Editor : Key

    @Serializable
    data object Settings : Key
}
