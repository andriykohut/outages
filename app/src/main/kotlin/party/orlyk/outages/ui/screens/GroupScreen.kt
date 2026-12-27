package party.orlyk.outages.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import party.orlyk.outages.R
import party.orlyk.outages.ui.components.AppBar
import party.orlyk.outages.ui.components.DayBar
import party.orlyk.outages.ui.components.GroupKey
import party.orlyk.outages.ui.components.PrimaryKey
import party.orlyk.outages.ui.state.DayView
import party.orlyk.outages.ui.state.PlaceFlowState
import party.orlyk.outages.ui.theme.OutagesTheme

private const val KeysPerRow = 4

/**
 * The groups of the draft's region as keys, with today's schedule of the chosen group under them. It is step 2 of
 * adding a place, and the way to change the group of a saved one; «Далі» responds once a group is chosen. A tap on
 * a key scrolls «Далі» into view; a group that is chosen when the screen opens does not move it.
 */
@Composable
fun GroupScreen(
    state: PlaceFlowState,
    onBack: () -> Unit,
    onGroup: (String) -> Unit,
    onNext: () -> Unit,
) {
    val chosen = state.draft?.groupId
    val next = remember { BringIntoViewRequester() }
    var taps by remember { mutableIntStateOf(0) }
    // The chosen group and its preview arrive after the tap and move «Далі» down, so each of them asks again.
    LaunchedEffect(taps, chosen, state.groupPreview != null) {
        if (taps > 0) next.bringIntoView()
    }
    ScreenFrame(
        bar = {
            if (state.isNew) {
                AppBar(stringResource(R.string.new_place_title), onBack) { StepCounter(step = 2) }
            } else {
                AppBar(stringResource(R.string.place_title), onBack)
            }
        },
    ) {
        ScreenHeading(stringResource(R.string.group_heading))
        if (state.regionLine.isNotEmpty()) Note(state.regionLine)
        Column(
            Modifier.padding(start = 2.dp, top = 18.dp, end = 2.dp).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            for (row in state.groups.chunked(KeysPerRow)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    for (group in row) {
                        val pick = {
                            taps++
                            onGroup(group)
                        }
                        GroupKey(group, selected = group == chosen, onClick = pick, Modifier.weight(1f))
                    }
                    repeat(KeysPerRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (chosen != null && state.groupPreview != null) Preview(chosen, state.groupPreview)
        Spacer(Modifier.weight(1f))
        PrimaryKey(
            stringResource(R.string.next),
            onNext,
            Modifier
                .bringIntoViewRequester(next)
                .padding(start = 2.dp, top = 20.dp, end = 2.dp, bottom = 14.dp)
                .fillMaxWidth(),
            enabled = chosen != null,
        )
    }
}

/** Today's schedule of [group]: its scale with the present marked, or the placeholder of a day without hours. */
@Composable
private fun Preview(
    group: String,
    day: DayView,
) {
    val ink = OutagesTheme.colors.ink
    Column(Modifier.padding(start = TextInset, top = 22.dp, end = TextInset)) {
        BasicText(
            stringResource(R.string.group_preview_title, group),
            style = OutagesTheme.type.body.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            color = { ink },
        )
        val ranges = day.ranges
        if (ranges == null) {
            UnknownDay(day.text, Modifier.padding(top = 10.dp))
        } else {
            DayBar(ranges, day.nowMinute, day.description, Modifier.padding(top = 9.dp), possible = day.possible)
            val label = if (ranges.isEmpty()) null else stringResource(R.string.off_label)
            RangesInWords(label, day.text, Modifier.padding(top = 8.dp), fontSize = 13.5.sp)
            day.possibleText?.let { PossibleLine(it) }
        }
    }
}
