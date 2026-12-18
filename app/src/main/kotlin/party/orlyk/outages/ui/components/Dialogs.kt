package party.orlyk.outages.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.datetime.LocalTime
import party.orlyk.outages.R
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.Relief
import party.orlyk.outages.ui.theme.relief
import party.orlyk.outages.ui.theme.tabular

private const val MinuteStep = 5
private const val MinuteSteps = 60 / MinuteStep
private const val Hours = 24

private val DialogShape = RoundedCornerShape(28.dp)
private val ReadoutShape = RoundedCornerShape(18.dp)

/**
 * Asks for a time of day, starting from [initial]: an hour and a minute readout, each between a
 * plus key and a minus key. Hours wrap around midnight. Minutes move to the next or previous
 * multiple of five and wrap within the hour without changing it. [onConfirm] gets the chosen
 * time; dismissing the dialog calls only [onDismiss].
 */
@Composable
fun TimePickerDialog(
    initial: LocalTime,
    title: String,
    onConfirm: (LocalTime) -> Unit,
    onDismiss: () -> Unit,
) {
    var hour by remember { mutableIntStateOf(initial.hour) }
    var minute by remember { mutableIntStateOf(initial.minute) }
    val ink2 = OutagesTheme.colors.ink2
    DialogCard(title, onDismiss) {
        Row(
            Modifier.fillMaxWidth().padding(top = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimeReadout(
                value = hour,
                onUp = { hour = (hour + 1) % Hours },
                onDown = { hour = (hour + Hours - 1) % Hours },
                upLabel = stringResource(R.string.time_hour_up),
                downLabel = stringResource(R.string.time_hour_down),
            )
            BasicText(":", style = OutagesTheme.type.state, color = { ink2 })
            TimeReadout(
                value = minute,
                onUp = { minute = (minute / MinuteStep + 1) % MinuteSteps * MinuteStep },
                onDown = { minute = ((minute + MinuteStep - 1) / MinuteStep + MinuteSteps - 1) % MinuteSteps * MinuteStep },
                upLabel = stringResource(R.string.time_minute_up),
                downLabel = stringResource(R.string.time_minute_down),
            )
        }
        DialogActions(
            dismiss = stringResource(R.string.dialog_cancel),
            onDismiss = onDismiss,
            confirm = stringResource(R.string.dialog_done),
            onConfirm = { onConfirm(LocalTime(hour, minute)) },
        )
    }
}

/** Asks a yes-or-no question: [title], the consequences in [text], a quiet [dismiss] key and the primary [confirm] key. */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    dismiss: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ink2 = OutagesTheme.colors.ink2
    DialogCard(title, onDismiss) {
        BasicText(text, Modifier.padding(top = 8.dp), style = OutagesTheme.type.body.copy(lineHeight = 1.5.em), color = { ink2 })
        DialogActions(dismiss, onDismiss, confirm, onConfirm)
    }
}

/**
 * The surface of a dialog. It floats over the dimmed screen and not on the theme's surface, so
 * it has no paired shadows of its own; the keys inside it do, on the dialog's own surface.
 */
@Composable
private fun DialogCard(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = OutagesTheme.colors
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.widthIn(max = 320.dp).background(colors.bg, DialogShape).padding(24.dp)) {
            BasicText(
                title,
                Modifier.semantics { heading() },
                style = OutagesTheme.type.heading.copy(fontSize = 18.sp, lineHeight = 1.3.em),
                color = { colors.ink },
            )
            content()
        }
    }
}

@Composable
private fun DialogActions(
    dismiss: String,
    onDismiss: () -> Unit,
    confirm: String,
    onConfirm: () -> Unit,
) {
    Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        KeyButton(dismiss, onDismiss, Modifier.weight(1f).height(48.dp))
        PrimaryKey(confirm, onConfirm, Modifier.weight(1f).height(48.dp))
    }
}

/** Two digits in a well, with a plus key above and a minus key below. */
@Composable
private fun TimeReadout(
    value: Int,
    onUp: () -> Unit,
    onDown: () -> Unit,
    upLabel: String,
    downLabel: String,
) {
    val ink = OutagesTheme.colors.ink
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        RoundIconButton(OutagesIcons.Plus, upLabel, onUp)
        Box(Modifier.size(width = 84.dp, height = 64.dp).relief(Relief.PressedM, ReadoutShape), contentAlignment = Alignment.Center) {
            BasicText(value.toString().padStart(2, '0'), style = OutagesTheme.type.state.tabular(), color = { ink })
        }
        RoundIconButton(OutagesIcons.Minus, downLabel, onDown)
    }
}
