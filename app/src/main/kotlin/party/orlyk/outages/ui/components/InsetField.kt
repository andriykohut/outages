package party.orlyk.outages.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.then
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.drop
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.Relief
import party.orlyk.outages.ui.theme.relief

private val FieldRadius = 18.dp
private val FieldShape = RoundedCornerShape(FieldRadius)
private val FocusRing = 1.5.dp

/**
 * A one-line text field set into the surface, with its [label] above the text. While it has
 * focus an ink ring surrounds it. [placeholder] shows in the secondary ink while the field is empty.
 * Of an edit that would make the text longer than [maxLength] characters it takes what fits.
 *
 * The field owns its text while it has focus: every edit goes to [onValueChange], and [value] is
 * not read back, so a [value] that lags behind the typing cannot undo it. Without focus the
 * field shows [value], including one that changes from outside.
 */
@Composable
fun InsetField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    maxLength: Int = Int.MAX_VALUE,
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    val text = type.body.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium, lineHeight = 1.3.em)
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()

    val state = rememberTextFieldState(value)
    val report by rememberUpdatedState(onValueChange)
    LaunchedEffect(state) {
        // The first value is the text the field starts with, which the caller already has.
        snapshotFlow { state.text.toString() }.drop(1).collect { report(it) }
    }
    LaunchedEffect(value, focused) {
        if (!focused && value != state.text.toString()) state.setTextAndPlaceCursorAtEnd(value)
    }

    BasicTextField(
        state = state,
        modifier =
            modifier
                .drawBehind {
                    if (focused) {
                        val ring = FocusRing.toPx()
                        drawRoundRect(
                            colors.ink,
                            topLeft = Offset(-ring / 2, -ring / 2),
                            size = Size(size.width + ring, size.height + ring),
                            cornerRadius = CornerRadius(FieldRadius.toPx() + ring / 2),
                            style = Stroke(ring),
                        )
                    }
                }.relief(Relief.PressedM, FieldShape),
        inputTransformation = remember(maxLength) { lengthLimit(maxLength) },
        textStyle = text.copy(color = colors.ink),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        lineLimits = TextFieldLineLimits.SingleLine,
        interactionSource = interactions,
        cursorBrush = SolidColor(colors.ink),
        decorator = { field ->
            Column(Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 9.dp)) {
                BasicText(label, style = type.caption, color = { colors.ink2 })
                Box {
                    if (state.text.isEmpty()) {
                        BasicText(placeholder, style = text.copy(fontWeight = FontWeight.Normal), color = { colors.ink2 }, maxLines = 1)
                    }
                    field()
                }
            }
        },
    )
}

/** Takes what fits of an edit into [maxLength] characters, without the half of an emoji that the limit cuts in two. */
private fun lengthLimit(maxLength: Int): InputTransformation =
    InputTransformation.maxLengthTrim(maxLength).then {
        for (i in length - 1 downTo 0) {
            if (charAt(i).isHighSurrogate() && (i + 1 == length || !charAt(i + 1).isLowSurrogate())) delete(i, i + 1)
        }
    }
