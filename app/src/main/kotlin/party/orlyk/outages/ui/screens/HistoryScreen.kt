package party.orlyk.outages.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import party.orlyk.outages.R
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.ui.components.AppBar
import party.orlyk.outages.ui.components.DayBar
import party.orlyk.outages.ui.components.GroupPill
import party.orlyk.outages.ui.components.KeyButton
import party.orlyk.outages.ui.components.LineCard
import party.orlyk.outages.ui.components.SegmentedTabs
import party.orlyk.outages.ui.components.StatBar
import party.orlyk.outages.ui.state.ChangeRow
import party.orlyk.outages.ui.state.ChangesView
import party.orlyk.outages.ui.state.HistoryUiState
import party.orlyk.outages.ui.state.StatRow
import party.orlyk.outages.ui.state.StatSection
import party.orlyk.outages.ui.state.StatsView
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.tabular

/** The widest that the place's name and group can be in the app bar, so that the title next to them is never cut. */
private val PlaceLabelWidth = 150.dp

/**
 * The history of the place named [placeLabel] on two tabs: how today's schedule changed, and how many hours without power
 * the schedules of the last days, weeks and months add up to.
 */
@Composable
fun HistoryScreen(
    placeLabel: String,
    state: HistoryUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    ScreenFrame(
        bar = {
            AppBar(stringResource(R.string.history_title), onBack) { GroupPill(placeLabel, Modifier.widthIn(max = PlaceLabelWidth)) }
        },
    ) {
        SegmentedTabs(
            listOf(stringResource(R.string.history_tab_changes), stringResource(R.string.history_tab_stats)),
            selected = tab,
            onSelect = { tab = it },
            Modifier.padding(top = 10.dp).fillMaxWidth(),
        )
        when (state) {
            HistoryUiState.Loading -> {
                Message(stringResource(R.string.history_loading))
            }

            HistoryUiState.Failed -> {
                Message(stringResource(R.string.history_failed)) {
                    KeyButton(stringResource(R.string.history_retry), onRetry)
                }
            }

            is HistoryUiState.Loaded -> {
                val stats = state.view.stats
                when {
                    tab == 0 -> Changes(state.view.changes)
                    stats == null -> Message(stringResource(R.string.history_no_data))
                    else -> Stats(stats)
                }
            }
        }
    }
}

/** What stands in place of the tab's content: [text], and under it the [action] that can bring the content. */
@Composable
private fun Message(
    text: String,
    action: @Composable () -> Unit = {},
) {
    val ink2 = OutagesTheme.colors.ink2
    Column(
        Modifier.padding(top = 48.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(text, style = OutagesTheme.type.body, color = { ink2 })
        action()
    }
}

@Composable
private fun ColumnScope.Changes(view: ChangesView) {
    val ink = OutagesTheme.colors.ink
    BasicText(
        view.title,
        Modifier.padding(start = TextInset, top = 18.dp, end = TextInset).semantics { heading() },
        style = OutagesTheme.type.heading.copy(fontSize = 18.sp, lineHeight = 1.3.em),
        color = { ink },
    )
    view.summary?.let { Note(it) }
    view.rows.firstOrNull()?.let { newest ->
        LineCard(Modifier.padding(top = 16.dp).fillMaxWidth()) { Change(newest, Modifier.padding(vertical = 10.dp)) }
    }
    Column(Modifier.padding(horizontal = 16.dp)) {
        view.rows.drop(1).forEachIndexed { index, row ->
            if (index > 0) Groove()
            Change(row, Modifier.padding(vertical = 14.dp))
        }
    }
    Foot(view.foot)
}

/** One change: when it came, what it says, and the day before and after it on two scales. */
@Composable
private fun Change(
    row: ChangeRow,
    modifier: Modifier,
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    val words = type.body.copy(lineHeight = 1.4.em).tabular()
    Row(modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.width(textWidth(52.dp))) {
            BasicText(row.time, style = words.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold), color = { colors.ink })
            row.timeNote?.let {
                BasicText(
                    it,
                    style = type.caption.copy(fontSize = 11.sp),
                    color = { colors.ink2 },
                    overflow = TextOverflow.Visible,
                    softWrap = false,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            if (row.isFirstSchedule) {
                BasicText(row.text, style = words.copy(fontSize = 13.5.sp), color = { colors.ink2 })
            } else {
                val old = row.text.substringBefore(" →", missingDelimiterValue = "")
                val text =
                    buildAnnotatedString {
                        withStyle(SpanStyle(colors.ink2, fontWeight = FontWeight.Normal)) { append(old) }
                        append(row.text.removePrefix(old))
                    }
                BasicText(text, style = words.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.ink))
            }
            row.bars?.let { (before, after) ->
                // The text above says the same.
                Column(Modifier.padding(top = 10.dp).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    LabelledBar(stringResource(R.string.history_was), before)
                    LabelledBar(stringResource(R.string.history_now), after)
                }
            }
        }
    }
}

@Composable
private fun LabelledBar(
    label: String,
    ranges: List<TimeRange>,
) {
    val ink2 = OutagesTheme.colors.ink2
    Row {
        BasicText(
            label,
            // The label's middle is level with the capsules, which are the top 8 dp of a slim bar.
            Modifier.width(textWidth(34.dp)).height(8.dp).wrapContentHeight(unbounded = true),
            style = OutagesTheme.type.caption.copy(fontSize = 11.sp),
            color = { ink2 },
        )
        DayBar(ranges, nowMinute = null, contentDescription = null, slim = true)
    }
}

@Composable
private fun ColumnScope.Stats(view: StatsView) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    val small = type.caption.copy(fontSize = 12.5.sp, lineHeight = 1.35.em)
    Column(Modifier.padding(start = TextInset, top = 18.dp, end = TextInset).semantics(mergeDescendants = true) {}) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            BasicText(view.headline, style = type.state.tabular(), color = { colors.ink })
            BasicText(view.note, style = small, color = { colors.ink2 })
        }
        view.extra?.let { BasicText(it, Modifier.padding(top = 6.dp), style = small, color = { colors.ink2 }) }
    }
    view.sections.forEach { StatRows(it) }
    Foot(view.foot)
}

@Composable
private fun StatRows(section: StatSection) =
    Column(Modifier.clearAndSetSemantics { contentDescription = section.description }) {
        SectionLabel(section.label)
        section.rows.forEach { StatLine(it) }
    }

/** A row of a section: its label, its bar and its hours, and under them the note, which takes their place when no hours are known. */
@Composable
private fun StatLine(row: StatRow) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    val figures = type.body.copy(fontSize = 12.5.sp).tabular()
    Row(Modifier.padding(horizontal = TextInset), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // As wide as the name of a month can be, such as «листопад (до 29-го)».
        Box(Modifier.width(textWidth(125.dp)).heightIn(min = 25.dp), contentAlignment = Alignment.CenterStart) {
            BasicText(
                row.label,
                style = if (row.isToday) figures.copy(fontWeight = FontWeight.SemiBold) else figures,
                color = { if (row.isToday) colors.ink else colors.ink2 },
            )
        }
        Column(Modifier.weight(1f)) {
            if (row.value != null) {
                Row(
                    Modifier.heightIn(min = 25.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatBar(row.share, Modifier.weight(1f))
                    BasicText(
                        row.value,
                        // As wide as the hours of a month can be, such as «126,3 год».
                        Modifier.width(textWidth(66.dp)),
                        style = figures.copy(fontWeight = FontWeight.Medium, textAlign = TextAlign.End),
                        color = { colors.ink },
                        maxLines = 1,
                    )
                }
            }
            row.note?.let { note ->
                Box(if (row.value == null) Modifier.heightIn(min = 25.dp) else Modifier, contentAlignment = Alignment.CenterStart) {
                    BasicText(note, style = type.caption, color = { colors.ink2 })
                }
            }
        }
    }
}

/** What the numbers above stand for, at the bottom of the screen. */
@Composable
private fun ColumnScope.Foot(text: String) {
    val ink2 = OutagesTheme.colors.ink2
    Spacer(Modifier.weight(1f))
    BasicText(
        text,
        Modifier.fillMaxWidth().padding(start = TextInset, top = 20.dp, end = TextInset, bottom = 6.dp),
        style = OutagesTheme.type.caption.copy(fontSize = 12.sp, lineHeight = 1.5.em, textAlign = TextAlign.Center),
        color = { ink2 },
    )
}

/** The [width] of a column of small print, which grows with the user's font size, by a half at most. */
@Composable
private fun textWidth(width: Dp): Dp = width * with(LocalDensity.current) { (12.sp.toDp() / 12.dp).coerceIn(1f, 1.5f) }
