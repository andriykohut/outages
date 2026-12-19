package party.orlyk.outages.widget

import android.app.Application
import androidx.glance.appwidget.updateAll
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.ChangeListener

/**
 * Redraws every place widget after any change: a schedule, a place's name or group, or a deleted place, which its
 * widgets then report.
 *
 * It only asks Glance to update: Glance queues each widget's composition with WorkManager, or passes the update to
 * the composition that is already running, and waits for neither, so this finishes in bounded time even where the
 * caller cannot cancel it.
 */
@Inject
@ContributesIntoSet(AppScope::class)
class WidgetUpdater(
    private val application: Application,
) : ChangeListener {
    override suspend fun onChange(changes: List<AppliedChange>) = PlaceWidget().updateAll(application)
}
