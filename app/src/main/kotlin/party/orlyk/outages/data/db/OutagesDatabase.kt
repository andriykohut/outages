package party.orlyk.outages.data.db

import androidx.room3.AutoMigration
import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.RoomDatabase

/** The app's local store: the saved places, the schedules fetched for their groups and the freshness of each source. */
@Database(
    entities = [Place::class, GroupDay::class, SourceSync::class],
    version = 7,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
    ],
)
@ColumnTypeConverters(Converters::class)
abstract class OutagesDatabase : RoomDatabase() {
    abstract fun placeDao(): PlaceDao

    abstract fun groupDayDao(): GroupDayDao

    abstract fun sourceSyncDao(): SourceSyncDao
}
