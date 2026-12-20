package party.orlyk.outages.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import party.orlyk.outages.ui.theme.LightColors
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "uk-w380dp-h780dp-xhdpi")
class FocusRingTest {
    @get:Rule
    val compose = createComposeRule()

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = true
        }

    @Test
    fun focusRingDrawsInkOutlineWhenFocusedAndNothingAtRest() {
        val requester = FocusRequester()
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides keyboardMode) {
                OutagesTheme(dark = false) {
                    Box(Modifier.background(OutagesTheme.colors.bg).padding(24.dp)) {
                        KeyButton("Скасувати", onClick = {}, Modifier.focusRequester(requester).testTag("key"))
                    }
                }
            }
        }

        val unfocused = compose.onRoot().captureToImage().toPixelMap()
        compose.runOnIdle { requester.requestFocus() }
        compose.onNodeWithTag("key").assertIsFocused()
        val focused = compose.onRoot().captureToImage().toPixelMap()

        var newlyPaintedInk = 0
        for (y in 0 until focused.height) {
            for (x in 0 until focused.width) {
                if (focused[x, y] == LightColors.ink && unfocused[x, y] != LightColors.ink) {
                    newlyPaintedInk++
                }
            }
        }
        assertTrue(newlyPaintedInk > 100, "Expected focus ring to paint ink pixels, got $newlyPaintedInk")
    }

    @Test
    fun interactiveControlsAcceptFocusWithoutError() {
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides keyboardMode) {
                OutagesTheme(dark = false) {
                    Column(
                        Modifier.background(OutagesTheme.colors.bg).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PrimaryKey("Додати", onClick = {}, Modifier.fillMaxWidth().testTag("primary"))
                        KeyButton("Скасувати", onClick = {}, Modifier.testTag("key"))
                        PillButton("Готово", onClick = {}, Modifier.testTag("pill"))
                        RoundIconButton(OutagesIcons.Back, "Назад", onClick = {}, Modifier.testTag("round"))
                        GroupKey("3.1", selected = false, onClick = {}, Modifier.testTag("group"))
                        ToggleSwitch(checked = true, onCheckedChange = {}, Modifier.testTag("switch"))
                        TimeChip("23:00", onClick = {}, Modifier.testTag("chip"))
                        PlaceCardSurface(onClick = {}, Modifier.fillMaxWidth().testTag("card")) {
                            BasicText("Дім")
                        }
                        InsetRow("Категорії", null, onClick = {}, Modifier.fillMaxWidth().testTag("inset"))
                        LineCard(Modifier.fillMaxWidth()) {
                            SwitchLine("Сповіщення", checked = true, onCheckedChange = {}, Modifier.testTag("switchLine"))
                        }
                        SegmentedTabs(listOf("А", "Б"), selected = 0, onSelect = {}, Modifier.fillMaxWidth())
                    }
                }
            }
        }

        val tags = listOf("primary", "key", "pill", "round", "group", "switch", "chip", "card", "inset", "switchLine")
        for (tag in tags) {
            compose.onNodeWithTag(tag).requestFocus().assertIsFocused()
        }
        assertEquals(tags.size, tags.toSet().size)
    }
}
