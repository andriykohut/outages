package party.orlyk.outages

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.ThemeMode
import party.orlyk.outages.ui.theme.DarkColors
import party.orlyk.outages.ui.theme.LightColors
import party.orlyk.outages.ui.theme.OutagesTheme

/**
 * Shows [content] in the theme that the user chose in [settings], with the icons of this activity's system bars to
 * match. Nothing is drawn until the choice is read, so that a screen does not start in the other theme.
 */
@Composable
internal fun ComponentActivity.StoredTheme(
    settings: SettingsStore,
    content: @Composable () -> Unit,
) {
    val stored = remember(settings) { settings.settings.map { it.theme } }
    val theme = stored.collectAsStateWithLifecycle(initialValue = null).value ?: return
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
    OutagesTheme(dark, content)
}
