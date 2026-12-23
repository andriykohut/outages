package party.orlyk.outages.server.store

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.format.char
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import party.orlyk.outages.core.api.ApiJson
import party.orlyk.outages.core.api.SourceHealth
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import kotlin.time.Instant

/** The outcome of [VersionStore.record]. */
sealed interface RecordResult {
    /**
     * The store already held this content as its latest version, or this exact version and
     * [VersionStore.record] does not store it again. Nothing was stored.
     */
    data object Unchanged : RecordResult

    /**
     * The version was stored. [previousLatest] is the latest version for its source and date before the insert,
     * or null if there was none. [isNewLatest] is true when the stored version now is the latest, that is, its
     * `publishedAt` is later than or equal to that of [previousLatest] (or there was no previous version).
     */
    data class Inserted(
        val previousLatest: ScheduleVersion?,
        val isNewLatest: Boolean,
    ) : RecordResult
}

/**
 * Every distinct published [ScheduleVersion] per source and date, plus each source's fetch status, in one
 * SQLite database file that is created on first use.
 *
 * The latest version of a (source, date) is the one with the greatest `publishedAt`; among versions with
 * the same `publishedAt` the one stored last. All methods are safe to call from several threads.
 */
class VersionStore(
    dbPath: String,
) : AutoCloseable {
    private val connection: Connection =
        DriverManager.getConnection("jdbc:sqlite:$dbPath").also { connection ->
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA journal_mode = WAL")
                statement.execute(
                    """
                CREATE TABLE IF NOT EXISTS versions (
                    id INTEGER PRIMARY KEY,
                    source TEXT NOT NULL,
                    date TEXT NOT NULL,
                    published_at TEXT NOT NULL,
                    content_hash TEXT NOT NULL,
                    groups_json TEXT NOT NULL,
                    fetched_at TEXT NOT NULL,
                    emergency_json TEXT NOT NULL DEFAULT '[]',
                    UNIQUE (source, date, published_at, content_hash)
                )
                """,
                )
                val hasEmergency =
                    statement.executeQuery("PRAGMA table_info(versions)").use { columns ->
                        generateSequence { if (columns.next()) columns.getString("name") else null }.any { it == "emergency_json" }
                    }
                // The default lets an insert that does not name the column succeed, so a server without it can
                // run on the same file.
                if (!hasEmergency) statement.execute("ALTER TABLE versions ADD COLUMN emergency_json TEXT NOT NULL DEFAULT '[]'")
                statement.execute("CREATE INDEX IF NOT EXISTS versions_by_date ON versions (source, date, published_at)")
                statement.execute(
                    """
                CREATE TABLE IF NOT EXISTS source_status (
                    source TEXT PRIMARY KEY,
                    last_success TEXT,
                    last_error TEXT,
                    last_error_at TEXT
                )
                """,
                )
            }
        }

    /**
     * Stores [version], fetched at [fetchedAt], unless the store already has it.
     *
     * Returns [RecordResult.Unchanged], storing nothing, when the latest version for the same source and date has
     * the same content (regardless of `publishedAt`), or when a row with the same source, date, `publishedAt`
     * and content exists. The exception to the latter: a version with the latest one's `publishedAt` but other
     * [ScheduleVersion.emergency] groups is stored even if it was stored before, and becomes the latest, because
     * emergency shutdowns can start and end without the source changing its publication time.
     *
     * Otherwise inserts the version and returns [RecordResult.Inserted]. A version published earlier than the
     * latest one is kept in the history without becoming the latest. One published at the same time as the latest
     * does become the latest, because the source can correct a schedule without changing its publication time.
     */
    @Synchronized
    fun record(
        version: ScheduleVersion,
        fetchedAt: Instant,
    ): RecordResult {
        val contentHash = version.contentHash
        val previousLatest = latest(version.sourceId, version.date)
        if (previousLatest?.contentHash == contentHash) return RecordResult.Unchanged

        val emergencyChangedInPlace =
            previousLatest != null &&
                previousLatest.publishedAt == version.publishedAt &&
                previousLatest.emergency != version.emergency
        // REPLACE gives the returning version a new id, which wins the publishedAt tie.
        val onConflict = if (emergencyChangedInPlace) "REPLACE" else "IGNORE"
        val inserted =
            connection
                .prepareStatement(
                    """
            INSERT OR $onConflict INTO versions
                (source, date, published_at, content_hash, groups_json, fetched_at, emergency_json)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
                ).use { statement ->
                    statement.setString(1, version.sourceId)
                    statement.setString(2, version.date.toString())
                    statement.setString(3, PUBLISHED_AT_FORMAT.format(version.publishedAt))
                    statement.setString(4, contentHash)
                    statement.setString(5, ApiJson.json.encodeToString(GROUPS_SERIALIZER, version.groups))
                    statement.setString(6, fetchedAt.toString())
                    statement.setString(7, ApiJson.json.encodeToString(EMERGENCY_SERIALIZER, version.emergency))
                    statement.executeUpdate()
                }
        if (inserted == 0) return RecordResult.Unchanged

        return RecordResult.Inserted(
            previousLatest = previousLatest,
            isNewLatest = previousLatest == null || version.publishedAt >= previousLatest.publishedAt,
        )
    }

    /** The latest version published for [date] by [sourceId], or null if there is none. */
    @Synchronized
    fun latest(
        sourceId: String,
        date: LocalDate,
    ): ScheduleVersion? =
        connection
            .prepareStatement(
                """
            SELECT source, date, published_at, groups_json, emergency_json FROM versions
            WHERE source = ? AND date = ?
            ORDER BY published_at DESC, id DESC
            LIMIT 1
            """,
            ).use { statement ->
                statement.setString(1, sourceId)
                statement.setString(2, date.toString())
                statement.executeQuery().use { rows -> rows.versions().firstOrNull() }
            }

    /** The latest version of each date from [fromDate] onwards for [sourceId], ascending by date. */
    @Synchronized
    fun currentDays(
        sourceId: String,
        fromDate: LocalDate,
    ): List<ScheduleVersion> =
        connection
            .prepareStatement(
                """
            SELECT source, date, published_at, groups_json, emergency_json FROM (
                SELECT source, date, published_at, groups_json, emergency_json,
                    ROW_NUMBER() OVER (PARTITION BY date ORDER BY published_at DESC, id DESC) AS row_num
                FROM versions
                WHERE source = ? AND date >= ?
            )
            WHERE row_num = 1
            ORDER BY date
            """,
            ).use { statement ->
                statement.setString(1, sourceId)
                statement.setString(2, fromDate.toString())
                statement.executeQuery().use { rows -> rows.versions() }
            }

    /** True when the store holds no version for [sourceId]. */
    @Synchronized
    fun isEmpty(sourceId: String): Boolean =
        connection.prepareStatement("SELECT NOT EXISTS (SELECT 1 FROM versions WHERE source = ?)").use { statement ->
            statement.setString(1, sourceId)
            statement.executeQuery().use { rows -> rows.next() && rows.getBoolean(1) }
        }

    /** Deletes the versions of every source dated before [date] and returns how many were deleted. */
    @Synchronized
    fun pruneBefore(date: LocalDate): Int =
        connection.prepareStatement("DELETE FROM versions WHERE date < ?").use { statement ->
            statement.setString(1, date.toString())
            statement.executeUpdate()
        }

    /** Records that [sourceId] was fetched successfully at [at]. Its last error is kept. */
    @Synchronized
    fun markSuccess(
        sourceId: String,
        at: Instant,
    ) {
        connection
            .prepareStatement(
                """
            INSERT INTO source_status (source, last_success) VALUES (?, ?)
            ON CONFLICT (source) DO UPDATE SET last_success = excluded.last_success
            """,
            ).use { statement ->
                statement.setString(1, sourceId)
                statement.setString(2, at.toString())
                statement.executeUpdate()
            }
    }

    /** Records that fetching [sourceId] failed with [message] at [at]. Its last success is kept. */
    @Synchronized
    fun markError(
        sourceId: String,
        message: String,
        at: Instant,
    ) {
        connection
            .prepareStatement(
                """
            INSERT INTO source_status (source, last_error, last_error_at) VALUES (?, ?, ?)
            ON CONFLICT (source) DO UPDATE SET last_error = excluded.last_error, last_error_at = excluded.last_error_at
            """,
            ).use { statement ->
                statement.setString(1, sourceId)
                statement.setString(2, message)
                statement.setString(3, at.toString())
                statement.executeUpdate()
            }
    }

    /** The fetch status of [sourceId]; every field is null for a source that has not been marked yet. */
    @Synchronized
    fun health(sourceId: String): SourceHealth =
        connection
            .prepareStatement(
                "SELECT last_success, last_error, last_error_at FROM source_status WHERE source = ?",
            ).use { statement ->
                statement.setString(1, sourceId)
                statement.executeQuery().use { rows ->
                    if (rows.next()) {
                        SourceHealth(
                            id = sourceId,
                            lastSuccess = rows.getString(1)?.let(Instant.Companion::parse),
                            lastError = rows.getString(2),
                            lastErrorAt = rows.getString(3)?.let(Instant.Companion::parse),
                        )
                    } else {
                        SourceHealth(id = sourceId, lastSuccess = null, lastError = null, lastErrorAt = null)
                    }
                }
            }

    @Synchronized
    override fun close() = connection.close()

    /** Reads the remaining rows of a query selecting `source, date, published_at, groups_json, emergency_json`. */
    private fun ResultSet.versions(): List<ScheduleVersion> =
        buildList {
            while (next()) {
                add(
                    ScheduleVersion(
                        sourceId = getString(1),
                        date = LocalDate.parse(getString(2)),
                        publishedAt = PUBLISHED_AT_FORMAT.parse(getString(3)),
                        groups = ApiJson.json.decodeFromString(GROUPS_SERIALIZER, getString(4)),
                        emergency = ApiJson.json.decodeFromString(EMERGENCY_SERIALIZER, getString(5)),
                    ),
                )
            }
        }

    private companion object {
        /**
         * Fixed-width `yyyy-MM-ddTHH:mm:ss.SSSSSSSSS`, so that comparing the stored text orders by time and
         * every `LocalDateTime` round-trips. `LocalDateTime.toString()` omits zero seconds and fractions, which
         * would break both.
         */
        val PUBLISHED_AT_FORMAT =
            LocalDateTime.Format {
                date(LocalDate.Formats.ISO)
                char('T')
                hour()
                char(':')
                minute()
                char(':')
                second()
                char('.')
                secondFraction(9)
            }

        val GROUPS_SERIALIZER = MapSerializer(String.serializer(), ListSerializer(TimeRange.serializer()))
        val EMERGENCY_SERIALIZER = SetSerializer(String.serializer())
    }
}
