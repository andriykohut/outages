package party.orlyk.outages.server.store

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import org.junit.jupiter.api.io.TempDir
import party.orlyk.outages.core.api.SourceErrorKind
import party.orlyk.outages.core.api.SourceHealth
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class VersionStoreTest {
    @TempDir
    lateinit var tempDir: Path

    private val today = LocalDate(2026, 12, 17)
    private val fetchedAt = Instant.parse("2026-12-16T18:05:00Z")
    private val morning = mapOf("3.1" to listOf(TimeRange(360, 570)))
    private val evening = mapOf("3.1" to listOf(TimeRange(990, 1200)))

    private fun version(
        publishedAt: LocalDateTime,
        groups: Map<String, List<TimeRange>> = morning,
        date: LocalDate = today,
        sourceId: String = "loe",
    ) = ScheduleVersion(sourceId, date, publishedAt, groups)

    private fun december(day: Int) = LocalDate(2026, 12, day)

    private fun at(
        day: Int,
        hour: Int,
        minute: Int = 0,
    ) = LocalDateTime(2026, 12, day, hour, minute)

    private fun withStore(block: (VersionStore) -> Unit) = VersionStore(tempDir.resolve("outages.db").toString()).use(block)

    @Test
    fun firstRecordIsNewLatest() =
        withStore { store ->
            val v = version(at(16, 18))

            assertEquals(RecordResult.Inserted(previousLatest = null, isNewLatest = true), store.record(v, fetchedAt))
            assertEquals(v, store.latest("loe", today))
        }

    @Test
    fun sameContentLaterTimeIsUnchanged() =
        withStore { store ->
            val v = version(at(16, 18))
            store.record(v, fetchedAt)

            assertEquals(RecordResult.Unchanged, store.record(v.copy(publishedAt = at(17, 7)), fetchedAt))
            assertEquals(v.publishedAt, store.latest("loe", today)?.publishedAt)
        }

    @Test
    fun changedContentReturnsPrevious() =
        withStore { store ->
            val v = version(at(16, 18))
            val changed = version(at(17, 7), evening)
            store.record(v, fetchedAt)

            assertEquals(RecordResult.Inserted(previousLatest = v, isNewLatest = true), store.record(changed, fetchedAt))
            assertEquals(changed, store.latest("loe", today))
        }

    @Test
    fun olderArrivalIsNotNewLatest() =
        withStore { store ->
            val newer = version(at(17, 7), evening)
            val older = version(at(16, 18))
            store.record(newer, fetchedAt)

            assertEquals(RecordResult.Inserted(previousLatest = newer, isNewLatest = false), store.record(older, fetchedAt))
            assertEquals(newer, store.latest("loe", today))
        }

    @Test
    fun duplicateIsUnchanged() =
        withStore { store ->
            val v = version(at(16, 18))
            store.record(v, fetchedAt)

            assertEquals(RecordResult.Unchanged, store.record(v, fetchedAt))
        }

    @Test
    fun replayedOlderVersionIsUnchanged() =
        withStore { store ->
            val first = version(at(16, 18))
            store.record(first, fetchedAt)
            store.record(version(at(17, 7), evening), fetchedAt)

            assertEquals(RecordResult.Unchanged, store.record(first, fetchedAt))
        }

    @Test
    fun laterArrivalWinsPublishedAtTie() =
        withStore { store ->
            val first = version(at(16, 18))
            val sameMinuteCorrection = version(at(16, 18), evening)
            store.record(first, fetchedAt)

            assertEquals(
                RecordResult.Inserted(previousLatest = first, isNewLatest = true),
                store.record(sameMinuteCorrection, fetchedAt),
            )
            assertEquals(sameMinuteCorrection, store.latest("loe", today))
            assertEquals(listOf(sameMinuteCorrection), store.currentDays("loe", today))
        }

    @Test
    fun versionReturningAfterTieCorrectionIsUnchanged() =
        withStore { store ->
            val first = version(at(16, 18))
            val sameMinuteCorrection = version(at(16, 18), evening)
            store.record(first, fetchedAt)
            store.record(sameMinuteCorrection, fetchedAt)

            assertEquals(RecordResult.Unchanged, store.record(first, fetchedAt))
            assertEquals(sameMinuteCorrection, store.latest("loe", today))
            assertEquals(listOf(sameMinuteCorrection), store.currentDays("loe", today))
        }

    @Test
    fun emergencyRoundTrips() =
        withStore { store ->
            val v = version(at(16, 18)).copy(emergency = setOf("1.1", "6.2"))
            store.record(v, fetchedAt)

            assertEquals(v, store.latest("loe", today))
            assertEquals(listOf(v), store.currentDays("loe", today))
        }

    @Test
    fun noticeRoundTrips() =
        withStore { store ->
            val v = version(at(17, 9, 32)).copy(emergencyNoticeAt = LocalDateTime(2026, 12, 17, 9, 32, 30))
            store.record(v, fetchedAt)

            assertEquals(v, store.latest("loe", today))
            assertEquals(listOf(v), store.currentDays("loe", today))
        }

    @Test
    fun possibleHoursRoundTrip() =
        withStore { store ->
            val none = version(at(16, 18)).copy(possible = mapOf("3.1" to emptyList()))
            val some = none.copy(possible = evening)
            store.record(version(at(16, 18)), fetchedAt)

            for (v in listOf(none, some)) {
                assertEquals(true, (store.record(v, fetchedAt) as RecordResult.Inserted).isNewLatest)
                assertEquals(v, store.latest("loe", today))
                assertEquals(listOf(v), store.currentDays("loe", today))
            }
        }

    @Test
    fun opensADatabaseFromBeforeTheNotice() {
        val v = version(at(16, 18)).copy(emergency = setOf("1.1"))
        DriverManager.getConnection("jdbc:sqlite:${tempDir.resolve("outages.db")}").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TABLE versions (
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
                statement.execute(
                    """
                    INSERT INTO versions (source, date, published_at, content_hash, groups_json, fetched_at, emergency_json)
                    VALUES ('loe', '2026-12-17', '2026-12-16T18:00:00.000000000', '${v.contentHash}',
                        '{"3.1":[{"start":360,"end":570}]}', '$fetchedAt', '["1.1"]')
                    """,
                )
            }
        }

        withStore { store ->
            assertEquals(v, store.latest("loe", today))
            assertEquals(RecordResult.Unchanged, store.record(v, fetchedAt))
        }
        withStore { assertEquals(v, it.latest("loe", today)) }
    }

    @Test
    fun opensADatabaseFromBeforeEmergency() {
        val v = version(at(16, 18))
        DriverManager.getConnection("jdbc:sqlite:${tempDir.resolve("outages.db")}").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TABLE versions (
                        id INTEGER PRIMARY KEY,
                        source TEXT NOT NULL,
                        date TEXT NOT NULL,
                        published_at TEXT NOT NULL,
                        content_hash TEXT NOT NULL,
                        groups_json TEXT NOT NULL,
                        fetched_at TEXT NOT NULL,
                        UNIQUE (source, date, published_at, content_hash)
                    )
                    """,
                )
                statement.execute(
                    """
                    INSERT INTO versions (source, date, published_at, content_hash, groups_json, fetched_at)
                    VALUES ('loe', '2026-12-17', '2026-12-16T18:00:00.000000000', '${v.contentHash}',
                        '{"3.1":[{"start":360,"end":570}]}', '$fetchedAt')
                    """,
                )
            }
        }

        withStore { store ->
            assertEquals(v, store.latest("loe", today))
            assertEquals(RecordResult.Unchanged, store.record(v, fetchedAt))
        }
        withStore { assertEquals(v, it.latest("loe", today)) }
    }

    @Test
    fun publishedAtRoundTripsAndOrdersByTime() =
        withStore { store ->
            val onTheMinute = version(LocalDateTime(2026, 12, 16, 18, 0))
            val withSeconds = version(LocalDateTime(2026, 12, 16, 18, 0, 30, 5_000_000), evening)
            store.record(withSeconds, fetchedAt)

            assertEquals(RecordResult.Inserted(withSeconds, isNewLatest = false), store.record(onTheMinute, fetchedAt))
            assertEquals(withSeconds, store.latest("loe", today))
        }

    @Test
    fun latestIsScopedToSourceAndDate() =
        withStore { store ->
            val v = version(at(16, 18))
            store.record(v, fetchedAt)

            assertNull(store.latest("other", today))
            assertNull(store.latest("loe", today.plus(1, DateTimeUnit.DAY)))
        }

    @Test
    fun currentDaysPicksLatestPerDate() =
        withStore { store ->
            store.record(version(at(14, 18), date = december(15)), fetchedAt)
            store.record(version(at(15, 7), evening, date = december(15)), fetchedAt)
            store.record(version(at(15, 18), date = december(16)), fetchedAt)
            val latest16 = version(at(16, 7), evening, date = december(16))
            store.record(latest16, fetchedAt)
            val only17 = version(at(16, 18), date = december(17))
            store.record(only17, fetchedAt)
            store.record(version(at(16, 18), date = december(17), sourceId = "other"), fetchedAt)

            assertEquals(listOf(latest16, only17), store.currentDays("loe", december(16)))
        }

    @Test
    fun pruneDeletesOldDates() =
        withStore { store ->
            val old = version(LocalDateTime(2025, 11, 30, 18, 0), date = LocalDate(2025, 12, 1))
            val recent = version(at(15, 18), date = LocalDate(2026, 12, 16))
            store.record(old, fetchedAt)
            store.record(recent, fetchedAt)

            assertEquals(1, store.pruneBefore(LocalDate(2025, 12, 16)))
            assertNull(store.latest("loe", old.date))
            assertEquals(recent, store.latest("loe", recent.date))
            assertEquals(0, store.pruneBefore(LocalDate(2025, 12, 16)))
        }

    @Test
    fun isEmptyIsPerSource() =
        withStore { store ->
            assertTrue(store.isEmpty("loe"))

            store.record(version(at(16, 18)), fetchedAt)

            assertFalse(store.isEmpty("loe"))
            assertTrue(store.isEmpty("other"))
        }

    @Test
    fun survivesReopen() {
        val v = version(at(16, 18))
        withStore { it.record(v, fetchedAt) }

        withStore { store ->
            assertEquals(v, store.latest("loe", today))
            assertEquals(RecordResult.Unchanged, store.record(v, fetchedAt))
        }
    }

    @Test
    fun healthReflectsMarks() {
        val errorAt = Instant.parse("2026-12-16T18:00:00Z")
        val successAt = Instant.parse("2026-12-16T18:02:00Z")
        val laterErrorAt = Instant.parse("2026-12-16T18:04:00Z")
        withStore { store ->
            assertEquals(SourceHealth("loe", null, null, null), store.health("loe"))

            store.markError("loe", SourceErrorKind.UNREACHABLE, "HTTP 503", errorAt)
            assertEquals(SourceHealth("loe", null, "HTTP 503", errorAt, SourceErrorKind.UNREACHABLE), store.health("loe"))

            store.markSuccess("loe", successAt)
            assertEquals(SourceHealth("loe", successAt, "HTTP 503", errorAt, SourceErrorKind.UNREACHABLE), store.health("loe"))
            assertEquals(SourceHealth("other", null, null, null), store.health("other"))

            store.markError("loe", SourceErrorKind.FORMAT, "unknown line", laterErrorAt)
        }
        withStore { store ->
            assertEquals(
                SourceHealth("loe", successAt, "unknown line", laterErrorAt, SourceErrorKind.FORMAT),
                store.health("loe"),
            )
        }
    }

    @Test
    fun opensADatabaseFromBeforeErrorKinds() {
        val errorAt = Instant.parse("2026-12-16T18:00:00Z")
        val successAt = Instant.parse("2026-12-16T18:02:00Z")
        val database = "jdbc:sqlite:${tempDir.resolve("outages.db")}"
        DriverManager.getConnection(database).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    "CREATE TABLE source_status (source TEXT PRIMARY KEY, last_success TEXT, last_error TEXT, last_error_at TEXT)",
                )
                statement.execute("INSERT INTO source_status VALUES ('loe', '$successAt', 'HTTP 503', '$errorAt')")
            }
        }

        withStore { store ->
            assertEquals(SourceHealth("loe", successAt, "HTTP 503", errorAt, lastErrorKind = null), store.health("loe"))
            store.markError("loe", SourceErrorKind.FORMAT, "unknown line", errorAt)
            assertEquals(SourceErrorKind.FORMAT, store.health("loe").lastErrorKind)
        }
        // A server from before the column still writes to the same file.
        DriverManager.getConnection(database).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("INSERT INTO source_status (source, last_error, last_error_at) VALUES ('rivne', 'x', '$errorAt')")
            }
        }
        withStore { assertEquals(SourceHealth("rivne", null, "x", errorAt, lastErrorKind = null), it.health("rivne")) }
    }

    @Test
    fun groupVersionsHaveTheGroupAlone() =
        withStore { store ->
            val other = "3.2" to listOf(TimeRange(0, 60))
            val first = version(at(16, 18), morning + other)
            val second = version(at(17, 7), evening + other).copy(emergencyNoticeAt = at(17, 7), possible = morning)
            val third = version(at(17, 9), mapOf(other)).copy(emergency = setOf("3.1", "3.3"))
            for (v in listOf(second, first, third)) store.record(v, fetchedAt)
            store.record(version(at(17, 20), date = december(18)), fetchedAt)
            store.record(version(at(17, 7), sourceId = "other"), fetchedAt)

            assertEquals(
                listOf(
                    version(at(16, 18)),
                    version(at(17, 7), evening).copy(emergencyNoticeAt = at(17, 7)),
                    version(at(17, 9), emptyMap()).copy(emergency = setOf("3.1")),
                ),
                store.groupVersions("loe", "3.1", fromDate = december(10), toDate = today),
            )
            assertEquals(emptyList(), store.groupVersions("loe", "3.1", fromDate = december(10), toDate = december(16)))
        }

    @Test
    fun readDaysAreTheDaysOfSuccessInKyiv() =
        withStore { store ->
            // 00:30 on the 29th in Kyiv.
            repeat(2) { store.markSuccess("rivne", Instant.parse("2026-12-28T22:30:00Z")) }
            store.markError("rivne", SourceErrorKind.FORMAT, "unknown line", Instant.parse("2026-12-30T10:00:00Z"))
            store.markSuccess("rivne", Instant.parse("2026-12-31T10:00:00Z"))
            store.markSuccess("loe", Instant.parse("2026-12-30T10:00:00Z"))

            assertEquals(setOf(december(29), december(31)), store.readDays("rivne", december(1), december(31)))
            assertEquals(setOf(december(31)), store.readDays("rivne", december(30), december(31)))
        }

    @Test
    fun pruneDeletesOldReadDays() =
        withStore { store ->
            store.markSuccess("loe", Instant.parse("2026-12-16T10:00:00Z"))
            store.markSuccess("loe", Instant.parse("2026-12-17T10:00:00Z"))

            assertEquals(0, store.pruneBefore(today))
            assertEquals(setOf(today), store.readDays("loe", december(1), december(31)))
        }

    @Test
    fun fillsReadDaysOfADatabaseFromBeforeThem() {
        val database = "jdbc:sqlite:${tempDir.resolve("outages.db")}"
        withStore { store ->
            store.record(version(at(23, 18), date = december(24)), fetchedAt)
            store.record(version(at(27, 5), date = december(27)), fetchedAt)
            for (source in listOf("loe", "rivne")) store.markSuccess(source, Instant.parse("2026-12-29T10:00:00Z"))
        }
        DriverManager.getConnection(database).use { connection ->
            connection.createStatement().use { it.execute("DROP TABLE read_days") }
        }

        val filled = (24..29).map(::december).toSet()
        withStore { store ->
            assertEquals(filled, store.readDays("loe", december(1), december(31)))
            assertEquals(emptySet(), store.readDays("rivne", december(1), december(31)))
            store.markSuccess("loe", Instant.parse("2026-12-31T10:00:00Z"))
        }
        withStore { assertEquals(filled + december(31), it.readDays("loe", december(1), december(31))) }
    }
}
