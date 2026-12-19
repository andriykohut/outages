package party.orlyk.outages.widget

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import party.orlyk.outages.MainActivity
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.R
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.di.AppGraph
import party.orlyk.outages.status.PowerStatus
import party.orlyk.outages.ui.state.DayView
import party.orlyk.outages.ui.state.PlaceCard
import party.orlyk.outages.ui.state.minuteTicksWithDay
import party.orlyk.outages.ui.theme.DarkColors
import party.orlyk.outages.ui.theme.LightColors
import party.orlyk.outages.ui.theme.OutagesColors
import kotlin.math.roundToInt

/** The id of the place a widget shows, in the widget's Glance state; the configuration activity sets it. */
internal val PlaceIdKey = longPreferencesKey("placeId")

private val Surface = ColorProvider(day = LightColors.bg, night = DarkColors.bg)
private val Ink = ColorProvider(day = LightColors.ink, night = DarkColors.ink)
private val Ink2 = ColorProvider(day = LightColors.ink2, night = DarkColors.ink2)

/** The side padding of a medium or large widget, which sets how wide its day bars are drawn. */
private val SidePadding = 20.dp

/** The placeholder well's height: one line of its text with 9 dp above and below. */
private val WellHeight = 35.dp

/**
 * The home-screen widget of one saved place: its state and the time of the next change, and from the medium size up
 * the A2 scale of today, then of tomorrow. Which place it shows is kept in the widget's own state.
 *
 * It is composed for the exact sizes the home screen reports, and [LocalSize] picks the layout by the breakpoints
 * [SMALL], [MEDIUM] and [LARGE]: the day bars are bitmaps drawn for the width they are shown at, and one drawn for a
 * responsive bucket would be stretched to the real width, hour labels and all.
 */
class PlaceWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(
        context: Context,
        id: GlanceId,
    ) {
        val graph = (context.applicationContext as OutagesApp).graph
        val shownFirst = getAppWidgetState<Preferences>(context, id)[PlaceIdKey]
        val firstCard = graph.widgetCard(shownFirst).first()
        provideContent {
            // update() and updateAll() do not run this function again while the session lives, so the card is
            // observed here: a choice in the configuration activity changes the state, and an edit changes the data.
            val placeId = currentState(PlaceIdKey)
            val card by remember(placeId) { graph.widgetCard(placeId) }.collectAsState(firstCard)
            PlaceWidgetContent(card)
        }
    }

    /**
     * The breakpoints of the layouts, from the cell sizes of Android's widget sizing guide (a Pixel 4 in portrait for
     * widths and in landscape for heights, the smaller of each). Below [MEDIUM] the widget is small: text only.
     */
    companion object {
        /** 2 × 1 cells. */
        val SMALL = DpSize(130.dp, 51.dp)

        /** 4 × 2 cells: today's bar joins the text. */
        val MEDIUM = DpSize(276.dp, 117.dp)

        /**
         * 4 × 3 cells in portrait: tomorrow joins today. The large layout needs 256 dp, more than the 184 dp that
         * three rows have in landscape, where the medium layout is shown instead.
         */
        val LARGE = DpSize(276.dp, 256.dp)
    }
}

/**
 * The card of the place with [placeId], built again every minute and whenever the place, its schedule or its source's
 * freshness changes; null when there is no id or no place with it.
 */
private fun AppGraph.widgetCard(placeId: Long?): Flow<PlaceCard?> {
    if (placeId == null) return flowOf(null)
    return combine(minuteTicksWithDay(clock, placeRepository::observePlaceDays), scheduleStore.observeSync()) { (now, days), syncs ->
        val day = days.firstOrNull { it.place.id == placeId } ?: return@combine null
        placeCardFactory.card(day, syncs.firstOrNull { it.sourceId == day.place.sourceId }, now)
    }
}

/**
 * The whole widget for [card] at the size in [LocalSize]: small, medium or large by [PlaceWidget]'s breakpoints. A
 * null [card] is a place that is missing or was deleted, which says so. A tap opens the app on the place's screen,
 * or on the main screen when there is no place.
 */
@Composable
fun PlaceWidgetContent(card: PlaceCard?) {
    val size = LocalSize.current
    val context = LocalContext.current
    val small = size.width < PlaceWidget.MEDIUM.width || size.height < PlaceWidget.MEDIUM.height
    Box(
        GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(Surface)
            .cornerRadius(if (small) 24.dp else 26.dp)
            .clickable(actionStartActivity(openIntent(context, card))),
    ) {
        when {
            card == null -> Deleted()
            small -> Small(card)
            else -> Larger(card, contentWidth = size.width - SidePadding * 2, large = size.height >= PlaceWidget.LARGE.height)
        }
    }
}

/** The intent of a tap: the app on the screen of [card]'s place, or on its main screen when there is no card. */
private fun openIntent(
    context: Context,
    card: PlaceCard?,
): Intent {
    val intent = Intent(context, MainActivity::class.java)
    if (card != null) {
        intent.putExtra(MainActivity.EXTRA_PLACE_ID, card.placeId)
        // Pending intents that differ only in their extras are one pending intent, so the place's URI keeps each
        // place's extra its own. Glance gives an intent without data a URI of the widget instead, and that is not
        // unique where it composes outside a widget, as GlanceRemoteViews does.
        intent.data = "outages-widget://place/${card.placeId}".toUri()
    }
    return intent
}

@Composable
private fun Deleted() {
    Column(
        GlanceModifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(LocalContext.current.getString(R.string.widget_place_deleted), style = text(13.sp, Ink2))
    }
}

/**
 * The name and group, and under them the state's glyph with the time of the next change. A state with no time, such as
 * «Графік невідомий», is set smaller so that it fits two cells.
 */
@Composable
private fun Small(card: PlaceCard) {
    val context = LocalContext.current
    Column(GlanceModifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(context.getString(R.string.place_label, card.name, card.group), style = text(12.sp, Ink2, FontWeight.Medium), maxLines = 1)
        val fontSize = if (card.lines.next != null) 19.sp else 14.sp
        StatusLine(card, GlanceModifier.padding(top = 2.dp), glyphHeight = 16.dp, gap = 6.dp, fontSize = fontSize)
    }
}

/** The medium and the [large] widget: a header with the pilot lamp, the status line, then the days at the bottom. */
@Composable
private fun Larger(
    card: PlaceCard,
    contentWidth: Dp,
    large: Boolean,
) {
    val context = LocalContext.current
    Column(
        GlanceModifier.fillMaxSize().padding(start = SidePadding, top = 14.dp, end = SidePadding, bottom = if (large) 14.dp else 10.dp),
    ) {
        Row(GlanceModifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                context.getString(R.string.place_label, card.name, card.group),
                GlanceModifier.defaultWeight(),
                style = text(13.sp, Ink, FontWeight.Medium),
                maxLines = 1,
            )
            if (card.status != PowerStatus.Unknown) Lamp(lit = card.status is PowerStatus.On)
        }
        StatusLine(card, GlanceModifier, glyphHeight = 24.dp, gap = 8.dp, fontSize = 30.sp)
        Spacer(GlanceModifier.defaultWeight())
        if (large) {
            DaySection(context.getString(R.string.day_today), card.today, contentWidth)
            DaySection(context.getString(R.string.day_tomorrow), card.tomorrow, contentWidth)
        } else {
            val ranges = card.today.ranges
            if (ranges != null) DayBar(card.today, ranges, contentWidth) else UnknownDay(card.today.text, contentWidth)
        }
    }
}

/**
 * The glyph of the state and the time of the next change, such as «до 16:30». The glyph carries the state in words
 * for a screen reader. When no change is known the line is the state itself, and the glyph says nothing more; an
 * unknown state has no glyph.
 */
@Composable
private fun StatusLine(
    card: PlaceCard,
    modifier: GlanceModifier,
    glyphHeight: Dp,
    gap: Dp,
    fontSize: TextUnit,
) {
    val context = LocalContext.current
    val next = card.lines.next
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val glyph =
            when (card.status) {
                is PowerStatus.On -> R.drawable.ic_widget_bolt
                is PowerStatus.Off -> R.drawable.ic_widget_bolt_off
                PowerStatus.Unknown -> null
            }
        if (glyph != null) {
            Image(
                ImageProvider(glyph),
                contentDescription = card.lines.headline.takeIf { next != null },
                modifier = GlanceModifier.size(glyphHeight * BoltAspect, glyphHeight),
                colorFilter = ColorFilter.tint(Ink),
            )
            Spacer(GlanceModifier.width(gap))
        }
        val line = if (next != null) context.getString(R.string.widget_until, next) else card.lines.headline
        Text(line, style = text(fontSize, Ink, FontWeight.Medium), maxLines = 1)
    }
}

/** The bolt glyphs are drawn on a 14 × 20 grid. */
private const val BoltAspect = 14f / 20f

/** A day's label with its ranges in words, then its bar, or its placeholder when the day is unknown. */
@Composable
private fun DaySection(
    label: String,
    day: DayView,
    contentWidth: Dp,
) {
    val ranges = day.ranges
    Row(GlanceModifier.fillMaxWidth().padding(top = 14.dp)) {
        Text(label, GlanceModifier.defaultWeight(), style = text(12.sp, Ink, FontWeight.Medium), maxLines = 1)
        if (ranges != null) Text(day.text, style = text(12.sp, Ink2), maxLines = 1)
    }
    if (ranges != null) DayBar(day, ranges, contentWidth) else UnknownDay(day.text, contentWidth)
}

/** The A2 scale of [day], 13 dp under what stands above it; a needle, when the day has one, rises into that gap. */
@Composable
private fun DayBar(
    day: DayView,
    ranges: List<TimeRange>,
    width: Dp,
) {
    val height = if (day.nowMinute != null) DayBarBitmap.HeightWithNeedle else DayBarBitmap.Height
    Spacer(GlanceModifier.height(13.dp - (height - DayBarBitmap.Height)))
    Drawn(GlanceModifier.fillMaxWidth().height(height), description = day.description) { colors, density ->
        DayBarBitmap.render(ranges, day.nowMinute, width.px(density), height.px(density), colors, density)
    }
}

/** The placeholder [text] of a day whose schedule is unknown, in a shallow well where its bar would be. */
@Composable
private fun UnknownDay(
    text: String,
    width: Dp,
) {
    Spacer(GlanceModifier.height(8.dp))
    Box(GlanceModifier.fillMaxWidth().height(WellHeight), contentAlignment = Alignment.CenterStart) {
        Drawn(GlanceModifier.fillMaxSize(), description = null) { colors, density ->
            ReliefBitmaps.well(width.px(density), WellHeight.px(density), colors, density)
        }
        Text(text, GlanceModifier.padding(horizontal = 12.dp), style = text(12.5.sp, Ink2), maxLines = 1)
    }
}

/** The pilot lamp: lit while there is power, an empty ring while there is none. It repeats the status line, so a screen reader skips it. */
@Composable
private fun Lamp(lit: Boolean) {
    Drawn(GlanceModifier.size(ReliefBitmaps.LampSize), description = null) { colors, density -> ReliefBitmaps.lamp(lit, colors, density) }
}

/**
 * A picture that [draw] makes for a palette, shown in the palette of the home screen's theme. From Android 12 the
 * widget holds both and the home screen picks one whenever its theme changes, as it does for the widget's colours;
 * before that the picture is drawn for the theme at the time of the update, as Glance resolves the colours then too.
 */
@Composable
private fun Drawn(
    modifier: GlanceModifier,
    description: String?,
    draw: (colors: OutagesColors, density: Float) -> Bitmap,
) {
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val views = RemoteViews(context.packageName, R.layout.place_widget_bitmap)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val light = Icon.createWithBitmap(draw(LightColors, density))
        val dark = Icon.createWithBitmap(draw(DarkColors, density))
        views.setIcon(R.id.place_widget_bitmap, "setImageIcon", light, dark)
    } else {
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        views.setImageViewBitmap(R.id.place_widget_bitmap, draw(if (night) DarkColors else LightColors, density))
    }
    AndroidRemoteViews(views, if (description != null) modifier.semantics { contentDescription = description } else modifier)
}

private fun Dp.px(density: Float): Int = (value * density).roundToInt()

private fun text(
    size: TextUnit,
    color: androidx.glance.unit.ColorProvider,
    weight: FontWeight = FontWeight.Normal,
) = TextStyle(color = color, fontSize = size, fontWeight = weight)
