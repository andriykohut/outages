package party.orlyk.outages.testing

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.test.assertEquals

private val MinTouchTarget = 48.dp

/**
 * Fails when something in sight that can be tapped reacts to touches in an area under 48 dp by 48 dp, the least that
 * Android recommends. The area can be larger than what is drawn. What is scrolled out of sight is not checked.
 */
fun SemanticsNodeInteractionsProvider.assertTouchTargetsAreLargeEnough() {
    val inSight = onAllNodes(hasClickAction()).fetchSemanticsNodes().filterNot { it.touchBoundsInRoot.isEmpty }
    assertEquals(emptyList(), inSight.filterNot { it.isLargeEnough() }.map { it.describe() })
}

private fun SemanticsNode.isLargeEnough(): Boolean =
    with(layoutInfo.density) { touchBoundsInRoot.width.toDp() >= MinTouchTarget && touchBoundsInRoot.height.toDp() >= MinTouchTarget }

private fun SemanticsNode.describe(): String {
    val label =
        config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            ?: config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
    return with(layoutInfo.density) { "$label: ${touchBoundsInRoot.size.toDpSize()}, drawn ${size.toSize().toDpSize()}" }
}
