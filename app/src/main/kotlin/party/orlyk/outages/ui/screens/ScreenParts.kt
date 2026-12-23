package party.orlyk.outages.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import party.orlyk.outages.R
import party.orlyk.outages.status.PowerStatus
import party.orlyk.outages.status.isKnown
import party.orlyk.outages.ui.components.DayBar
import party.orlyk.outages.ui.components.PilotLamp
import party.orlyk.outages.ui.state.DayView
import party.orlyk.outages.ui.state.PlaceCard
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.Relief
import party.orlyk.outages.ui.theme.relief
import party.orlyk.outages.ui.theme.tabular

/** The margin on both sides of a screen: a phone 360 dp wide leaves 332 dp for cards. */
private val Gutter = 14.dp

/** How far text that stands on the bare surface is set in from the gutter, where a card's corner has straightened. */
internal val TextInset = 6.dp

/** An app bar, and the 6 dp under it that stay clear when content scrolls beneath. */
private val BarRegion = 62.dp

/** How far a screen scrolls before the edge its content passes under is fully drawn. */
private val EdgeFadeIn = 12.dp

private val WellShape = RoundedCornerShape(12.dp)

/**
 * A screen's frame: the surface, the room the system bars and the keyboard take, and [content] in a column that
 * scrolls when it is taller than the screen. A `Spacer(Modifier.weight(1f))` in [content] takes up the height the
 * column leaves free, which is how a screen pins its last items to the bottom.
 *
 * [bar] stays at the top. Content scrolls beneath it, and from the first scrolled pixels an engraved groove marks
 * the edge it passes under: the bottom of the bar, or the top of the screen when there is no bar.
 */
@Composable
internal fun ScreenFrame(
    bar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = OutagesTheme.colors
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().background(colors.bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(start = Gutter, top = if (bar != null) 56.dp else 0.dp, end = Gutter, bottom = 8.dp),
            content = content,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height((if (bar != null) BarRegion else 0.dp) + 2.dp)
                // The cover is clear at rest, so that it does not cut the lit edge of a card right under the bar.
                .drawBehind {
                    val shown = (scroll.value / EdgeFadeIn.toPx()).coerceIn(0f, 1f)
                    val line = 1.dp.toPx()
                    val edge = size.height - 2 * line
                    drawRect(colors.bg, size = Size(size.width, edge), alpha = shown)
                    drawRect(colors.groove, Offset(0f, edge), Size(size.width, line), alpha = shown)
                    drawRect(colors.grooveLip, Offset(0f, edge + line), Size(size.width, line), alpha = shown)
                }
                // A pointer input of its own keeps a tap on the bar from reaching what has scrolled under it.
                .pointerInput(Unit) {}
                .padding(horizontal = Gutter),
        ) {
            bar?.invoke()
        }
    }
}

/** A screen's heading or question, under the app bar. */
@Composable
internal fun ScreenHeading(
    text: String,
    modifier: Modifier = Modifier,
) {
    val ink = OutagesTheme.colors.ink
    BasicText(
        text,
        modifier.padding(start = TextInset, top = 10.dp, end = TextInset).semantics { heading() },
        style = OutagesTheme.type.heading,
        color = { ink },
    )
}

/** A note in small print on the bare surface, under a heading or under the control it explains. */
@Composable
internal fun Note(
    text: String,
    modifier: Modifier = Modifier,
) {
    val ink2 = OutagesTheme.colors.ink2
    BasicText(
        text,
        modifier.padding(start = TextInset, top = 5.dp, end = TextInset),
        style = OutagesTheme.type.caption.copy(fontSize = 12.5.sp, lineHeight = 1.45.em),
        color = { ink2 },
    )
}

/** The label of a section of a screen; it leaves 20 dp above itself and 8 dp below. */
@Composable
internal fun SectionLabel(text: String) {
    val ink2 = OutagesTheme.colors.ink2
    BasicText(
        text,
        Modifier.padding(start = TextInset, top = 20.dp, end = TextInset, bottom = 8.dp).semantics { heading() },
        style = OutagesTheme.type.label,
        color = { ink2 },
    )
}

/**
 * A place's power state in the largest text, with the time of the next change under it. The pilot lamp glows when
 * the power is on and is a hollow ring when it is off; an unknown or emergency state has no lamp, because nothing is
 * known to show with one.
 */
@Composable
internal fun StatusBlock(card: PlaceCard) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (card.status.isKnown) PilotLamp(lit = card.status is PowerStatus.On)
        BasicText(card.lines.headline, style = type.state, color = { colors.ink })
    }
    val until = card.lines.until ?: return
    val line =
        buildAnnotatedString {
            append(until)
            card.lines.remaining?.let {
                withStyle(SpanStyle(colors.ink2, fontWeight = FontWeight.Normal)) { append(" $it") }
            }
        }
    BasicText(line, Modifier.padding(top = 4.dp), style = type.until.copy(color = colors.ink))
}

/**
 * Today on a place's own card: the day bar with the present marked and named, and under it the day's ranges in
 * words. A day without hours shows its placeholder text in a well instead, and no bar.
 */
@Composable
internal fun TodayBlock(day: DayView) {
    val ranges = day.ranges
    if (ranges == null) {
        UnknownDay(day.text, Modifier.padding(top = 14.dp))
        return
    }
    DayBar(ranges, day.nowMinute, day.description, Modifier.padding(top = 12.dp), nowLabel = day.nowLabel)
    val label = stringResource(if (ranges.isEmpty()) R.string.day_today else R.string.today_off_label)
    RangesInWords(label, day.text, Modifier.padding(top = 12.dp), fontSize = 14.sp)
}

/**
 * A day's ranges as [text] under a small [label]. Screen readers skip it: it stands under a day bar whose
 * description says the same.
 */
@Composable
internal fun RangesInWords(
    label: String?,
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit,
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    Column(modifier.clearAndSetSemantics {}) {
        if (label != null) BasicText(label, Modifier.padding(bottom = 1.dp), style = type.caption, color = { colors.ink2 })
        BasicText(text, style = type.body.copy(fontSize = fontSize, fontWeight = FontWeight.Medium).tabular(), color = { colors.ink })
    }
}

/** The placeholder [text] of a day without hours, in a shallow well where the day's bar would be. */
@Composable
internal fun UnknownDay(
    text: String,
    modifier: Modifier = Modifier,
) {
    val ink2 = OutagesTheme.colors.ink2
    BasicText(
        text,
        modifier.fillMaxWidth().relief(Relief.PressedS, WellShape).padding(horizontal = 12.dp, vertical = 9.dp),
        style = OutagesTheme.type.caption.copy(fontSize = 12.5.sp),
        color = { ink2 },
    )
}

/** «Завтра» and [text] in one run of small print on the bare surface: tomorrow in words, when no bar is drawn for it. */
@Composable
internal fun TomorrowLine(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = OutagesTheme.colors
    val line =
        buildAnnotatedString {
            withStyle(SpanStyle(colors.ink, fontWeight = FontWeight.SemiBold)) { append(stringResource(R.string.day_tomorrow)) }
            // An en space: the mockups set the text 8 px after the day.
            append("\u2002$text")
        }
    BasicText(
        line,
        modifier.padding(start = TextInset, top = 14.dp, end = TextInset),
        style = OutagesTheme.type.caption.copy(fontSize = 12.5.sp, color = colors.ink2),
    )
}
