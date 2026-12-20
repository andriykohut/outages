package party.orlyk.outages.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import party.orlyk.outages.ui.theme.Glyph
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.Relief
import party.orlyk.outages.ui.theme.raised
import party.orlyk.outages.ui.theme.relief

private val PrimaryKeyRadius = 20.dp
private val PrimaryKeyShape = RoundedCornerShape(PrimaryKeyRadius)
private val KeyButtonShape = RoundedCornerShape(17.dp)
private val PrimaryKeyFocus = FocusRingIndication(PrimaryKeyShape, outset = 2.dp)
private val KeyButtonFocus = FocusRingIndication(KeyButtonShape)
private val RoundFocus = FocusRingIndication(CircleShape)

/** The line of light along the top edge of the primary key. */
private val PrimaryKeyLip = Color(0x29FFFFFF)

/**
 * The one main action of a screen: a key of the opposite tone, graphite on porcelain and porcelain
 * on graphite. While it is held it sits flush with the surface. When not [enabled] it is an empty
 * well in the surface's own tone and does not respond.
 */
@Composable
fun PrimaryKey(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val colors = OutagesTheme.colors
    val interactions = remember { MutableInteractionSource() }
    val held by interactions.collectIsPressedAsState()
    val face =
        when {
            !enabled -> {
                Modifier.relief(Relief.PressedS, PrimaryKeyShape)
            }

            held -> {
                Modifier.background(Brush.verticalGradient(listOf(colors.keyBottom, colors.keyTop)), PrimaryKeyShape)
            }

            else -> {
                Modifier
                    .raised(PrimaryKeyShape, offset = 6.dp, blur = 14.dp)
                    .background(Brush.verticalGradient(listOf(colors.keyTop, colors.keyBottom)), PrimaryKeyShape)
                    .topLip(PrimaryKeyRadius, PrimaryKeyLip)
            }
        }
    KeyFace(
        text = text,
        icon = icon,
        ink = if (enabled) colors.keyInk else colors.ink2,
        fontSize = 16,
        modifier =
            modifier
                .then(face)
                .clickable(interactions, indication = PrimaryKeyFocus, enabled = enabled, role = Role.Button, onClick = onClick)
                .heightIn(min = 54.dp),
    )
}

/** A secondary action: a raised key in the surface's own tone, pressed in while it is held. */
@Composable
fun KeyButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val interactions = remember { MutableInteractionSource() }
    val held by interactions.collectIsPressedAsState()
    KeyFace(
        text = text,
        icon = icon,
        ink = OutagesTheme.colors.ink,
        fontSize = 14,
        modifier =
            modifier
                .relief(if (held) Relief.PressedM else Relief.RaisedM, KeyButtonShape)
                .clickable(interactions, indication = KeyButtonFocus, role = Role.Button, onClick = onClick)
                .heightIn(min = 46.dp),
    )
}

/**
 * A compact action for an app bar, such as «Готово». When not [enabled] it loses its relief, so that nothing about
 * it looks pressable, and does not respond.
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = OutagesTheme.colors
    val interactions = remember { MutableInteractionSource() }
    val held by interactions.collectIsPressedAsState()
    Box(
        modifier
            .then(if (enabled) Modifier.relief(if (held) Relief.PressedS else Relief.RaisedS, CircleShape) else Modifier)
            .clickable(interactions, indication = RoundFocus, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp),
    ) {
        BasicText(
            text,
            style = OutagesTheme.type.body.copy(fontWeight = FontWeight.SemiBold),
            color = { if (enabled) colors.ink else colors.ink2 },
        )
    }
}

/** A round key that shows only [icon]; [contentDescription] is what a screen reader says for it. */
@Composable
fun RoundIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RoundKey(icon, contentDescription, onClick, modifier, size = 40.dp, glyphSize = 18.dp)
}

/**
 * A round key of any [size]. When not [enabled] it loses its relief, so that nothing about it
 * looks pressable, and does not respond.
 */
@Composable
internal fun RoundKey(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp,
    glyphSize: Dp,
    enabled: Boolean = true,
) {
    val colors = OutagesTheme.colors
    val interactions = remember { MutableInteractionSource() }
    val held by interactions.collectIsPressedAsState()
    Box(
        modifier
            .size(size)
            .then(if (enabled) Modifier.relief(if (held) Relief.PressedS else Relief.RaisedS, CircleShape) else Modifier)
            .clickable(interactions, indication = RoundFocus, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Glyph(icon, if (enabled) colors.ink else colors.ink2, Modifier.size(glyphSize))
    }
}

/** The centred content of a key: an optional glyph, then the label. */
@Composable
private fun KeyFace(
    text: String,
    icon: ImageVector?,
    ink: Color,
    fontSize: Int,
    modifier: Modifier,
) {
    Row(
        modifier.padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Glyph(icon, ink, Modifier.size(17.dp))
        BasicText(
            text,
            Modifier.weight(1f, fill = false),
            style = OutagesTheme.type.body.copy(fontSize = fontSize.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
            color = { ink },
        )
    }
}

/** A line of [color] one dp thick just inside the top edge of a key whose corners have [radius]. */
private fun Modifier.topLip(
    radius: Dp,
    color: Color,
): Modifier =
    drawWithCache {
        val corner = CornerRadius(radius.toPx())
        val drop = 1.dp.toPx()
        val key = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, corner)) }
        val lowered = Path().apply { addRoundRect(RoundRect(0f, drop, size.width, size.height + drop, corner)) }
        val lip = Path.combine(PathOperation.Difference, key, lowered)
        onDrawBehind { drawPath(lip, color) }
    }
