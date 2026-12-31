package party.orlyk.outages.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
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
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** How near the top edge of a dragged item comes to the top of the screen before the screen scrolls up. */
private val ScrollUpEdge = 24.dp

/** The same for the bottom of the screen. It is deeper, because the finger holds an item below the item's top edge. */
private val ScrollDownEdge = 120.dp

/** How far the screen scrolls in a second under an item that is held at its edge. */
private val ScrollSpeed = 600.dp

/**
 * A column of the items that [ids] name, in which a handle drags an item to another place. While an item is dragged the
 * layout stands still: the item follows the finger, and the others step aside. Once it is dropped the items take the new
 * order, without waiting for [ids] to have it, and [onReorder] gets that order to save.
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
    val heights = remember { mutableStateMapOf<Long, Int>() }
    var columnTop by remember { mutableFloatStateOf(0f) }
    val items = remember(ids) { Reordering(ids, heights) }
    Column(Modifier.onPlaced { columnTop = it.positionInParent().y }) {
        items.order.forEachIndexed { index, id ->
            key(id) {
                val isDragged = items.dragged == id
                val aside by animateFloatAsState(
                    if (isDragged) 0f else items.shift(id),
                    if (items.dragged == null) snap() else spring(),
                )
                val handle =
                    Modifier.pointerInput(items) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            if (items.dragged != null) return@awaitEachGesture
                            items.dragged = id
                            val scrolling =
                                scope.launch {
                                    items.scrollAtEdges(
                                        scroll,
                                        columnTop,
                                        ScrollUpEdge.toPx(),
                                        ScrollDownEdge.toPx(),
                                        ScrollSpeed.toPx(),
                                    )
                                }
                            var dropped = false
                            try {
                                dropped =
                                    drag(down.id) {
                                        items.pulled += it.positionChange().y
                                        it.consume()
                                    }
                            } finally {
                                scrolling.cancel()
                                if (!dropped) items.release()
                            }
                            if (dropped) scope.launch { items.drop(save) }
                        }
                    }
                Box(
                    Modifier
                        .onSizeChanged { heights[id] = it.height }
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer {
                            translationY =
                                when (items.dragged) {
                                    null -> 0f
                                    id -> items.offset
                                    else -> aside
                                }
                        },
                ) {
                    item(id, index, handle.takeIf { ids.size > 1 })
                }
            }
        }
    }
}

/** The order of the items [ids], whose laid out [heights] are in pixels, and the drag that is changing it, if there is one. */
@Stable
private class Reordering(
    ids: List<Long>,
    private val heights: Map<Long, Int>,
) {
    /** The order in which the items are laid out. A drag does not change it before the item is dropped. */
    var order by mutableStateOf(ids)
        private set

    var dragged by mutableStateOf<Long?>(null)

    /** How far the finger has pulled the dragged item, in pixels, also past the ends of the column. */
    var pulled by mutableFloatStateOf(0f)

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
    fun shift(id: Long): Float = top(id, next) - top(id, order)

    /** Ends the drag and leaves the item where [order] has it. */
    fun release(order: List<Long> = this.order) {
        this.order = order
        dragged = null
        pulled = 0f
    }

    /** Moves the dragged item from the finger to its new place, ends the drag and passes a changed order to [save]. */
    suspend fun drop(save: (List<Long>) -> Unit) {
        val id = dragged ?: return
        val dropped = next
        val changed = dropped != order
        try {
            animate(offset, shift(id)) { value, _ -> pulled = value }
        } finally {
            release(dropped)
            if (changed) save(dropped)
        }
    }

    /**
     * Scrolls [scroll] by [speed] pixels in a second while the item is held at an edge of the screen towards which it was
     * dragged, until it is cancelled. The item stays under the finger. [columnTop] is where the items begin in the
     * scrolled content.
     */
    suspend fun scrollAtEdges(
        scroll: ScrollState,
        columnTop: Float,
        upEdge: Float,
        downEdge: Float,
        speed: Float,
    ) {
        val laidOutAt = columnTop + top(dragged ?: return, order)
        snapshotFlow {
            val top = laidOutAt + offset - scroll.value
            when {
                pulled < 0 && top < upEdge && scroll.canScrollBackward -> -speed
                pulled > 0 && top > scroll.viewportSize - downEdge && scroll.canScrollForward -> speed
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
}
