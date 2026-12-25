package party.orlyk.outages.data

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.db.GroupDay
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.db.Place
import party.orlyk.outages.data.db.knownRanges
import kotlin.time.Clock

/**
 * A [place] with the outage ranges stored for its group today, tomorrow and yesterday. A null list means no schedule is
 * stored for that day (not fetched yet, not published yet, or pruned); an empty list means a published day without
 * outages. A day under emergency shutdowns has a null list too, and today and tomorrow have a flag that tells it apart.
 *
 * [todayNoticeAt] is when the source announced emergency shutdowns that [today]'s hours leave out, or null if it did not.
 *
 * [todayPossible] and [tomorrowPossible] are the hours in which an outage is only possible: null when the source does not
 * mark them or no schedule is stored for the day.
 */
data class PlaceDays(
    val place: Place,
    val today: List<TimeRange>?,
    val tomorrow: List<TimeRange>?,
    val yesterday: List<TimeRange>? = null,
    val todayEmergency: Boolean = false,
    val tomorrowEmergency: Boolean = false,
    val todayNoticeAt: LocalDateTime? = null,
    val todayPossible: List<TimeRange>? = null,
    val tomorrowPossible: List<TimeRange>? = null,
)

/**
 * The saved places. It never dispatches change notifications: the caller that changes a place calls
 * [ChangeDispatcher.dispatch], because the listeners themselves read places from here.
 */
@Inject
@SingleIn(AppScope::class)
class PlaceRepository(
    db: OutagesDatabase,
    private val clock: Clock,
) {
    private val placeDao = db.placeDao()
    private val dayDao = db.groupDayDao()

    /** Emits the places in creation order, again after every change. */
    fun observePlaces(): Flow<List<Place>> = placeDao.observeAll()

    /** The places in creation order, oldest first. */
    suspend fun places(): List<Place> = placeDao.all()

    /** The place with [id], or null if there is none. */
    suspend fun place(id: Long): Place? = placeDao.find(id)

    /** Emits every place with its ranges for [today], the day after and the day before, again after every change to them. */
    fun observePlaceDays(today: LocalDate): Flow<List<PlaceDays>> =
        combine(
            placeDao.observeAll(),
            dayDao.observeFrom(today.minus(1, DateTimeUnit.DAY)),
        ) { places, days -> placeDays(places, days, today) }

    /** Every place with its ranges for [today], the day after and the day before. */
    suspend fun placeDays(today: LocalDate): List<PlaceDays> =
        placeDays(placeDao.all(), dayDao.from(today.minus(1, DateTimeUnit.DAY)), today)

    /** Saves a new place created now and returns its id. */
    suspend fun add(
        name: String,
        sourceId: String,
        groupId: String,
        changeAlerts: Boolean,
        headsUpMinutes: Int,
        powerBackAlerts: Boolean = false,
        countdown: Boolean = false,
    ): Long =
        placeDao.insert(
            Place(
                name = name,
                sourceId = sourceId,
                groupId = groupId,
                changeAlerts = changeAlerts,
                headsUpMinutes = headsUpMinutes,
                createdAt = clock.now(),
                powerBackAlerts = powerBackAlerts,
                countdown = countdown,
            ),
        )

    /** Replaces the stored place that has [place]'s id. */
    suspend fun update(place: Place) = placeDao.update(place)

    /** Deletes the place with [id]; nothing happens if there is none. */
    suspend fun delete(id: Long) = placeDao.delete(id)

    private fun placeDays(
        places: List<Place>,
        days: List<GroupDay>,
        today: LocalDate,
    ): List<PlaceDays> {
        val tomorrow = today.plus(1, DateTimeUnit.DAY)
        val byDay = days.associateBy { Triple(it.sourceId, it.groupId, it.date) }
        return places.map { place ->
            val todays = byDay[Triple(place.sourceId, place.groupId, today)]
            val tomorrows = byDay[Triple(place.sourceId, place.groupId, tomorrow)]
            PlaceDays(
                place = place,
                today = todays?.knownRanges,
                tomorrow = tomorrows?.knownRanges,
                yesterday = byDay[Triple(place.sourceId, place.groupId, today.minus(1, DateTimeUnit.DAY))]?.knownRanges,
                todayEmergency = todays?.emergency == true,
                tomorrowEmergency = tomorrows?.emergency == true,
                todayNoticeAt = todays?.emergencyNoticeAt,
                todayPossible = todays?.possible,
                tomorrowPossible = tomorrows?.possible,
            )
        }
    }
}
