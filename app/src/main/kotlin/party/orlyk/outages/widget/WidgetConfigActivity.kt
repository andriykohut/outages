package party.orlyk.outages.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.R
import party.orlyk.outages.StoredTheme
import party.orlyk.outages.data.db.Place
import party.orlyk.outages.ui.components.AppBar
import party.orlyk.outages.ui.components.Line
import party.orlyk.outages.ui.components.LineCard
import party.orlyk.outages.ui.screens.Note
import party.orlyk.outages.ui.screens.ScreenFrame
import party.orlyk.outages.ui.theme.Glyph
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme

/**
 * Asks which saved place a widget shows: when the widget is added, and from Android 12 when the user reconfigures it.
 * A choice is stored in the widget's state, the widget is redrawn, and the activity returns `RESULT_OK`. Leaving
 * without a choice returns `RESULT_CANCELED`, on which the home screen drops a widget that is being added. Both
 * results carry the widget's [AppWidgetManager.EXTRA_APPWIDGET_ID], as the home screen expects.
 */
class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        setResult(RESULT_CANCELED, result)
        val glanceId = GlanceAppWidgetManager(this).getGlanceIdBy(intent)
        if (glanceId == null) {
            finish()
            return
        }
        val graph = (applicationContext as OutagesApp).graph
        val places = graph.placeRepository
        setContent {
            val saved by remember { places.observePlaces() }.collectAsStateWithLifecycle(initialValue = null)
            val shown by produceState<Long?>(null) {
                value =
                    PlaceWidget().getAppWidgetState<Preferences>(this@WidgetConfigActivity, glanceId)[PlaceIdKey]
            }
            StoredTheme(graph.settingsStore) {
                PlaceChoice(saved, shown, onBack = ::finish, onChoose = { choose(glanceId, it, result) })
            }
        }
    }

    private fun choose(
        glanceId: GlanceId,
        placeId: Long,
        result: Intent,
    ) {
        lifecycleScope.launch {
            updateAppWidgetState(this@WidgetConfigActivity, glanceId) { it[PlaceIdKey] = placeId }
            PlaceWidget().update(this@WidgetConfigActivity, glanceId)
            setResult(RESULT_OK, result)
            finish()
        }
    }
}

/**
 * The saved [places] in a card, each a row that chooses it; the place the widget [shown] already shows has a tick.
 * With no places it says to add one in the app first; while [places] is null they are still loading.
 */
@Composable
private fun PlaceChoice(
    places: List<Place>?,
    shown: Long?,
    onBack: () -> Unit,
    onChoose: (Long) -> Unit,
) {
    val colors = OutagesTheme.colors
    ScreenFrame(bar = { AppBar(stringResource(R.string.widget_config_title), onBack) }) {
        when {
            // Nothing shows while the places load, so that the note does not flash before them.
            places == null -> {}

            places.isEmpty() -> {
                Note(stringResource(R.string.widget_no_places), Modifier.padding(top = 10.dp))
            }

            else -> {
                LineCard(Modifier.padding(top = 12.dp)) {
                    val chosen = stringResource(R.string.widget_chosen)
                    for (place in places) {
                        Line(
                            title = place.name,
                            description = stringResource(R.string.group_pill, place.groupId),
                            onClick = { onChoose(place.id) },
                            trailing =
                                if (place.id == shown) {
                                    { Glyph(OutagesIcons.Tick, colors.ink, Modifier.semantics { contentDescription = chosen }) }
                                } else {
                                    null
                                },
                        )
                    }
                }
            }
        }
    }
}
