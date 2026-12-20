package party.orlyk.outages.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

internal val LocalColors = staticCompositionLocalOf { LightColors }

/**
 * Provides direction A's tokens to [content]: porcelain, or graphite when [dark]. The palette is
 * fixed and never follows the wallpaper, because the paired shadows only work on their own surface.
 * Text selection inside [content] takes its handles and highlight from the ink.
 */
@Composable
fun OutagesTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (dark) DarkColors else LightColors
    CompositionLocalProvider(
        LocalColors provides colors,
        LocalTextSelectionColors provides TextSelectionColors(handleColor = colors.ink, backgroundColor = colors.ink.copy(alpha = 0.25f)),
        content = content,
    )
}

/** The tokens of the enclosing [OutagesTheme]; outside one, the light theme's. */
object OutagesTheme {
    val colors: OutagesColors
        @Composable
        @ReadOnlyComposable
        get() = LocalColors.current

    val type: OutagesType
        @Composable
        @ReadOnlyComposable
        get() = Type
}
