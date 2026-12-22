package party.orlyk.outages.ui.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.datetime.LocalTime
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import party.orlyk.outages.R
import party.orlyk.outages.ui.nav.ExactAlarmsDialog
import party.orlyk.outages.ui.theme.OutagesTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The dialogs on a phone 360 dp wide, in Ukrainian, at the font scales of Android's settings up to the largest, 2.
 *
 * A dialog is a window of its own and takes its font scale from the system, not from the screen under it. So each
 * dialog is shown by an activity that starts after the scale is set. The goldens, `*Dialog_font*`, are the whole
 * screen with the dialog over the theme's dimmed surface, at 2 px per dp.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "uk-w360dp-h780dp-xhdpi")
class DialogsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private var scenario: ActivityScenario<ComponentActivity>? = null

    private val allow = context.getString(R.string.exact_alarms_allow)
    private val later = context.getString(R.string.exact_alarms_later)
    private val delete = context.getString(R.string.delete_confirm)
    private val cancel = context.getString(R.string.dialog_cancel)
    private val done = context.getString(R.string.dialog_done)

    @After
    fun close() {
        scenario?.close()
    }

    @Test
    fun keyLabelsStayOnOneLineAtEveryFontScale() {
        val broken = mutableListOf<String>()
        for (fontScale in listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)) {
            for ((dialog, keys) in listOf(
                alarmsDialog to listOf(allow, later),
                deleteDialog to listOf(delete, cancel),
                timeDialog to listOf(done, cancel),
            )) {
                show(fontScale, content = dialog)
                broken += keys.filter { textLayout(it).run { lineCount > 1 || didOverflowHeight } }.map { "$it ×$fontScale" }
            }
        }
        assertEquals(emptyList(), broken)
    }

    @Test
    fun keysStandSideBySideWhileTheirLabelsFit() {
        show(fontScale = 1f, content = alarmsDialog)

        val dismissKey = compose.onNodeWithText(later).getBoundsInRoot()
        val confirmKey = compose.onNodeWithText(allow).getBoundsInRoot()
        assertEquals(dismissKey.top, confirmKey.top)
        assertTrue(dismissKey.right < confirmKey.left)
    }

    @Test
    fun keysStackUnderThePrimaryOneWhenALabelDoesNotFit() {
        show(fontScale = 1.3f, content = alarmsDialog)

        val dismissKey = compose.onNodeWithText(later).getBoundsInRoot()
        val confirmKey = compose.onNodeWithText(allow).getBoundsInRoot()
        assertTrue(confirmKey.bottom < dismissKey.top)
        assertEquals(confirmKey.left, dismissKey.left)
        assertEquals(confirmKey.right, dismissKey.right)
    }

    @Test
    @Config(qualifiers = "uk-w640dp-h360dp-xhdpi")
    fun dialogTallerThanTheScreenScrollsToItsKeys() {
        for ((dialog, key) in listOf(alarmsDialog to later, timeDialog to cancel)) {
            show(fontScale = 2f, content = dialog)

            compose.onNodeWithText(key).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun timeReadoutHoldsItsDigitsAtTheLargestFontScale() {
        show(fontScale = 2f, content = timeDialog)

        for (digits in listOf("23", "00")) {
            assertEquals(false, textLayout(digits).run { didOverflowHeight || multiParagraph.didExceedMaxLines || lineCount > 1 }, digits)
        }
        // The two readouts still stand in one row inside the dialog.
        val hours = compose.onNodeWithText("23").getBoundsInRoot()
        val minutes = compose.onNodeWithText("00").getBoundsInRoot()
        assertEquals(hours.top, minutes.top)
        assertTrue(hours.right < minutes.left)
    }

    @Test
    fun exactAlarmsDialog_font130() = shoot("exactAlarmsDialog_font130", fontScale = 1.3f, alarmsDialog)

    @Test
    fun exactAlarmsDialog_font200() = shoot("exactAlarmsDialog_font200", fontScale = 2f, alarmsDialog)

    @Test
    fun confirmDialog_font130() = shoot("confirmDialog_font130", fontScale = 1.3f, deleteDialog)

    @Test
    fun confirmDialog_font200() = shoot("confirmDialog_font200", fontScale = 2f, deleteDialog)

    @Test
    fun timePickerDialog_font130() = shoot("timePickerDialog_font130", fontScale = 1.3f, timeDialog)

    @Test
    fun timePickerDialog_font200() = shoot("timePickerDialog_font200", fontScale = 2f, timeDialog)

    private val alarmsDialog: @Composable () -> Unit = { ExactAlarmsDialog(onAllow = {}, onDismiss = {}) }

    private val deleteDialog: @Composable () -> Unit = {
        ConfirmDialog(
            title = context.getString(R.string.delete_place_title, "Дім"),
            text = context.getString(R.string.delete_place_text),
            confirm = delete,
            dismiss = cancel,
            onConfirm = {},
            onDismiss = {},
        )
    }

    private val timeDialog: @Composable () -> Unit = {
        TimePickerDialog(LocalTime(23, 0), context.getString(R.string.quiet_start_title), onConfirm = {}, onDismiss = {})
    }

    /** Shows [content] over the theme's surface, in an activity that starts at [fontScale]. */
    private fun show(
        fontScale: Float,
        dark: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        scenario?.close()
        RuntimeEnvironment.setFontScale(fontScale)
        scenario =
            ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
                activity.setContent {
                    OutagesTheme(dark) {
                        Box(Modifier.background(OutagesTheme.colors.bg).fillMaxSize())
                        content()
                    }
                }
            }
        compose.waitForIdle()
    }

    /** Records or verifies `<name>_light.png` and `<name>_dark.png`: the dialog [content] at [fontScale]. */
    private fun shoot(
        name: String,
        fontScale: Float,
        content: @Composable () -> Unit,
    ) {
        for ((theme, dark) in listOf("light" to false, "dark" to true)) {
            show(fontScale, dark, content)
            compose.onNode(isDialog()).captureRoboImage("src/test/screenshots/${name}_$theme.png")
        }
    }

    /** How the text node that reads [text] laid its text out. */
    private fun textLayout(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { check(it(layouts)) }
        return layouts.single()
    }
}
