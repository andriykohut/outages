package party.orlyk.outages.core.source

import party.orlyk.outages.core.model.TimeRange
import java.util.BitSet

/** The parts of these ranges that are in none of [others]. */
internal fun List<TimeRange>.without(others: List<TimeRange>): List<TimeRange> {
    val minutes = BitSet()
    forEach { minutes.set(it.start, it.end) }
    others.forEach { minutes.clear(it.start, it.end) }
    return ranges(minutes)
}

/** These ranges in chronological order, those that overlap or touch as one. */
internal fun List<TimeRange>.merged(): List<TimeRange> = without(emptyList())

/** The minutes that are set in [minutes], those without a gap between them as one range. */
internal fun ranges(minutes: BitSet): List<TimeRange> =
    generateSequence(minutes.nextSetBit(0)) { start -> minutes.nextSetBit(minutes.nextClearBit(start)) }
        .takeWhile { it >= 0 }
        .map { TimeRange(it, minutes.nextClearBit(it)) }
        .toList()
