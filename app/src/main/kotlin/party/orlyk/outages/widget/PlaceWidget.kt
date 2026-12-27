package party.orlyk.outages.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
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
import kotlinx.coroutines.flow.map
import party.orlyk.outages.MainActivity
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.R
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.di.AppGraph
import party.orlyk.outages.status.PowerStatus
import party.orlyk.outages.status.isKnown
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
internal val Ink = ColorProvider(day = LightColors.ink, night = DarkColors.ink)
internal val Ink2 = ColorProvider(day = LightColors.ink2, night = DarkColors.ink2)

private val SmallStatus = StatusStyle(time = 19.sp, day = 12.sp, glyph = 16f / 19, gap = 6f / 19, caution = 13f / 19)
private val LargerStatus = StatusStyle(time = 30.sp, day = 13.sp, glyph = 24f / 30, gap = 8f / 30, caution = 19f / 30)

private val SmallNameSize = 12.sp
private val HeaderSize = 13.sp
private val LabelSize = 12.sp
private val PlaceholderSize = 12.5.sp
private val MessageSize = 13.sp

/** The side padding of a small widget, and the least room it keeps above and below its lines. */
private val SmallSidePadding = 16.dp
private val SmallEdge = 4.dp

/** The gap between the name and the status line of a small widget. */
private val NameGap = 2.dp

/** The paddings of a medium or large widget; the side padding sets how wide its day bars are drawn. */
private val SidePadding = 20.dp
private val TopPadding = 14.dp
private val MediumBottomPadding = 10.dp
private val LargeBottomPadding = 14.dp

/** The room kept between a place's name and the lamp beside it. */
private val LampGap = 8.dp

/**
 * The gaps above a day's label, above its bar, and above the well that stands in for a bar. The gap above a label is
 * the least one: the room a widget has left over is added to it. The mockups' 14 dp there would keep the large layout
 * from a widget as high as theirs, 249 dp, because the lines of a text view are higher than the mockups' lines.
 */
private val LabelGap = 8.dp
private val BarGap = 13.dp
private val WellGap = 8.dp

/** The least gap between words at the two ends of a row: a day's label and its ranges, or the name and the notice. */
private val RangesGap = 12.dp

/** The placeholder well: its height around one line of text, and the padding of its text above and below, and at the sides. */
private val WellHeight = 35.dp
private val WellPadding = 9.dp
private val WellSidePadding = 12.dp

/**
 * The home-screen widget of one saved place: its state and the time of the next change, and where there is room the
 * A2 scale of today, then of tomorrow. Which place it shows is kept in the widget's own state.
 *
 * It is composed for the exact sizes the home screen reports, and shows the most that fits each of them at the user's
 * font scale. The day bars are bitmaps drawn for the width they are shown at: one drawn for a responsive bucket
 * would be stretched to the real width, hour labels and all.
 */
class PlaceWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(
        context: Context,
        id: GlanceId,
    ) {
        val graph = (context.applicationContext as OutagesApp).graph
        val shownFirst = getAppWidgetState<Preferences>(context, id)[PlaceIdKey]
        val first = shownFirst to graph.widgetCard(shownFirst).first()
        val setup = setupIntent(context, GlanceAppWidgetManager(context).getAppWidgetId(id))
        provideContent {
            // update() and updateAll() do not run this function again while the session lives, so the card is
            // observed here: a choice in the configuration activity changes the state, and an edit changes the data.
            PlaceWidgetOf(currentState(PlaceIdKey), first, graph::widgetCard, setup)
        }
    }
}

/**
 * The widget of the place with [placeId], which shows each card that [cards] loads for that id. It starts with
 * [first], an id and the card loaded for it. A widget with no id asks for a place, and a tap opens [setup].
 *
 * The card of a newly chosen place arrives a moment after its id, and until then the widget shows what it showed:
 * a place is deleted when the card loaded for its own id is missing, not while that card is on its way.
 */
@Composable
internal fun PlaceWidgetOf(
    placeId: Long?,
    first: Pair<Long?, PlaceCard?>,
    cards: (Long?) -> Flow<PlaceCard?>,
    setup: Intent,
) {
    val context = contextOfCurrentConfiguration()
    val loaded by remember(placeId, context) { cards(placeId).map { placeId to it } }.collectAsState(first)
    val (loadedFor, card) = loaded
    CompositionLocalProvider(LocalContext provides context) {
        PlaceWidgetContent(card, setup.takeIf { loadedFor == null })
    }
}

/**
 * [LocalContext], as a new object after each change of the configuration, such as another language. The resources of
 * the app's context change in place, which on its own makes nothing that has read them compose again.
 */
@Composable
private fun contextOfCurrentConfiguration(): Context {
    val base = LocalContext.current
    var current by remember(base) { mutableStateOf(base) }
    DisposableEffect(base) {
        val callbacks =
            object : ComponentCallbacks {
                override fun onConfigurationChanged(newConfig: Configuration) {
                    current = ContextWrapper(base)
                }

                @Deprecated("Deprecated in Java")
                override fun onLowMemory() = Unit
            }
        base.registerComponentCallbacks(callbacks)
        onDispose { base.unregisterComponentCallbacks(callbacks) }
    }
    return current
}

/**
 * The card of the place with [placeId], built again every minute and whenever the place, its schedule, its source's
 * freshness or the list of sources changes; null when there is no id or no place with it.
 */
private fun AppGraph.widgetCard(placeId: Long?): Flow<PlaceCard?> {
    if (placeId == null) return flowOf(null)
    val ticks = minuteTicksWithDay(clock, placeRepository::observePlaceDays)
    return combine(ticks, scheduleStore.observeSync(), sourceList.observe()) { (now, days), syncs, sources ->
        val day = days.firstOrNull { it.place.id == placeId } ?: return@combine null
        placeCardFactory.card(day, syncs.firstOrNull { it.sourceId == day.place.sourceId }, now, sources)
    }
}

/** The layouts of the widget, from the one that shows least. */
private enum class Layout { Small, Medium, Large }

/**
 * The heights of the parts of a medium or large widget [width] wide inside its padding, at the user's font scale,
 * where [status] is the room kept for the status line; and from them the heights that the two layouts need.
 */
private class Measures(
    context: Context,
    type: WidgetType,
    width: Dp,
    val status: Dp,
) {
    /** The row of the place's name and the lamp. */
    val header: Dp = max(ReliefBitmaps.LampWell, type.lineHeight(HeaderSize))

    /** A day's label with the gap above it. */
    val label: Dp = LabelGap + type.lineHeight(LabelSize)

    // A day takes the room of the tallest of its forms, a bar or any placeholder, so that the layout does not
    // change when a schedule arrives or a day ends.
    private val day =
        listOf(R.string.today_unknown, R.string.tomorrow_unpublished, R.string.day_emergency)
            .maxOf { WellGap + type.placeholder(context.getString(it), width).height }
            .let { max(it, BarGap + DayBarBitmap.Height) }

    val medium: Dp = TopPadding + header + status + day + MediumBottomPadding
    val large: Dp = TopPadding + header + status + (label + day) * 2 + LargeBottomPadding
}

/** A placeholder set in its well: the [size] of its text and the [height] of the well. */
private class Placeholder(
    val size: TextUnit,
    val height: Dp,
)

/**
 * Sets the placeholder [words] in a well [width] wide: on one line while they stay comfortable there, and otherwise
 * on two, smaller if they must be.
 */
private fun WidgetType.placeholder(
    words: String,
    width: Dp,
): Placeholder {
    val room = width - WellSidePadding * 2
    val onOneLine = largest(PlaceholderSize) { wrapped(words, it, FontWeight.Normal, room).lines == 1 }
    val size =
        onOneLine?.takeIf { it.value >= PlaceholderSize.value * WidgetType.Comfortable }
            ?: largest(PlaceholderSize) { wrapped(words, it, FontWeight.Normal, room).lines <= 2 }
            ?: smallest
    return Placeholder(size, max(WellHeight, wrapped(words, size, FontWeight.Normal, room).height + WellPadding * 2))
}

/**
 * The whole widget at the size in [LocalSize]. It shows the most that fits without cutting anything: the name and
 * the status alone, or with today's bar, or with today's and tomorrow's bars under their labels.
 *
 * A null [card] is a place that was deleted, which the widget says; a tap then opens the app. With [setup] it is a
 * widget whose place was never chosen: it asks for one, and a tap opens [setup], the choice of its place. A tap on a
 * card opens the app on the place's screen.
 */
@Composable
fun PlaceWidgetContent(
    card: PlaceCard?,
    setup: Intent? = null,
) {
    val size = LocalSize.current
    val context = LocalContext.current
    val type = WidgetType(context)
    // The layout goes by the widest status line, not by the one at hand, so that it is the same all day.
    val width = size.width - SidePadding * 2
    val reserved = type.setStatus(widestStatus(context), LargerStatus, width, Dp.Infinity)
    val measures = reserved?.takeIf { it.comfortable(LargerStatus) }?.let { Measures(context, type, width, it.height) }
    val layout =
        when {
            measures == null || size.height < measures.medium -> Layout.Small
            size.height < measures.large -> Layout.Medium
            else -> Layout.Large
        }
    val small = layout == Layout.Small
    // The home screen takes the colours of the surface's drawable from its theme of the moment. Before Android 12 it
    // has the widget's text and pictures in the theme of the last update only, so there the surface is tinted with
    // the colour of that update, which keeps its shape and gives up its rim.
    val tint = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) ColorFilter.tint(Surface) else null
    Box(
        GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(
                ImageProvider(if (small) R.drawable.place_widget_surface_small else R.drawable.place_widget_surface),
                colorFilter = tint,
            ).cornerRadius(if (small) 24.dp else 26.dp)
            .clickable(actionStartActivity(if (card == null && setup != null) setup else openIntent(context, card))),
    ) {
        when {
            card == null && setup != null -> Message(context.getString(R.string.widget_choose_place), Ink, FontWeight.Medium, size, type)
            card == null -> Message(context.getString(R.string.widget_place_deleted), Ink2, FontWeight.Normal, size, type)
            measures == null || small -> Small(card, size, type)
            else -> Larger(card, size, type, measures, large = layout == Layout.Large)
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

/** The intent that opens the choice of a place for the widget [appWidgetId], as the home screen does when it adds one. */
internal fun setupIntent(
    context: Context,
    appWidgetId: Int,
): Intent =
    Intent(context, WidgetConfigActivity::class.java)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        // The URI keeps the pending intent of each widget its own, as in openIntent.
        .setData("outages-widget://setup/$appWidgetId".toUri())

/** One line in the middle of a widget that has no place to show, set smaller where the widget is narrow or low. */
@Composable
private fun Message(
    words: String,
    color: androidx.glance.unit.ColorProvider,
    weight: FontWeight,
    size: DpSize,
    type: WidgetType,
) {
    val fitted =
        type.largest(MessageSize) {
            type.width(words, it, weight) <= size.width - SmallSidePadding * 2 && type.lineHeight(it) <= size.height - SmallEdge * 2
        }
    Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(words, style = text(fitted ?: type.smallest, color, weight), maxLines = 1)
    }
}

/**
 * The name and group, and under them the status line. Where the two do not fit one above the other, the name gives
 * way: the status line keeps a [comfortable][StatusSetting.comfortable] size if it can have one at all. A screen
 * reader hears the name all the same, from the status line.
 */
@Composable
private fun Small(
    card: PlaceCard,
    size: DpSize,
    type: WidgetType,
) {
    val context = LocalContext.current
    val words = card.statusWords(context)
    val width = size.width - SmallSidePadding * 2
    val height = size.height - SmallEdge * 2
    val underName = type.setStatus(words, SmallStatus, width, height - type.lineHeight(SmallNameSize) - NameGap)
    val alone = type.setStatus(words, SmallStatus, width, height)
    val setting = listOfNotNull(underName, alone).preferred(SmallStatus) ?: StatusSetting(type.smallest, dayUnder = false, height)
    val name = context.getString(R.string.place_label, card.name, card.group)
    val named = setting === underName
    Column(GlanceModifier.fillMaxSize().padding(horizontal = SmallSidePadding), verticalAlignment = Alignment.CenterVertically) {
        if (named) {
            Text(
                name,
                GlanceModifier.padding(bottom = NameGap),
                style = text(SmallNameSize, Ink2, FontWeight.Medium),
                maxLines = 1,
            )
        }
        StatusLine(words, SmallStatus, setting, type, place = name.takeUnless { named })
    }
}

/**
 * The medium and the [large] widget: a header with the pilot lamp, the status line, then the days at the bottom. The
 * room left over stands between them. A medium widget that is high enough names today and its ranges, as a large one
 * does for both days.
 *
 * With a notice of emergency shutdowns there is no lamp, and the header says so in its place when the words fit whole.
 */
@Composable
private fun Larger(
    card: PlaceCard,
    size: DpSize,
    type: WidgetType,
    measures: Measures,
    large: Boolean,
) {
    val context = LocalContext.current
    val words = card.statusWords(context)
    val width = size.width - SidePadding * 2
    val lamp = card.status.isKnown && card.noticeTime == null
    val name = context.getString(R.string.place_label, card.name, card.group)
    val notice = context.getString(R.string.notice_widget).takeIf { card.noticeTime != null && type.noticeFits(name, it, width) }
    val setting =
        type.setStatus(words, LargerStatus, width, measures.status) ?: StatusSetting(type.smallest, dayUnder = false, measures.status)
    val bottom = if (large) LargeBottomPadding else MediumBottomPadding
    Column(GlanceModifier.fillMaxSize().padding(start = SidePadding, top = TopPadding, end = SidePadding, bottom = bottom)) {
        Row(GlanceModifier.fillMaxWidth().height(measures.header), verticalAlignment = Alignment.CenterVertically) {
            Text(name, GlanceModifier.defaultWeight(), style = text(HeaderSize, Ink, FontWeight.Medium), maxLines = 1)
            if (notice != null) Text(notice, style = text(LabelSize, Ink2), maxLines = 1)
            if (lamp) Spacer(GlanceModifier.width(LampGap + ReliefBitmaps.LampWell))
        }
        StatusLine(words, LargerStatus, setting, type)
        Spacer(GlanceModifier.defaultWeight())
        if (large) {
            DayLabel(context.getString(R.string.day_today), card.today.rangesInWords(), width, type)
            Day(card.today, width, type)
            Spacer(GlanceModifier.defaultWeight())
            DayLabel(context.getString(R.string.day_tomorrow), card.tomorrow.rangesInWords(), width, type)
            Day(card.tomorrow, width, type)
        } else {
            val label = context.getString(R.string.day_today)
            val ranges = card.today.rangesInWords()
            if (ranges != null && size.height >= measures.medium + measures.label && type.rangesFit(label, ranges, width)) {
                DayLabel(label, ranges, width, type)
            }
            Day(card.today, width, type)
        }
    }
    if (lamp) {
        // The glow of a lit lamp spills over its well, and a row would cut it off there. So the lamp is laid over
        // the widget, with its well where the header row leaves room for it.
        val top = TopPadding + (measures.header - ReliefBitmaps.LampWell) / 2 - ReliefBitmaps.LampHalo
        Box(
            GlanceModifier.fillMaxSize().padding(top = top, end = SidePadding - ReliefBitmaps.LampHalo),
            contentAlignment = Alignment.TopEnd,
        ) {
            Lamp(lit = card.status is PowerStatus.On)
        }
    }
}

/** The ranges of this day in words, or null for a day without hours, which says why in place of its bar. */
private fun DayView.rangesInWords(): String? = text.takeIf { ranges != null }

/** Whether [notice] fits in the header row, [width] wide, whole after the whole [name]. */
private fun WidgetType.noticeFits(
    name: String,
    notice: String,
    width: Dp,
): Boolean = width(name, HeaderSize, FontWeight.Medium) + RangesGap + width(notice, LabelSize, FontWeight.Normal) <= width

/** Whether [ranges] in words fit on the line of the day's [label], [width] wide, whole. */
private fun WidgetType.rangesFit(
    label: String,
    ranges: String,
    width: Dp,
): Boolean = width(label, LabelSize, FontWeight.Medium) + RangesGap + width(ranges, LabelSize, FontWeight.Normal) <= width

/** A day's [label], and at the end of its line the day's [ranges] in words when all of them fit there. */
@Composable
private fun DayLabel(
    label: String,
    ranges: String?,
    width: Dp,
    type: WidgetType,
) {
    Row(GlanceModifier.fillMaxWidth().padding(top = LabelGap)) {
        Text(label, GlanceModifier.defaultWeight(), style = text(LabelSize, Ink, FontWeight.Medium), maxLines = 1)
        if (ranges != null && type.rangesFit(label, ranges, width)) Text(ranges, style = text(LabelSize, Ink2), maxLines = 1)
    }
}

/** The bar of [day], or its placeholder when the day has no hours. */
@Composable
private fun Day(
    day: DayView,
    width: Dp,
    type: WidgetType,
) {
    val ranges = day.ranges
    if (ranges != null) DayBar(day, ranges, width) else UnknownDay(day.text, width, type)
}

/** The A2 scale of [day], 13 dp under what stands above it; the rims and the needle, when there is one, rise into that gap. */
@Composable
private fun DayBar(
    day: DayView,
    ranges: List<TimeRange>,
    width: Dp,
) {
    val height = if (day.nowMinute != null) DayBarBitmap.HeightWithNeedle else DayBarBitmap.HeightWithRim
    Spacer(GlanceModifier.height(BarGap - (height - DayBarBitmap.Height)))
    Drawn(GlanceModifier.fillMaxWidth().height(height), description = day.description) { colors, density ->
        DayBarBitmap.render(ranges, day.nowMinute, width.px(density), height.px(density), colors, density, day.possible)
    }
}

/** The placeholder [words] of a day without hours, in a shallow well where its bar would be. */
@Composable
private fun UnknownDay(
    words: String,
    width: Dp,
    type: WidgetType,
) {
    val placeholder = type.placeholder(words, width)
    Spacer(GlanceModifier.height(WellGap))
    Box(GlanceModifier.fillMaxWidth().height(placeholder.height), contentAlignment = Alignment.CenterStart) {
        Drawn(GlanceModifier.fillMaxSize(), description = null) { colors, density ->
            ReliefBitmaps.well(width.px(density), placeholder.height.px(density), colors, density)
        }
        Text(words, GlanceModifier.padding(horizontal = WellSidePadding), style = text(placeholder.size, Ink2), maxLines = 2)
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

internal fun text(
    size: TextUnit,
    color: androidx.glance.unit.ColorProvider,
    weight: FontWeight = FontWeight.Normal,
) = TextStyle(color = color, fontSize = size, fontWeight = weight)
