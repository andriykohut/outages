package party.orlyk.outages.notify

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import party.orlyk.outages.R
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.status.MinutesPerDay

/** The most parts that Android draws; it replaces a bar that has more with one plain part. */
private const val MaxParts = 10

/** A stretch of the day bar, [minutes] long, with the power [off] or on. */
data class BarPart(
    val minutes: Int,
    val off: Boolean,
)

/**
 * The whole day as stretches with and without power, from midnight to midnight, for a day with the outages [ranges].
 *
 * A day with more outages than [MaxParts] can show loses some: first the ones that ended by [nowMinute], earliest first,
 * then the last ones of the day. The outage at [nowMinute], or else the next one, is always there.
 */
fun barParts(
    ranges: List<TimeRange>,
    nowMinute: Int,
): List<BarPart> {
    val shown = ranges.sortedBy { it.start }.toMutableList()
    while (true) {
        val parts = partsOf(shown)
        if (parts.size <= MaxParts) return parts
        if (shown.first().end <= nowMinute) shown.removeAt(0) else shown.removeAt(shown.lastIndex)
    }
}

private fun partsOf(ranges: List<TimeRange>): List<BarPart> {
    val parts = mutableListOf<BarPart>()

    fun add(
        minutes: Int,
        off: Boolean,
    ) {
        val last = parts.lastOrNull()
        when {
            minutes <= 0 -> Unit
            last?.off == off -> parts[parts.lastIndex] = BarPart(last.minutes + minutes, off)
            else -> parts += BarPart(minutes, off)
        }
    }
    var minute = 0
    for (range in ranges) {
        add(range.start - minute, off = false)
        add(range.end - maxOf(range.start, minute), off = true)
        minute = maxOf(minute, range.end)
    }
    add(MinutesPerDay - minute, off = false)
    return parts
}

/** The day bar of a day with the outages [ranges], its needle at [nowMinute]. Android draws it from version 16 on. */
internal fun countdownBar(
    context: Context,
    ranges: List<TimeRange>,
    nowMinute: Int,
): NotificationCompat.ProgressStyle {
    val on = ContextCompat.getColor(context, R.color.countdown_on)
    val off = ContextCompat.getColor(context, R.color.countdown_off)
    return NotificationCompat
        .ProgressStyle()
        .setProgressSegments(
            barParts(ranges, nowMinute).map { NotificationCompat.ProgressStyle.Segment(it.minutes).setColor(if (it.off) off else on) },
        ).setProgress(nowMinute)
        .setProgressTrackerIcon(IconCompat.createWithResource(context, R.drawable.ic_countdown_needle))
        .setStyledByProgress(false)
}
