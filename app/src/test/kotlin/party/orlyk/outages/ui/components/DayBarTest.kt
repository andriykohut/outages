package party.orlyk.outages.ui.components

import android.content.Context
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlinx.datetime.LocalTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import party.orlyk.outages.R
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.ui.theme.DarkColors
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Native graphics measure text as a device does, which the tests of layout depend on.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DayBarTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun exposesSpokenDescription() {
        val spoken = "Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00"
        compose.setContent {
            OutagesTheme { DayBar(HOME_TODAY, nowMinute = 845, contentDescription = spoken) }
        }

        compose.onNodeWithContentDescription(spoken).assertExists()
    }

    @Test
    fun decorativeWithoutDescription() {
        compose.setContent {
            OutagesTheme { DayBar(HOME_TODAY, nowMinute = 845, contentDescription = null, nowLabel = "14:05") }
        }

        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)).assertCountEquals(0)
    }

    @Test
    fun reservesRoomAboveTheScaleOnlyForWhatItShows() {
        compose.setContent {
            OutagesTheme {
                Column {
                    DayBar(HOME_TODAY, nowMinute = 845, contentDescription = "labelled", nowLabel = "14:05")
                    DayBar(HOME_TODAY, nowMinute = 845, contentDescription = "needle")
                    DayBar(HOME_TODAY, nowMinute = null, contentDescription = "bare")
                    DayBar(HOME_TODAY, nowMinute = 845, contentDescription = "slim", slim = true)
                }
            }
        }

        compose.onNodeWithContentDescription("labelled").assertHeightIsEqualTo(61.dp)
        compose.onNodeWithContentDescription("needle").assertHeightIsEqualTo(46.dp)
        compose.onNodeWithContentDescription("bare").assertHeightIsEqualTo(39.dp)
        compose.onNodeWithContentDescription("slim").assertHeightIsEqualTo(21.dp)
    }

    @Test
    fun switchExposesToggleState() {
        var changedTo: Boolean? = null
        compose.setContent {
            OutagesTheme { ToggleSwitch(checked = true, onCheckedChange = { changedTo = it }) }
        }

        compose
            .onNode(isToggleable())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus))
            .assertIsOn()
            .performClick()

        assertEquals(false, changedTo)
    }

    @Test
    fun selectedGroupKeyIsSelected() {
        compose.setContent {
            OutagesTheme { GroupKey("3.1", selected = true, onClick = {}) }
        }

        compose.onNodeWithText("3.1").assertIsSelected()
    }

    @Test
    fun timePickerWrapsAndStepsMinutesByFive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var confirmed: LocalTime? = null
        compose.setContent {
            OutagesTheme { TimePickerDialog(LocalTime(23, 58), "Quiet hours start", onConfirm = { confirmed = it }, onDismiss = {}) }
        }

        compose.onNodeWithContentDescription(context.getString(R.string.time_minute_up)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.time_minute_up)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.time_hour_up)).performClick()
        compose.onNodeWithText(context.getString(R.string.dialog_done)).performClick()

        assertEquals(LocalTime(0, 5), confirmed)
    }

    @Test
    fun timePickerStepsDownToTheFiveBelow() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var confirmed: LocalTime? = null
        compose.setContent {
            OutagesTheme { TimePickerDialog(LocalTime(0, 3), "Quiet hours start", onConfirm = { confirmed = it }, onDismiss = {}) }
        }

        compose.onNodeWithContentDescription(context.getString(R.string.time_minute_down)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.time_minute_down)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.time_hour_down)).performClick()
        compose.onNodeWithText(context.getString(R.string.dialog_done)).performClick()

        assertEquals(LocalTime(23, 55), confirmed)
    }

    @Test
    fun insetFieldReportsWhatIsTyped() {
        val reported = mutableListOf<String>()
        compose.setContent {
            OutagesTheme { InsetField("Name", "Home", onValueChange = { reported += it }) }
        }

        compose.onNode(hasSetTextAction()).performTextReplacement("Work")

        compose.runOnIdle { assertEquals(listOf("Work"), reported) }
    }

    @Test
    fun insetFieldTakesNoMoreThanItsLongestText() {
        val reported = mutableListOf<String>()
        compose.setContent {
            OutagesTheme { InsetField("Name", "Home", onValueChange = { reported += it }, maxLength = 5) }
        }

        compose.onNode(hasSetTextAction()).performTextInput("stead")
        compose.onNode(hasSetTextAction()).assertTextContains("Homes")
        compose.onNode(hasSetTextAction()).performTextInputSelection(TextRange(0))
        compose.onNode(hasSetTextAction()).performTextInput("X")

        compose.onNode(hasSetTextAction()).assertTextContains("Homes")
        compose.runOnIdle { assertEquals(listOf("Homes"), reported) }
    }

    @Test
    fun insetFieldLeavesNoHalfOfAnEmojiAtItsLongestText() {
        compose.setContent {
            OutagesTheme { InsetField("Name", "Home", onValueChange = {}, maxLength = 6) }
        }

        compose.onNode(hasSetTextAction()).performTextInputSelection(TextRange(0))
        compose.onNode(hasSetTextAction()).performTextInput("a🏠")
        compose.onNode(hasSetTextAction()).assertTextContains("aHome")
        compose.onNode(hasSetTextAction()).performTextInputSelection(TextRange(5))
        compose.onNode(hasSetTextAction()).performTextInput("🏠")

        compose.onNode(hasSetTextAction()).assertTextContains("aHome")
    }

    @Test
    fun stepperTellsAScreenReaderItsNewValue() {
        compose.setContent {
            OutagesTheme { Stepper("30 min", onDecrease = {}, onIncrease = {}, canDecrease = true, canIncrease = true, "less", "more") }
        }

        compose.onNodeWithText("30 min").assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun insetFieldIsReadWithItsLabel() {
        compose.setContent {
            OutagesTheme { InsetField("Name", "Home", onValueChange = {}) }
        }

        compose.onNode(hasSetTextAction()).assertTextContains("Name")
    }

    @Test
    fun insetFieldTakesAValueSetFromOutside() {
        var value by mutableStateOf("Home")
        compose.setContent {
            OutagesTheme { InsetField("Name", value, onValueChange = {}) }
        }

        value = "Work"

        compose.onNode(hasSetTextAction()).assertTextContains("Work")
    }

    @Test
    fun appBarSendsWhatFollowsASpacerToTheFarEnd() {
        compose.setContent {
            OutagesTheme {
                AppBar("Home", onBack = {}, Modifier.width(300.dp)) {
                    Spacer(Modifier.weight(1f))
                    RoundIconButton(OutagesIcons.Edit, "Edit", onClick = {})
                }
            }
        }

        compose.onNodeWithContentDescription("Edit").assertLeftPositionInRootIsEqualTo(258.dp)
    }

    @Test
    fun appBarCutsALongTitleBeforeItsTrailingKeys() {
        compose.setContent {
            OutagesTheme {
                AppBar("A place whose name is far too long for the bar", onBack = {}, Modifier.width(300.dp)) {
                    GroupPill("3.1")
                    Spacer(Modifier.weight(1f))
                    RoundIconButton(OutagesIcons.Edit, "Edit", onClick = {})
                }
            }
        }

        compose.onNodeWithContentDescription("Edit").assertWidthIsEqualTo(40.dp).assertLeftPositionInRootIsEqualTo(258.dp)
        compose.onNodeWithText("3.1").assertIsDisplayed()
    }

    @Test
    fun themeGivesTextSelectionItsInk() {
        var selection: TextSelectionColors? = null
        compose.setContent {
            OutagesTheme(dark = true) { selection = LocalTextSelectionColors.current }
        }

        compose.runOnIdle { assertEquals(DarkColors.ink, selection?.handleColor) }
    }

    @Test
    fun tabsShrinkIntoATrackTooNarrowForTheirLabels() {
        compose.setContent {
            OutagesTheme {
                SegmentedTabs(
                    listOf("Schedule changes", "Statistics", "Something else"),
                    selected = 0,
                    onSelect = {},
                    Modifier.width(200.dp),
                )
            }
        }

        val lastTab = compose.onNodeWithText("Something else").getUnclippedBoundsInRoot()
        assertTrue(lastTab.right <= 196.dp, "the last tab ends at ${lastTab.right}, outside the 4 dp rim of a 200 dp track")
    }

    @Test
    fun lineIsAtLeast58DpTallWithItsPaddingInside() {
        compose.setContent {
            OutagesTheme {
                Column {
                    Column(Modifier.testTag("short")) { Line("Group") }
                    Column(Modifier.testTag("tall")) { Line("Group", trailing = { Spacer(Modifier.size(60.dp)) }) }
                    SwitchLine("Notify", checked = false, onCheckedChange = {}, Modifier.testTag("switch"))
                }
            }
        }

        compose.onNodeWithTag("short").assertHeightIsEqualTo(58.dp)
        compose.onNodeWithTag("tall").assertHeightIsEqualTo(80.dp)
        compose.onNodeWithTag("switch").assertHeightIsEqualTo(58.dp)
    }

    @Test
    fun appBarIs56DpTallWithItsTopPaddingInside() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.setContent {
            OutagesTheme { AppBar("Home", onBack = {}, Modifier.testTag("bar")) }
        }

        compose.onNodeWithTag("bar").assertHeightIsEqualTo(56.dp)
        compose.onNodeWithContentDescription(context.getString(R.string.back)).assertTopPositionInRootIsEqualTo(11.dp)
    }

    @Test
    fun switchLineIsOneSwitchToAccessibilityServices() {
        var changedTo: Boolean? = null
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            OutagesTheme { SwitchLine("Notify about changes", checked = true, onCheckedChange = { changedTo = it }) }
        }

        val infos = accessibilityInfos(view)
        val stops = infos.filterValues { it.isScreenReaderFocusable || it.isFocusable || it.isClickable || it.isCheckable }
        assertEquals(1, stops.size, "a screen reader stops at ${stops.values.map { "${it.className} checkable=${it.isCheckable}" }}")
        val (rowId, row) = stops.entries.single()
        assertTrue(
            row.isCheckable && row.checked == AccessibilityNodeInfo.CHECKED_STATE_TRUE && row.isClickable,
            "the row is not a toggle that is on",
        )
        val title = compose.onNodeWithText("Notify about changes", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals("Notify about changes", infos[title.id]?.text?.toString())
        assertEquals(rowId, title.parent?.id, "the title is not read with the row")

        view.accessibilityNodeProvider.performAction(rowId, AccessibilityNodeInfo.ACTION_CLICK, null)

        compose.runOnIdle { assertEquals(false, changedTo) }
    }

    @Test
    fun switchLineTogglesWhenItsTitleIsTapped() {
        var changedTo: Boolean? = null
        compose.setContent {
            OutagesTheme { SwitchLine("Notify about changes", checked = true, onCheckedChange = { changedTo = it }) }
        }

        compose.onNodeWithText("Notify about changes", useUnmergedTree = true).performClick()

        assertEquals(false, changedTo)
    }

    @Test
    fun switchWithoutACallbackIsOnlyDrawn() {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            OutagesTheme { ToggleSwitch(checked = true, onCheckedChange = null) }
        }

        compose.onAllNodes(isToggleable() or hasClickAction(), useUnmergedTree = true).assertCountEquals(0)
        assertEquals(emptySet(), accessibilityInfos(view).filterValues { it.isImportantForAccessibility }.keys)
    }

    /** What accessibility services are given for each semantics node, by node id. */
    private fun accessibilityInfos(view: View): Map<Int, AccessibilityNodeInfo> {
        compose.waitForIdle()
        val provider = view.accessibilityNodeProvider
        return compose
            .onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .mapNotNull { node -> provider.createAccessibilityNodeInfo(node.id)?.let { node.id to it } }
            .toMap()
    }
}
