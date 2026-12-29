package party.orlyk.outages.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import party.orlyk.outages.R
import party.orlyk.outages.ui.components.AppBar
import party.orlyk.outages.ui.components.DayBar
import party.orlyk.outages.ui.components.GroupPill
import party.orlyk.outages.ui.components.InsetRow
import party.orlyk.outages.ui.components.PlaceCardSurface
import party.orlyk.outages.ui.components.RoundIconButton
import party.orlyk.outages.ui.state.PlaceCard
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme

/**
 * One place: its power state and today's scale on a card, then tomorrow, on a card of its own when it has hours and
 * as a line of text when it has none, the way to the place's history, and last how fresh the place's source is. Where the source marks possible outages,
 * today's card ends with the switch that shows them.
 */
@Composable
fun PlaceScreen(
    card: PlaceCard,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onShowPossible: (Boolean) -> Unit,
    onHistory: () -> Unit,
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    ScreenFrame(
        bar = {
            AppBar(card.name, onBack) {
                GroupPill(stringResource(R.string.group_pill, card.group))
                Spacer(Modifier.weight(1f))
                RoundIconButton(OutagesIcons.Edit, stringResource(R.string.edit), onEdit)
            }
        },
    ) {
        PlaceCardSurface(onClick = null, Modifier.padding(top = 16.dp).fillMaxWidth()) {
            StatusBlock(card)
            TodayBlock(card.today)
            // The switch has today's possible hours in its note.
            if (card.possibleSwitch == null) card.today.possibleText?.let { PossibleLine(it) }
            card.noticeTime?.let { Notice(it) }
            card.possibleSwitch?.let { PossibleSwitchRow(it, onShowPossible) }
        }
        val tomorrow = card.tomorrow.ranges
        if (tomorrow == null) {
            TomorrowLine(card.tomorrow.text)
        } else {
            PlaceCardSurface(onClick = null, Modifier.padding(top = 16.dp).fillMaxWidth()) {
                BasicText(
                    stringResource(R.string.day_tomorrow),
                    style = type.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    color = { colors.ink },
                )
                DayBar(
                    tomorrow,
                    nowMinute = null,
                    card.tomorrow.description,
                    Modifier.padding(top = 18.dp),
                    possible = card.tomorrow.possible,
                )
                RangesInWords(label = null, card.tomorrow.text, Modifier.padding(top = 8.dp), fontSize = 13.sp)
                card.tomorrow.possibleText?.let { PossibleLine(it) }
            }
        }
        InsetRow(
            stringResource(R.string.history_open),
            description = null,
            onHistory,
            Modifier.padding(top = 14.dp).fillMaxWidth().heightIn(min = 48.dp),
        )
        BasicText(
            card.sourceLine,
            Modifier.padding(start = TextInset, top = 14.dp, end = TextInset),
            style = type.caption,
            color = { colors.ink2 },
        )
    }
}
