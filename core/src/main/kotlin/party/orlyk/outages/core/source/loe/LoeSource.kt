package party.orlyk.outages.core.source.loe

import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.source.ArchiveResult
import party.orlyk.outages.core.source.ArchiveSource
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo

/**
 * The Lvivoblenergo source: today's and tomorrow's schedules and the archive of earlier versions.
 *
 * Reads the items through [client] using the ids in [LoeItemIds]' defaults. LOE can renumber its
 * menu items, so when an item fetch answers 404 or returns an item with another name than
 * expected, the source looks the ids up in the menu once, keeps them for later calls, and
 * retries that item once. Calls are expected to be sequential; overlapping calls are safe but
 * may each fetch the menu.
 */
class LoeSource(
    private val client: LoeClient,
) : ScheduleSource,
    ArchiveSource {
    override val info: SourceInfo get() = INFO

    @Volatile
    private var ids = LoeItemIds()

    /**
     * Returns the parsed Today and Tomorrow schedules, in that order, leaving out an item whose
     * document is empty because LOE has not published it yet. Both items are fetched even when the
     * first does not parse; each document that does not parse is reported in
     * [CurrentResult.parseFailures].
     */
    override suspend fun fetchCurrent(): CurrentResult {
        val versions = mutableListOf<ScheduleVersion>()
        val parseFailures = mutableListOf<ScheduleParseException>()
        for ((name, idOf) in listOf(TODAY_ITEM_NAME to LoeItemIds::today, TOMORROW_ITEM_NAME to LoeItemIds::tomorrow)) {
            val item = fetchItem(name, idOf, ITEM_MAX_BYTES)
            try {
                parse(item)?.let(versions::add)
            } catch (e: ScheduleParseException) {
                parseFailures += e
            }
        }
        return CurrentResult(versions, parseFailures)
    }

    /**
     * Returns the archived versions that parse; children with an empty document are skipped and
     * children that do not parse are counted in [ArchiveResult.unparseable].
     */
    override suspend fun fetchArchive(): ArchiveResult {
        val archive = fetchItem(ARCHIVE_ITEM_NAME, LoeItemIds::archive, ARCHIVE_MAX_BYTES)
        var unparseable = 0
        val versions =
            archive.children.mapNotNull { child ->
                try {
                    parse(child)
                } catch (_: ScheduleParseException) {
                    unparseable++
                    null
                }
            }
        return ArchiveResult(versions, unparseable)
    }

    private fun parse(item: LoeItem): ScheduleVersion? = LoeScheduleParser.parse(item.rawHtml.orEmpty())

    private suspend fun fetchItem(
        name: String,
        idOf: (LoeItemIds) -> Int,
        maxBytes: Long,
    ): LoeItem {
        fetchExpected(name, idOf(ids), maxBytes)?.let { return it }
        ids = client.resolveItemIds()
        return fetchExpected(name, idOf(ids), maxBytes)
            ?: throw SourceFetchException("LOE item \"$name\" is missing or renamed even after re-reading the menu")
    }

    /** Returns the item with [id] if it exists and is named [name], null if it is absent or named otherwise. */
    private suspend fun fetchExpected(
        name: String,
        id: Int,
        maxBytes: Long,
    ): LoeItem? {
        val item =
            try {
                client.fetchItem(id, maxBytes)
            } catch (_: LoeNotFoundException) {
                return null
            }
        return item.takeIf { it.name == name }
    }

    companion object {
        val INFO =
            SourceInfo(
                id = LoeScheduleParser.SOURCE_ID,
                name = "Львівобленерго",
                region = "Львівська область",
                groups = LoeScheduleParser.GROUPS,
                capabilities =
                    setOf(
                        Capability.SCHEDULE,
                        Capability.ADDRESS_LOOKUP,
                        Capability.LIVE_OUTAGES,
                        Capability.ARCHIVE,
                    ),
            )

        private const val ITEM_MAX_BYTES = 1L shl 20
        private const val ARCHIVE_MAX_BYTES = 16L shl 20
    }
}
