package party.orlyk.outages.sync

import party.orlyk.outages.core.source.ScheduleSource

/** The sources that the app may read itself when the server cannot supply fresh data. */
fun interface FallbackReaders {
    /** The reader of [sourceId], or null if the app has none for it. */
    fun reader(sourceId: String): ScheduleSource?
}
