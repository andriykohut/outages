package party.orlyk.outages

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.rememberNavBackStack
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.map
import party.orlyk.outages.data.ThemeMode
import party.orlyk.outages.ui.nav.Key
import party.orlyk.outages.ui.nav.OutagesNavDisplay
import party.orlyk.outages.ui.theme.DarkColors
import party.orlyk.outages.ui.theme.LightColors
import party.orlyk.outages.ui.theme.OutagesTheme

/**
 * The app's one activity. An intent that carries [EXTRA_PLACE_ID], as a notification's does, opens that place's
 * screen over the main screen: as the start of the back stack when it launches the activity, and in place of
 * whatever is open when the activity is already running.
 */
class MainActivity : ComponentActivity() {
    /** The place that a new intent asked for, kept until there is a back stack to open it on: the intent can come before the first composition. */
    private val placeToOpen = Channel<Long>(Channel.CONFLATED)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.placeId()?.let(placeToOpen::trySend)
    }

    override fun onStart() {
        super.onStart()
        (applicationContext as OutagesApp).graph.refreshScheduler.refreshNow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = (applicationContext as OutagesApp).graph
        val storedTheme = graph.settingsStore.settings.map { it.theme }
        setContent {
            val backStack = rememberNavBackStack(*listOfNotNull(Key.Main, intent.placeId()?.let(Key::Place)).toTypedArray())
            LaunchedEffect(backStack) {
                for (id in placeToOpen) {
                    backStack.removeAll { it != Key.Main }
                    backStack.add(Key.Place(id))
                }
            }

            // Nothing is drawn until the stored theme is read, so that the app does not start in the other one.
            val theme = storedTheme.collectAsStateWithLifecycle(initialValue = null).value ?: return@setContent
            val dark =
                when (theme) {
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK -> true
                }
            // The system bars' icons follow the app's theme, which the user may have set against the system's.
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LightColors.bg.toArgb(), DarkColors.bg.toArgb()) { dark },
                )
            }
            CompositionLocalProvider(LocalMetroViewModelFactory provides graph.viewModelFactory) {
                OutagesTheme(dark) { OutagesNavDisplay(backStack) }
            }
        }
    }

    companion object {
        /** The intent extra with the id, a `Long`, of the place to open. It is named as Android names intent extras. */
        @Suppress("ktlint:standard:property-naming")
        const val EXTRA_PLACE_ID = "placeId"
    }
}

internal fun Intent.placeId(): Long? =
    if ((flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0 || !hasExtra(MainActivity.EXTRA_PLACE_ID)) {
        null
    } else {
        getLongExtra(MainActivity.EXTRA_PLACE_ID, 0)
    }
