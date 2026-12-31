package party.orlyk.outages.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.PlaceRepository
import java.io.File
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Opens a database of an earlier version, made from its exported schema, the way the app opens its own. Room's
 * MigrationTestHelper cannot be used here: under Robolectric it reads the schemas from the debug build's assets.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val file = context.getDatabasePath("migration-test.db")

    @Test
    fun placesKeepTheirSettingsAndGetPowerBackAlertsOff() =
        runTest {
            createVersion(1) {
                it.execSQL(
                    "INSERT INTO places (id, name, sourceId, groupId, changeAlerts, headsUpMinutes, createdAt) " +
                        "VALUES (7, 'Дім', 'loe', '3.1', 0, 45, 0)",
                )
            }

            val db = Room.databaseBuilder<OutagesDatabase>(context, file.path).build()
            try {
                val expected =
                    Place(
                        id = 7,
                        name = "Дім",
                        sourceId = "loe",
                        groupId = "3.1",
                        changeAlerts = false,
                        headsUpMinutes = 45,
                        powerBackAlerts = false,
                        createdAt = Instant.fromEpochMilliseconds(0),
                    )
                assertEquals(listOf(expected), db.placeDao().all())
            } finally {
                db.close()
            }
        }

    @Test
    fun version2PlacesGetTheCountdownOff() =
        runTest {
            createVersion(2) {
                it.execSQL(
                    "INSERT INTO places (id, name, sourceId, groupId, changeAlerts, headsUpMinutes, createdAt, powerBackAlerts) " +
                        "VALUES (7, 'Дім', 'loe', '3.1', 0, 45, 0, 1)",
                )
            }

            val db = Room.databaseBuilder<OutagesDatabase>(context, file.path).build()
            try {
                val expected =
                    Place(
                        id = 7,
                        name = "Дім",
                        sourceId = "loe",
                        groupId = "3.1",
                        changeAlerts = false,
                        headsUpMinutes = 45,
                        powerBackAlerts = true,
                        countdown = false,
                        createdAt = Instant.fromEpochMilliseconds(0),
                    )
                assertEquals(listOf(expected), db.placeDao().all())
            } finally {
                db.close()
            }
        }

    @Test
    fun version3DaysAreNotUnderEmergency() =
        runTest {
            createVersion(3) {
                it.execSQL(
                    "INSERT INTO group_days (sourceId, date, groupId, ranges, publishedAt, receivedAt) " +
                        "VALUES ('loe', '2026-12-16', '3.1', '[{\"start\":360,\"end\":570}]', '2026-12-16T08:00', 0)",
                )
            }

            val db = Room.databaseBuilder<OutagesDatabase>(context, file.path).build()
            try {
                val expected =
                    GroupDay(
                        sourceId = "loe",
                        date = LocalDate(2026, 12, 16),
                        groupId = "3.1",
                        ranges = listOf(TimeRange(360, 570)),
                        publishedAt = LocalDateTime(2026, 12, 16, 8, 0),
                        receivedAt = Instant.fromEpochMilliseconds(0),
                        emergency = false,
                    )
                assertEquals(listOf(expected), db.groupDayDao().from(LocalDate(2026, 12, 16)))
            } finally {
                db.close()
            }
        }

    @Test
    fun version4DaysHaveNoNotice() =
        runTest {
            createVersion(4) {
                it.execSQL(
                    "INSERT INTO group_days (sourceId, date, groupId, ranges, publishedAt, receivedAt, emergency) " +
                        "VALUES ('yasno-kyiv', '2026-12-16', '3.1', '[]', '2026-12-16T08:00', 0, 1)",
                )
            }

            val db = Room.databaseBuilder<OutagesDatabase>(context, file.path).build()
            try {
                val expected =
                    GroupDay(
                        sourceId = "yasno-kyiv",
                        date = LocalDate(2026, 12, 16),
                        groupId = "3.1",
                        ranges = emptyList(),
                        publishedAt = LocalDateTime(2026, 12, 16, 8, 0),
                        receivedAt = Instant.fromEpochMilliseconds(0),
                        emergency = true,
                        emergencyNoticeAt = null,
                    )
                assertEquals(listOf(expected), db.groupDayDao().from(LocalDate(2026, 12, 16)))
            } finally {
                db.close()
            }
        }

    @Test
    fun version5DaysDoNotSayWhetherAnOutageIsPossible() =
        runTest {
            createVersion(5) {
                it.execSQL(
                    "INSERT INTO group_days (sourceId, date, groupId, ranges, publishedAt, receivedAt, emergency, emergencyNoticeAt) " +
                        "VALUES ('mykolaiv', '2026-12-16', '3.1', '[]', '2026-12-16T08:00', 0, 0, '2026-12-16T09:32:30')",
                )
            }

            val db = Room.databaseBuilder<OutagesDatabase>(context, file.path).build()
            try {
                val expected =
                    GroupDay(
                        sourceId = "mykolaiv",
                        date = LocalDate(2026, 12, 16),
                        groupId = "3.1",
                        ranges = emptyList(),
                        publishedAt = LocalDateTime(2026, 12, 16, 8, 0),
                        receivedAt = Instant.fromEpochMilliseconds(0),
                        emergencyNoticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30),
                        possible = null,
                    )
                assertEquals(listOf(expected), db.groupDayDao().from(LocalDate(2026, 12, 16)))
            } finally {
                db.close()
            }
        }

    @Test
    fun version6PlacesKeepTheirOrderAndANewOneGoesLast() =
        runTest {
            createVersion(6) {
                it.execSQL(
                    "INSERT INTO places (id, name, sourceId, groupId, changeAlerts, headsUpMinutes, createdAt) " +
                        "VALUES (3, 'Дача', 'loe', '1.1', 1, 30, 2), (7, 'Дім', 'loe', '3.1', 1, 30, 1)",
                )
            }

            val db = Room.databaseBuilder<OutagesDatabase>(context, file.path).build()
            try {
                PlaceRepository(db, Clock.System).add("Робота", "loe", "2.1", changeAlerts = true, headsUpMinutes = 30)

                assertEquals(listOf("Дім", "Дача", "Робота"), db.placeDao().all().map { it.name })
            } finally {
                db.close()
            }
        }

    /** Creates the database of [version] from the schema that Room exported for it, then runs [fill] on it. */
    private fun createVersion(
        version: Int,
        fill: (SQLiteDatabase) -> Unit,
    ) {
        val schema =
            Json
                .parseToJsonElement(File("schemas/${OutagesDatabase::class.qualifiedName}/$version.json").readText())
                .jsonObject
                .getValue("database")
                .jsonObject
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            schema.getValue("entities").jsonArray.map { it.jsonObject }.forEach { entity ->
                val table = entity.getValue("tableName").jsonPrimitive.content
                db.execSQL(
                    entity
                        .getValue("createSql")
                        .jsonPrimitive.content
                        .replace("\${TABLE_NAME}", table),
                )
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            fill(db)
            db.version = version
        }
    }
}
