package party.orlyk.outages.ui.screens

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import party.orlyk.outages.R
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.db.SourceSync
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.place
import party.orlyk.outages.ui.state.MainUiState
import party.orlyk.outages.ui.state.PlaceCard
import party.orlyk.outages.ui.state.PlaceCardFactory
import party.orlyk.outages.ui.theme.OutagesTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Another order of the places on the main screen: by the dots of a card, and by the actions that stand in for them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "uk-w360dp-h780dp-xhdpi")
class MainScreenOrderTest {
    @get:Rule
    val compose = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val now = Instant.parse("2026-12-16T12:05:00Z")
    private val opened = mutableListOf<Long>()
    private val orders = mutableListOf<List<Long>>()
    private var places by mutableStateOf(emptyList<PlaceCard>())

    @Test
    fun aCardDraggedOverTheFirstOneBecomesTheFirst() {
        show("Дім", "Робота", "Дача")

        card("Дача").performTouchInput { dragDots(by = -600f) }

        compose.waitForIdle()
        assertEquals(listOf(listOf(3L, 1L, 2L)), orders)
        assertEquals(listOf("Дача", "Дім", "Робота"), fromTheTop("Дім", "Робота", "Дача"))
        assertTrue(height("Дача") > height("Дім"))
        assertEquals(emptyList(), opened)
    }

    @Test
    fun theFirstCardCanGoDownPastOnlyOneOther() {
        show("Дім", "Робота", "Дача")

        card("Дім").performTouchInput { dragDots(by = 100f) }

        compose.waitForIdle()
        assertEquals(listOf(listOf(2L, 1L, 3L)), orders)
    }

    @Test
    fun theOthersStepAsideBeforeTheDrop() {
        show("Дім", "Робота")
        val before = top("Дім")

        card("Робота").performTouchInput { grabDots(by = -400f) }
        compose.waitForIdle()

        assertTrue(top("Дім") > before)
        assertEquals(emptyList(), orders)
    }

    @Test
    fun aShortOrCancelledDragLeavesTheOrder() {
        show("Дім", "Робота")

        card("Робота").performTouchInput { dragDots(by = -20f) }
        compose.waitForIdle()
        card("Робота").performTouchInput {
            grabDots(by = -400f)
            cancel()
        }
        compose.waitForIdle()

        assertEquals(emptyList(), orders)
        assertEquals(listOf("Дім", "Робота"), fromTheTop("Дім", "Робота"))
    }

    @Test
    fun aCardCanBeDraggedAgain() {
        show("Дім", "Робота")

        card("Робота").performTouchInput { dragDots(by = -400f) }
        compose.waitForIdle()
        card("Дім").performTouchInput { dragDots(by = -400f) }
        compose.waitForIdle()

        assertEquals(listOf(listOf(2L, 1L), listOf(1L, 2L)), orders)
    }

    @Test
    fun aCardHeldAtTheEdgeScrollsToThePlacesOutOfSight() {
        show("Дім", "Робота", "Дача", "Батьки", "Гараж", "Офіс")
        card("Офіс").assertIsNotDisplayed()

        card("Дім").performTouchInput { grabDots(by = 660f) }
        compose.waitForIdle()

        card("Офіс").assertIsDisplayed()
        card("Дім").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf(listOf(2L, 3L, 4L, 5L, 6L, 1L)), orders)
    }

    @Test
    fun aCardThatHasScrolledTheListDownScrollsItBackUp() {
        show("Дім", "Робота", "Дача", "Батьки", "Гараж", "Офіс")
        val before = top("Дім")
        card("Дім").performTouchInput { grabDots(by = 660f) }
        compose.waitForIdle()

        compose.onRoot().performTouchInput { moveTo(Offset(width - 36.dp.toPx(), 20.dp.toPx())) }
        compose.waitForIdle()

        assertEquals(before, top("Дім"), absoluteTolerance = 1f)
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(emptyList(), orders)
    }

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp-xhdpi")
    fun aFingerThatOnlyTremblesAtTheEdgeDoesNotScroll() {
        show("Дім", "Робота", "Дача", "Батьки", "Гараж", "Офіс")
        val before = top("Батьки")

        card("Батьки").performTouchInput {
            down(dots())
            moveBy(Offset(0f, 1f))
        }
        compose.waitForIdle()

        assertEquals(before, top("Батьки"), absoluteTolerance = 1f)
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(emptyList(), orders)
    }

    @Test
    fun aLongNameInLargeTypeScrollsAtTheEdgeToo() {
        val name = "Квартира батьків на вулиці Шевченка 125а"
        show("Дім", name, "Дача", "Батьки", "Гараж", "Офіс", fontScale = 2f)
        val before = top("Дім")
        val dots = middleOfFirstRow(name)

        compose.onRoot().performTouchInput {
            down(Offset(width - 36.dp.toPx(), dots))
            repeat(10) { moveBy(Offset(0f, (height - 4.dp.toPx() - dots) / 10)) }
        }
        compose.waitForIdle()

        assertTrue(top("Дім") < before)
    }

    @Test
    fun aCardCanBeGrabbedWhileTheLastOneIsStillLanding() {
        show("Дім", "Робота", "Дача")
        compose.mainClock.autoAdvance = false

        card("Дача").performTouchInput { dragDots(by = -100f) }
        compose.mainClock.advanceTimeBy(48)
        card("Дім").performTouchInput { grabDots(by = 500f) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()

        assertEquals(listOf(listOf(1L, 3L, 2L), listOf(3L, 2L, 1L)), orders)
    }

    @Test
    fun anOrderThatIsSavedLateDoesNotEndTheNextDrag() {
        show("Дім", "Робота", "Дача", savesAtOnce = false)
        card("Дача").performTouchInput { dragDots(by = -100f) }
        compose.waitForIdle()

        card("Робота").performTouchInput { grabDots(by = -20f) }
        compose.waitForIdle()
        compose.runOnIdle { save(orders.last()) }
        compose.waitForIdle()
        compose.onRoot().performTouchInput {
            repeat(10) { moveBy(Offset(0f, -60.dp.toPx())) }
            up()
        }
        compose.waitForIdle()

        assertEquals(listOf(listOf(1L, 3L, 2L), listOf(2L, 1L, 3L)), orders)
    }

    @Test
    fun aDeletedPlaceEndsTheDrag() {
        show("Дім", "Робота", "Дача")
        card("Робота").performTouchInput { grabDots(by = -400f) }
        compose.waitForIdle()

        compose.runOnIdle { save(listOf(1L, 3L)) }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()

        assertEquals(emptyList(), orders)
        assertEquals(listOf("Дім", "Дача"), fromTheTop("Дім", "Дача"))
    }

    @Test
    fun theRestOfACardStillOpensIt() {
        show("Дім", "Робота")

        card("Робота").performClick()

        assertEquals(listOf(2L), opened)
    }

    @Test
    fun aLonePlaceHasNoDots() {
        show("Дім")

        card("Дім").performTouchInput { dragDots(by = 0f) }
        compose.waitForIdle()

        assertEquals(listOf(1L), opened)
        assertEquals(emptyList(), actions("Дім"))
    }

    @Test
    fun actionsMoveACardByOne() {
        show("Дім", "Робота", "Дача")
        val up = resources.getString(R.string.move_up)
        val down = resources.getString(R.string.move_down)

        assertEquals(listOf(down), actions("Дім"))
        assertEquals(listOf(up, down), actions("Робота"))
        assertEquals(listOf(up), actions("Дача"))
        act("Дача", up)
        act("Дім", down)

        assertEquals(listOf(listOf(1L, 3L, 2L), listOf(3L, 1L, 2L)), orders)
    }

    /** Shows places with the ids from 1 on. A new order comes back from [save], which has to be called unless it [savesAtOnce]. */
    private fun show(
        vararg names: String,
        fontScale: Float = 1f,
        savesAtOnce: Boolean = true,
    ) {
        places =
            names.mapIndexed { index, name ->
                PlaceCardFactory(resources).card(
                    PlaceDays(place(index + 1L, name, "3.1"), if (index == 0) HOME_TODAY else WORK_TODAY, null),
                    SourceSync("loe", checkedAt = now),
                    now,
                    SourceList.BuiltIn,
                )
            }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                OutagesTheme(dark = false) {
                    MainScreen(
                        MainUiState("Середа, 16 грудня", emptyList(), places, loaded = true, nowMinute = 845, nowLabel = "14:05"),
                        onPlace = { opened += it },
                        onReorder = { ids ->
                            orders += ids
                            if (savesAtOnce) save(ids)
                        },
                        onAddPlace = {},
                        onSettings = {},
                    )
                }
            }
        }
    }

    /** Leaves the places that [ids] name, in their order, as if they had been read from the database. */
    private fun save(ids: List<Long>) {
        places = ids.map { id -> places.first { it.placeId == id } }
    }

    private fun card(name: String): SemanticsNodeInteraction = compose.onNode(hasText(name) and hasClickAction())

    private fun top(name: String): Float = card(name).fetchSemanticsNode().positionInRoot.y

    private fun height(name: String): Int = card(name).fetchSemanticsNode().size.height

    private fun fromTheTop(vararg names: String): List<String> = names.sortedBy(::top)

    private fun actions(name: String) = customActions(name).map { it.label }

    private fun act(
        name: String,
        label: String,
    ) {
        compose.runOnIdle { customActions(name).single { it.label == label }.action() }
        compose.waitForIdle()
    }

    private fun customActions(name: String) =
        card(name)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()

    /** The middle of the card [name]'s first row, where its dots are, from the top of the screen. The scale follows the row. */
    private fun middleOfFirstRow(name: String): Float {
        val top = top(name)
        val scaleTop =
            compose
                .onAllNodes(hasContentDescription("", substring = true), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .map { it.positionInRoot.y }
                .filter { it > top }
                .min()
        return (top + scaleTop) / 2
    }

    private fun TouchInjectionScope.dots() = Offset(width - 22.dp.toPx(), 30.dp.toPx())

    /** Puts a finger on the dots of this card and moves it by [by] dp down, or up if it is negative. */
    private fun TouchInjectionScope.grabDots(by: Float) {
        down(dots())
        repeat(10) { moveBy(Offset(0f, (by / 10).dp.toPx())) }
    }

    private fun TouchInjectionScope.dragDots(by: Float) {
        grabDots(by)
        up()
    }
}
