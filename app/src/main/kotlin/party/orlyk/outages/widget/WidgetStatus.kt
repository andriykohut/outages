package party.orlyk.outages.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import party.orlyk.outages.R
import party.orlyk.outages.status.PowerStatus
import party.orlyk.outages.ui.state.PlaceCard

/** The bolt glyphs are drawn on a 14 × 20 grid. */
private const val BoltAspect = 14f / 20f

/** The gap between the time and a day after it on the same line, as a part of the time's size: about a word space. */
private const val DayGap = 0.26f

/** The most that a day's name takes of the size of the time it stands by, so that the time stays the larger of the two. */
private const val DayPart = 0.7f

/** What the rounding of several views to whole pixels can add to the width of a line. */
private val Rounding = 1.dp

/**
 * How a layout sets its status line: the full sizes of the time and of the day that may follow it, and the height of
 * the state's glyph and the gap after it as parts of the time's size, which keeps them in proportion to the time at
 * any font scale.
 */
internal class StatusStyle(
    val time: TextUnit,
    val day: TextUnit,
    val glyph: Float,
    val gap: Float,
)

/**
 * What a status line says. [main] is the time of the next change, such as «до 16:30», or the state itself when no
 * change is known, and [day] names the day of that time when it is not today. [glyph] is the drawable of the state,
 * null for an unknown or emergency state; [glyphDescription] is the state in words for a screen reader, null when
 * [main] says it.
 */
internal class StatusWords(
    val glyph: Int?,
    val glyphDescription: String?,
    val main: String,
    val day: String?,
)

/**
 * A status line set for the room it has: the [size] of its main words, whether the day stands under them and not
 * after them, and the [height] of the whole.
 */
internal class StatusSetting(
    val size: TextUnit,
    val dayUnder: Boolean,
    val height: Dp,
) {
    /** Whether the main words keep at least four fifths of their full size in [style]. */
    fun comfortable(style: StatusStyle): Boolean = size.value >= style.time.value * WidgetType.Comfortable
}

/** The status line of this card: the glyph of its state with the time of the next change, or with the state in words. */
internal fun PlaceCard.statusWords(context: Context): StatusWords {
    val time = lines.nextTime
    val glyph =
        when (status) {
            is PowerStatus.On -> R.drawable.ic_widget_bolt
            is PowerStatus.Off -> R.drawable.ic_widget_bolt_off
            PowerStatus.Unknown, PowerStatus.Emergency -> null
        }
    return if (time != null) {
        StatusWords(glyph, glyphDescription = lines.headline, main = context.getString(R.string.widget_until, time), day = lines.nextDay)
    } else {
        StatusWords(glyph, glyphDescription = null, main = lines.headline, day = null)
    }
}

/**
 * The widest status line there is, a time on the next day. A layout that is chosen by the room this line needs stays
 * the same layout from morning to evening.
 */
internal fun widestStatus(context: Context): StatusWords =
    StatusWords(
        glyph = R.drawable.ic_widget_bolt,
        glyphDescription = null,
        main = context.getString(R.string.widget_until, "00:00"),
        day = context.getString(R.string.tomorrow),
    )

/**
 * Sets [words] in [style] within [width] and [height], or returns null when they have no room there at any size.
 *
 * Nothing is cut: the main words shrink until the line fits. A day stands after the time on its line while the time
 * stays [comfortable][StatusSetting.comfortable] there, and otherwise under the time, when that leaves the time larger.
 */
internal fun WidgetType.setStatus(
    words: StatusWords,
    style: StatusStyle,
    width: Dp,
    height: Dp,
): StatusSetting? {
    val dayPlaces = if (words.day == null) listOf(false) else listOf(false, true)
    return dayPlaces.mapNotNull { set(words, style, width, height, dayUnder = it) }.preferred(style)
}

/**
 * Of these settings, which stand in order of preference, the first that is [comfortable][StatusSetting.comfortable],
 * or else the one with the largest main words; null when there are none.
 */
internal fun List<StatusSetting>.preferred(style: StatusStyle): StatusSetting? =
    firstOrNull { it.comfortable(style) } ?: maxByOrNull { it.size.value }

private fun WidgetType.set(
    words: StatusWords,
    style: StatusStyle,
    width: Dp,
    height: Dp,
    dayUnder: Boolean,
): StatusSetting? {
    val day = words.day
    val size =
        largest(style.time) { size ->
            val lead = lead(words, style, size)
            val line = lead + width(words.main, size, FontWeight.Medium) + Rounding
            val dayWidth = if (day != null) width(day, daySize(style, size), FontWeight.Medium) else 0.dp
            when {
                day == null -> line <= width && lineHeight(size) <= height
                dayUnder -> maxOf(line, lead + dayWidth) <= width && lineHeight(size) + lineHeight(daySize(style, size)) <= height
                else -> line + fontSize(size) * DayGap + dayWidth <= width && lineHeight(size) <= height
            }
        } ?: return null
    val dayLine = if (dayUnder) lineHeight(daySize(style, size)) else 0.dp
    return StatusSetting(size, dayUnder, lineHeight(size) + dayLine)
}

/** The width of the glyph and the gap after it before main words of [size], or nothing when [words] have no glyph. */
private fun WidgetType.lead(
    words: StatusWords,
    style: StatusStyle,
    size: TextUnit,
): Dp = if (words.glyph != null) fontSize(size) * (style.glyph * BoltAspect + style.gap) else 0.dp

/** The size of the day beside or under a time of [size]: its own, or a smaller one by a time that has shrunk. */
private fun daySize(
    style: StatusStyle,
    size: TextUnit,
): TextUnit = minOf(style.day.value, size.value * DayPart).sp

/**
 * The status line [words] as [setting] sets it: the glyph of the state, the main words, and the day after or under
 * them. The glyph carries the state in words for a screen reader when the main words are only a time.
 *
 * [place] is the place's name where the widget has no room to show it. A screen reader then hears it at the start of
 * the line: from the glyph, or from the main words when the state has no glyph.
 */
@Composable
internal fun StatusLine(
    words: StatusWords,
    style: StatusStyle,
    setting: StatusSetting,
    type: WidgetType,
    place: String? = null,
) {
    val font = type.fontSize(setting.size)
    val main = text(setting.size, Ink, FontWeight.Medium)
    val mainModifier =
        if (place != null && words.glyph == null) {
            GlanceModifier.semantics { contentDescription = "$place, ${words.main}" }
        } else {
            GlanceModifier
        }
    val daySize = daySize(style, setting.size)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (words.glyph != null) {
                val height = font * style.glyph
                Image(
                    ImageProvider(words.glyph),
                    contentDescription = listOfNotNull(place, words.glyphDescription).joinToString().ifEmpty { null },
                    modifier = GlanceModifier.size(height * BoltAspect, height),
                    colorFilter = ColorFilter.tint(Ink),
                )
                // Without a height Glance makes the gap as high as a line of its default text, which can be the tallest here.
                Spacer(GlanceModifier.size(font * style.gap, 1.dp))
            }
            if (words.day != null && !setting.dayUnder) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(words.main, mainModifier, style = main, maxLines = 1)
                    // A row has no baseline to align to, so the padding under the day lifts its baseline onto the time's.
                    val lift = type.descent(setting.size) - type.descent(daySize)
                    Text(
                        words.day,
                        GlanceModifier.padding(start = font * DayGap, bottom = lift),
                        style = text(daySize, Ink, FontWeight.Medium),
                        maxLines = 1,
                    )
                }
            } else {
                Text(words.main, mainModifier, style = main, maxLines = 1)
            }
        }
        if (words.day != null && setting.dayUnder) {
            val indent = type.lead(words, style, setting.size)
            Text(words.day, GlanceModifier.padding(start = indent), style = text(daySize, Ink, FontWeight.Medium), maxLines = 1)
        }
    }
}
