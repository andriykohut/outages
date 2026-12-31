package party.orlyk.outages.data.db

import androidx.room3.Dao
import androidx.room3.Delete
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

@Dao
interface PlaceDao {
    @Query("SELECT * FROM places ORDER BY position, createdAt, id")
    fun observeAll(): Flow<List<Place>>

    @Query("SELECT * FROM places ORDER BY position, createdAt, id")
    suspend fun all(): List<Place>

    @Query("SELECT * FROM places WHERE id = :id")
    suspend fun find(id: Long): Place?

    /** Inserts [place] and returns the id the database gave it. */
    @Insert
    suspend fun insert(place: Place): Long

    @Update
    suspend fun update(place: Place)

    /** A position after those of all places. */
    @Query("SELECT COALESCE(MAX(position), 0) + 1 FROM places")
    suspend fun nextPosition(): Int

    @Query("UPDATE places SET position = :position WHERE id = :id")
    suspend fun setPosition(
        id: Long,
        position: Int,
    )

    @Query("DELETE FROM places WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface GroupDayDao {
    @Query("SELECT * FROM group_days WHERE sourceId = :sourceId AND date = :date AND groupId = :groupId")
    suspend fun find(
        sourceId: String,
        date: LocalDate,
        groupId: String,
    ): GroupDay?

    @Upsert
    suspend fun upsert(day: GroupDay)

    /** The rows of [sourceId] on [date] that are under emergency. */
    @Query("SELECT * FROM group_days WHERE sourceId = :sourceId AND date = :date AND emergency")
    suspend fun underEmergency(
        sourceId: String,
        date: LocalDate,
    ): List<GroupDay>

    @Delete
    suspend fun delete(days: List<GroupDay>)

    /** Deletes the rows dated before [date] and returns how many there were. */
    @Query("DELETE FROM group_days WHERE date < :date")
    suspend fun deleteBefore(date: LocalDate): Int

    @Query("SELECT * FROM group_days WHERE date >= :date")
    fun observeFrom(date: LocalDate): Flow<List<GroupDay>>

    @Query("SELECT * FROM group_days WHERE date >= :date")
    suspend fun from(date: LocalDate): List<GroupDay>
}

@Dao
interface SourceSyncDao {
    @Query("SELECT * FROM source_sync")
    fun observeAll(): Flow<List<SourceSync>>

    @Query("SELECT * FROM source_sync WHERE sourceId = :sourceId")
    suspend fun find(sourceId: String): SourceSync?

    @Upsert
    suspend fun upsert(sync: SourceSync)
}
