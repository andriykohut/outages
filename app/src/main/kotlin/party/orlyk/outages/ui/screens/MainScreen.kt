package party.orlyk.outages.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import party.orlyk.outages.R
import party.orlyk.outages.ui.components.DayBar
import party.orlyk.outages.ui.components.GroupPill
import party.orlyk.outages.ui.components.KeyButton
import party.orlyk.outages.ui.components.PlaceCardSurface
import party.orlyk.outages.ui.components.PrimaryKey
import party.orlyk.outages.ui.components.RoundIconButton
import party.orlyk.outages.ui.state.MainUiState
import party.orlyk.outages.ui.state.PlaceCard
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.Relief
import party.orlyk.outages.ui.theme.relief
import party.orlyk.outages.ui.theme.tabular

/** How far a card's content stands in from the card's edge, and so where the scales of the cards begin and end. */
private val CardInset = 16.dp

private val SocketShape = RoundedCornerShape(28.dp)

/**
 * The main screen: the date, how fresh each source is, and a card per place, the first one large. Under the cards
 * stands tomorrow, and a key that adds a place. With no places it invites the user to add the first one. Until
 * [MainUiState.loaded] it shows only the date, so that the invitation does not flash before the places appear.
 */
@Composable
fun MainScreen(
    state: MainUiState,
    onPlace: (Long) -> Unit,
    onAddPlace: () -> Unit,
    onSettings: () -> Unit,
) {
    ScreenFrame {
        Header(state, onSettings)
        when {
            !state.loaded -> Unit
            state.places.isEmpty() -> FirstRun(state, onAddPlace)
            else -> Places(state.places, onPlace, onAddPlace)
        }
    }
}

@Composable
private fun Header(
    state: MainUiState,
    onSettings: () -> Unit,
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    Row(Modifier.padding(start = TextInset, top = 8.dp, end = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            // A date too long for its line breaks after the weekday, never inside «16 грудня».
            val date = state.dateHeader.replaceAfter(", ", state.dateHeader.substringAfter(", ").replace(' ', ' '))
            BasicText(date, Modifier.semantics { heading() }, style = type.date, color = { colors.ink })
            state.sourceLines.forEachIndexed { index, line ->
                BasicText(line, Modifier.padding(top = if (index == 0) 5.dp else 0.dp), style = type.caption, color = { colors.ink2 })
            }
        }
        // 3 dp down, the key stands where the keys of the other screens' app bars do.
        RoundIconButton(OutagesIcons.Settings, stringResource(R.string.settings_title), onSettings, Modifier.padding(top = 3.dp))
    }
}

@Composable
private fun Places(
    places: List<PlaceCard>,
    onPlace: (Long) -> Unit,
    onAddPlace: () -> Unit,
) {
    places.forEachIndexed { index, card ->
        PlaceCardSurface(onClick = { onPlace(card.placeId) }, Modifier.padding(top = 16.dp).fillMaxWidth()) {
            if (index == 0) LargeCard(card) else CompactCard(card)
        }
    }
    // One line speaks for all places only when it is true of each of them.
    val oneLine = places.all { it.tomorrow.ranges == null } && places.distinctBy { it.tomorrow.text }.size == 1
    if (oneLine) TomorrowLine(places.first().tomorrow.text) else Tomorrow(places)
    KeyButton(
        stringResource(R.string.add_place),
        onAddPlace,
        Modifier.padding(start = 2.dp, top = 22.dp, end = 2.dp, bottom = 14.dp).fillMaxWidth(),
        icon = OutagesIcons.Add,
    )
}

@Composable
private fun LargeCard(card: PlaceCard) {
    NameAndGroup(card)
    Column(Modifier.padding(top = 10.dp)) { StatusBlock(card) }
    TodayBlock(card.today)
    card.today.possibleText?.let { PossibleLine(it) }
    card.noticeTime?.let { Notice(it) }
}

@Composable
private fun CompactCard(card: PlaceCard) {
    val ink = OutagesTheme.colors.ink
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        NameAndGroup(card, Modifier.padding(end = 8.dp))
        BasicText(
            card.lines.compact,
            style =
                OutagesTheme.type.body
                    .copy(fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    .tabular(),
            color = { ink },
        )
    }
    val ranges = card.today.ranges
    if (ranges == null) {
        UnknownDay(card.today.text, Modifier.padding(top = 12.dp))
    } else {
        DayBar(ranges, card.today.nowMinute, card.today.description, Modifier.padding(top = 11.dp), possible = card.today.possible)
        RangesInWords(label = null, card.today.text, Modifier.padding(top = 8.dp), fontSize = 13.sp)
        card.today.possibleText?.let { PossibleLine(it, compact = true) }
    }
    card.noticeTime?.let { CompactNotice(it) }
}

@Composable
private fun NameAndGroup(
    card: PlaceCard,
    modifier: Modifier = Modifier,
) {
    val ink = OutagesTheme.colors.ink
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            card.name,
            Modifier.weight(1f, fill = false),
            style = OutagesTheme.type.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            color = { ink },
        )
        GroupPill(stringResource(R.string.group_pill, card.group))
    }
}

/**
 * Tomorrow place by place: a slim scale per place with its ranges in words. A place without hours for tomorrow has its
 * placeholder text and no scale.
 */
@Composable
private fun Tomorrow(places: List<PlaceCard>) {
    val colors = OutagesTheme.colors
    val small = OutagesTheme.type.caption.copy(fontSize = 12.5.sp)
    // Set in as far as a card's content, the scales line up hour for hour with the labelled scales of the cards above.
    Column(Modifier.padding(start = CardInset, top = 14.dp, end = CardInset)) {
        BasicText(
            stringResource(R.string.day_tomorrow),
            Modifier.semantics { heading() },
            style = small.copy(fontWeight = FontWeight.SemiBold),
            color = { colors.ink },
        )
        for (card in places) {
            val ranges = card.tomorrow.ranges
            Column(Modifier.padding(top = 10.dp).semantics(mergeDescendants = true) {}) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    BasicText(card.name, Modifier.padding(end = 8.dp), style = small, color = { colors.ink2 })
                    BasicText(
                        card.tomorrow.text,
                        // The scale's description says the ranges.
                        if (ranges != null) Modifier.clearAndSetSemantics {} else Modifier,
                        style = small.copy(fontWeight = FontWeight.Medium).tabular(),
                        color = { if (ranges != null) colors.ink else colors.ink2 },
                    )
                }
                if (ranges != null) {
                    DayBar(
                        ranges,
                        nowMinute = null,
                        card.tomorrow.description,
                        Modifier.padding(top = 7.dp),
                        slim = true,
                        possible = card.tomorrow.possible,
                    )
                }
            }
        }
    }
}

/** The invitation to add the first place: an empty scale in the socket where a place's card will stand. */
@Composable
private fun ColumnScope.FirstRun(
    state: MainUiState,
    onAddPlace: () -> Unit,
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    Spacer(Modifier.weight(1f))
    Column(
        Modifier
            .padding(top = 16.dp)
            .fillMaxWidth()
            .relief(Relief.PressedM, SocketShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        BasicText(stringResource(R.string.day_today), style = type.label.copy(letterSpacing = 0.em), color = { colors.ink2 })
        DayBar(emptyList(), state.nowMinute, contentDescription = null, Modifier.padding(top = 4.dp), nowLabel = state.nowLabel)
        BasicText(
            stringResource(R.string.first_run_scale),
            Modifier.padding(top = 10.dp),
            style = type.caption.copy(fontSize = 12.5.sp),
            color = { colors.ink2 },
        )
    }
    BasicText(
        stringResource(R.string.first_run_title),
        Modifier.padding(start = TextInset, top = 30.dp, end = TextInset).fillMaxWidth().semantics { heading() },
        style = type.heading.copy(textAlign = TextAlign.Center),
        color = { colors.ink },
    )
    BasicText(
        stringResource(R.string.first_run_lead),
        Modifier.padding(start = 8.dp, top = 10.dp, end = 8.dp).fillMaxWidth(),
        style = type.body.copy(lineHeight = 1.5.em, textAlign = TextAlign.Center),
        color = { colors.ink2 },
    )
    PrimaryKey(
        stringResource(R.string.add_place),
        onAddPlace,
        Modifier.padding(start = 24.dp, top = 24.dp, end = 24.dp).fillMaxWidth(),
        icon = OutagesIcons.Add,
    )
    Spacer(Modifier.weight(1f))
    BasicText(
        stringResource(R.string.first_run_foot),
        Modifier.padding(start = TextInset, top = 16.dp, end = TextInset, bottom = 14.dp).fillMaxWidth(),
        style = type.caption.copy(fontSize = 12.sp, lineHeight = 1.5.em, textAlign = TextAlign.Center),
        color = { colors.ink2 },
    )
}
