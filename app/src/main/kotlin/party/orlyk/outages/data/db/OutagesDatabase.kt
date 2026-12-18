package party.orlyk.outages.data.db

import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.RoomDatabase

/** The app's local store: the saved places, the schedules fetched for their groups and the freshness of each source. */
@Database(
    entities = [Place::class, GroupDay::class, SourceSync::class],
    version = 1,
    exportSchema = true,
)
@ColumnTypeConverters(Converters::class)
abstract class OutagesDatabase : RoomDatabase() {
    abstract fun placeDao(): PlaceDao

    abstract fun groupDayDao(): GroupDayDao

    abstract fun sourceSyncDao(): SourceSyncDao
}
