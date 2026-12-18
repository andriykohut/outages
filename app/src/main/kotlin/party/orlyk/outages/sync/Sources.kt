package party.orlyk.outages.sync

import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.loe.LoeSource

/** The outage-schedule sources the app knows. */
object Sources {
    val all: List<SourceInfo> = listOf(LoeSource.INFO)

    /** The source with [id], or null if the app does not know it. */
    fun info(id: String): SourceInfo? = all.firstOrNull { it.id == id }
}

/** The sources that the app may read itself when the server cannot supply fresh data. */
fun interface FallbackReaders {
    /** The reader of [sourceId], or null if the app has none for it. */
    fun reader(sourceId: String): ScheduleSource?
}
