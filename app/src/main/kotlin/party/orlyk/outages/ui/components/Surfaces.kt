package party.orlyk.outages.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.Relief
import party.orlyk.outages.ui.theme.relief

private val PlaceCardShape = RoundedCornerShape(28.dp)
private val PlaceCardFocus = FocusRingIndication(PlaceCardShape)
private val TimeChipShape = RoundedCornerShape(12.dp)
private val TimeChipFocus = FocusRingIndication(TimeChipShape)

/**
 * The raised card that holds one place. With [onClick] the whole card is one button, which sinks
 * towards the surface while it is held; with `null` it is a plain surface.
 */
@Composable
fun PlaceCardSurface(
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val held by interactions.collectIsPressedAsState()
    Column(
        modifier
            .relief(if (held) Relief.RaisedS else Relief.RaisedL, PlaceCardShape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactions, indication = PlaceCardFocus, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            ).padding(16.dp),
        content = content,
    )
}

/**
 * A place's group, such as «група 3.1», in a shallow well next to the place's name. A [text] that does not fit is cut in
 * the middle, so that a group at its end stays.
 */
@Composable
fun GroupPill(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = OutagesTheme.colors
    Box(modifier.relief(Relief.PressedS, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp)) {
        BasicText(
            text,
            style = OutagesTheme.type.caption,
            color = { colors.ink2 },
            overflow = TextOverflow.MiddleEllipsis,
            maxLines = 1,
        )
    }
}

/** A time of day in a shallow well; tapping it opens a way to change the time. */
@Composable
fun TimeChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val colors = OutagesTheme.colors
    Box(
        modifier
            .relief(Relief.PressedS, TimeChipShape)
            .clickable(interactionSource = null, indication = TimeChipFocus, role = Role.Button, onClick = onClick)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            ).padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        BasicText(
            text,
            modifier = if (contentDescription != null) Modifier.clearAndSetSemantics {} else Modifier,
            style = OutagesTheme.type.until.copy(fontWeight = FontWeight.SemiBold),
            color = { colors.ink },
        )
    }
}
