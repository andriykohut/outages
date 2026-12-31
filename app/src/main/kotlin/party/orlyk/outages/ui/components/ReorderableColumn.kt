package party.orlyk.outages.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.node.Ref
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** How near the finger that drags an item comes to the top or the bottom of the screen before the screen scrolls. */
private val ScrollEdge = 72.dp

/** How far the screen scrolls in a second under an item that is held at its edge. */
private val ScrollSpeed = 600.dp

/**
 * A column of the items that [ids] name, in which a handle drags an item to another place. While an item is dragged the
 * layout stands still: the item follows the finger, and the others step aside. When it is dropped [onReorder] gets the
 * new order to save, and the items take it without waiting for [ids] to have it.
 *
 * [scroll] is the state of the scrolling column that this one stands in directly. It scrolls while an item is held near
 * the top or the bottom of the screen.
 *
 * [item] draws the item of an id. It gets its index among the items and the modifier that makes a handle, which is null
 * for an item that has no others to be dragged past.
 */
@Composable
fun ReorderableColumn(
    ids: List<Long>,
    onReorder: (List<Long>) -> Unit,
    scroll: ScrollState,
    item: @Composable (id: Long, index: Int, handle: Modifier?) -> Unit,
) {
    val save by rememberUpdatedState(onReorder)
    val scope = rememberCoroutineScope()
    val column = remember { Ref<LayoutCoordinates>() }
    val items = remember { Reordering(ids) }
    items.follow(ids)
    Column(Modifier.onPlaced { column.value = it }) {
        items.order.forEachIndexed { index, id ->
            key(id) {
                val isDragged = items.dragged == id
                // The layout takes a new order in one step, so what an item had stepped aside for it is gone at once.
                val aside by key(items.order) { animateFloatAsState(if (isDragged) 0f else items.shift(id)) }
                val grip = remember { Ref<LayoutCoordinates>() }
                val handle =
                    Modifier
                        .onPlaced { grip.value = it }
                        .pointerInput(items) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                val content = column.value ?: return@awaitEachGesture
                                val inContent = content.positionInParent() + content.localPositionOf(grip.value!!, down.position)
                                if (!items.grab(id, inContent.y - scroll.value)) return@awaitEachGesture
                                val scrolling =
                                    scope.launch {
                                        items.scrollAtEdges(
                                            scroll,
                                            ScrollEdge.toPx(),
                                            viewConfiguration.touchSlop,
                                            ScrollSpeed.toPx(),
                                        )
                                    }
                                var isDropped = false
                                try {
                                    isDropped =
                                        drag(down.id) {
                                            items.pull(it.positionChange().y)
                                            it.consume()
                                        }
                                } finally {
                                    scrolling.cancel()
                                    if (isDropped) items.drop(scope, save) else items.giveUp(scope)
                                }
                            }
                        }
                Box(
                    Modifier
                        .onSizeChanged { items.heights[id] = it.height }
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer { translationY = if (items.dragged == id) items.offset else aside },
                ) {
                    item(id, index, handle.takeIf { ids.size > 1 })
                }
            }
        }
    }
}

/** The order of the items, at first [ids], and the drag that is changing it, if there is one. All lengths are in pixels. */
@Stable
private class Reordering(
    ids: List<Long>,
) {
    /** The order in which the items are laid out. A drag does not change it before the dropped item has landed. */
    var order by mutableStateOf(ids)
        private set

    /** The item that a finger holds, or that is on its way from the finger to its place. */
    var dragged by mutableStateOf<Long?>(null)
        private set

    /** How high each item is laid out. */
    val heights = mutableStateMapOf<Long, Int>()

    /** How far the dragged item was pulled, also past the ends of the column. */
    private var pulled by mutableFloatStateOf(0f)

    /** Where the finger is on the screen, and the highest and the lowest that it has been in this drag. */
    private var finger by mutableFloatStateOf(0f)
    private var highest = 0f
    private var lowest = 0f

    /** The order that a dropped item is on its way to, and the animation that takes it there. */
    private var landing: List<Long>? = null
    private var flight: Job? = null

    private var followed = ids

    /** How far the dragged item is from where it is laid out: it follows the finger, but stays in the column. */
    val offset: Float
        get() {
            val id = dragged ?: return 0f
            val top = top(id, order)
            return pulled.coerceIn(-top, order.sumOf(::height) - top - height(id))
        }

    /** The order that a drop would leave: the dragged item goes past each item whose middle its nearer edge has crossed. */
    private val next: List<Long> by derivedStateOf {
        val id = dragged ?: return@derivedStateOf order
        val top = top(id, order) + offset
        val bottom = top + height(id)
        val index = order.indexOf(id)
        val (before, after) =
            (order - id).partition { other ->
                val middle = top(other, order) + height(other) / 2f
                if (order.indexOf(other) < index) middle <= top else middle < bottom
            }
        before + id + after
    }

    /** How far the item [id] is laid out from where a drop would leave it. */
    fun shift(id: Long): Float = shift(id, next)

    /**
     * Takes [ids] when they have changed. A drag goes on when they are only in another order: that is the one the drop
     * before it saved.
     */
    fun follow(ids: List<Long>) {
        if (ids == followed) return
        followed = ids
        if (dragged == null || ids.toSet() != order.toSet()) settle(ids)
    }

    /**
     * Begins to drag the item [id] with a finger that is at [finger] on the screen. An item that is still on its way to
     * its place gets there at once. Returns false if another finger already drags an item.
     */
    fun grab(
        id: Long,
        finger: Float,
    ): Boolean {
        if (dragged != null) settle(landing ?: return false)
        dragged = id
        this.finger = finger
        highest = finger
        lowest = finger
        return true
    }

    /** Moves the dragged item with the finger. */
    fun pull(by: Float) {
        pulled += by
        highest = minOf(highest, finger + by)
        lowest = maxOf(lowest, finger + by)
        finger += by
    }

    /** Lets the item go to its new place, and passes the order to [save] if it is another one. */
    fun drop(
        scope: CoroutineScope,
        save: (List<Long>) -> Unit,
    ) {
        val dropped = next
        if (dropped != order) save(dropped)
        land(dropped, scope)
    }

    /** Lets the item go back to where it was. */
    fun giveUp(scope: CoroutineScope) = land(order, scope)

    private fun land(
        order: List<Long>,
        scope: CoroutineScope,
    ) {
        val id = dragged ?: return
        landing = order
        flight =
            scope.launch {
                animate(offset, shift(id, order)) { value, _ -> pulled = value }
                settle(order)
            }
    }

    /** Ends the drag, wherever the item is, with the items in [order]. */
    private fun settle(order: List<Long>) {
        flight?.cancel()
        flight = null
        landing = null
        this.order = order
        dragged = null
        pulled = 0f
    }

    /**
     * Scrolls [scroll] by [speed] while the finger is within [edge] of the top or the bottom of the screen, until it is
     * cancelled. The item stays under the finger. A finger that grabbed the item there first has to move further towards
     * that side by more than [slop], so that a drag away from it does not begin with a scroll.
     */
    suspend fun scrollAtEdges(
        scroll: ScrollState,
        edge: Float,
        slop: Float,
        speed: Float,
    ) {
        snapshotFlow {
            when {
                finger < edge && finger < lowest - slop && scroll.canScrollBackward -> -speed
                finger > scroll.viewportSize - edge && finger > highest + slop && scroll.canScrollForward -> speed
                else -> 0f
            }
        }.collectLatest { velocity ->
            if (velocity == 0f) return@collectLatest
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                pulled += scroll.scrollBy(velocity * (now - last) / 1_000_000_000)
                last = now
            }
        }
    }

    private fun height(id: Long): Int = heights[id] ?: 0

    private fun top(
        id: Long,
        order: List<Long>,
    ): Float = order.takeWhile { it != id }.sumOf(::height).toFloat()

    /** How far the item [id] is laid out from where it would be in [order]. */
    private fun shift(
        id: Long,
        order: List<Long>,
    ): Float = top(id, order) - top(id, this.order)
}
