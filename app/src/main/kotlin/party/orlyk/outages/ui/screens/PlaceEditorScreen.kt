package party.orlyk.outages.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import party.orlyk.outages.R
import party.orlyk.outages.ui.components.AppBar
import party.orlyk.outages.ui.components.ConfirmDialog
import party.orlyk.outages.ui.components.FocusRingIndication
import party.orlyk.outages.ui.components.InsetField
import party.orlyk.outages.ui.components.Line
import party.orlyk.outages.ui.components.LineCard
import party.orlyk.outages.ui.components.PillButton
import party.orlyk.outages.ui.components.Stepper
import party.orlyk.outages.ui.components.SwitchLine
import party.orlyk.outages.ui.state.MaxNameLength
import party.orlyk.outages.ui.state.PlaceFlowState
import party.orlyk.outages.ui.theme.Glyph
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme

private val DeleteFocus = FocusRingIndication(RoundedCornerShape(12.dp))

/**
 * The editor of the place flow's draft: its name, its group and its alerts. «Готово» responds while
 * [PlaceFlowState.canSave]. A saved place can also be deleted, after a confirmation. Until the draft has loaded the
 * screen shows only its bar.
 */
@Composable
fun PlaceEditorScreen(
    state: PlaceFlowState,
    onBack: () -> Unit,
    onDone: () -> Unit,
    onName: (String) -> Unit,
    onGroupClick: () -> Unit,
    onChangeAlerts: (Boolean) -> Unit,
    onCountdown: (Boolean) -> Unit,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    onPowerBackAlerts: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val ink2 = OutagesTheme.colors.ink2
    val draft = state.draft
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    ScreenFrame(
        bar = {
            AppBar(stringResource(R.string.place_title), onBack) {
                Spacer(Modifier.weight(1f))
                PillButton(stringResource(R.string.dialog_done), onDone, enabled = state.canSave)
            }
        },
    ) {
        if (draft == null) return@ScreenFrame
        InsetField(
            stringResource(R.string.field_name),
            draft.name,
            onName,
            Modifier.padding(top = 10.dp).fillMaxWidth(),
            maxLength = MaxNameLength,
        )
        LineCard(Modifier.padding(top = 16.dp).fillMaxWidth()) {
            Line(state.groupLine, label = stringResource(R.string.field_group), onClick = onGroupClick) {
                Glyph(OutagesIcons.Chevron, ink2)
            }
        }
        SectionLabel(stringResource(R.string.place_alerts_label))
        LineCard(Modifier.padding(top = 12.dp).fillMaxWidth()) {
            SwitchLine(
                stringResource(R.string.change_alerts_title),
                draft.changeAlerts,
                onChangeAlerts,
                description = stringResource(R.string.change_alerts_description),
            )
            SwitchLine(
                stringResource(R.string.countdown_title),
                draft.countdown,
                onCountdown,
                description = stringResource(R.string.countdown_description),
            )
            Line(stringResource(R.string.heads_up_title), description = stringResource(R.string.heads_up_description)) {
                Stepper(
                    state.headsUpText,
                    onDecrease,
                    onIncrease,
                    state.canDecrease,
                    state.canIncrease,
                    decreaseLabel = stringResource(R.string.heads_up_shorter),
                    increaseLabel = stringResource(R.string.heads_up_longer),
                )
            }
            SwitchLine(stringResource(R.string.power_back_alerts_title), draft.powerBackAlerts, onPowerBackAlerts)
        }
        Spacer(Modifier.weight(1f))
        if (!state.isNew) {
            Row(
                Modifier
                    .padding(top = 16.dp)
                    .align(Alignment.CenterHorizontally)
                    .clickable(interactionSource = null, indication = DeleteFocus, role = Role.Button) { confirmingDelete = true }
                    .padding(start = 10.dp, top = 10.dp, end = 10.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(OutagesIcons.Trash, ink2, Modifier.size(17.dp))
                BasicText(
                    stringResource(R.string.delete_place),
                    style = OutagesTheme.type.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                    color = { ink2 },
                )
            }
        }
    }
    if (confirmingDelete && draft != null) {
        ConfirmDialog(
            title = stringResource(R.string.delete_place_title, draft.name),
            text = stringResource(R.string.delete_place_text),
            confirm = stringResource(R.string.delete_confirm),
            dismiss = stringResource(R.string.dialog_cancel),
            onConfirm = {
                confirmingDelete = false
                onDelete()
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}
