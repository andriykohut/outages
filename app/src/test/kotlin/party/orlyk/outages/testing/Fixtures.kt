@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.testing

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import party.orlyk.outages.core.api.ApiJson
import party.orlyk.outages.core.api.PushPayload
import party.orlyk.outages.core.api.PushType
import party.orlyk.outages.core.api.ScheduleResponse
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.loe.LoeScheduleParser
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.db.Place
import party.orlyk.outages.push.TopicSubscriber
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** Group 3.1 on the mockups' day, 16 December 2026: without power 06:00–09:30 and 16:30–20:00. */
val HOME_TODAY = listOf(TimeRange(360, 570), TimeRange(990, 1200))

/** Group 2.1 on the same day: without power 09:30–12:30 and 18:30–20:30. */
val WORK_TODAY = listOf(TimeRange(570, 750), TimeRange(1110, 1230))

/** Group 3.1 on 17 December 2026: without power 03:30–07:00 and 14:00–17:30. */
val HOME_TOMORROW = listOf(TimeRange(210, 420), TimeRange(840, 1050))

/** A clock that tests move by assigning [now]. */
class MutableClock(
    var now: Instant,
) : Clock {
    override fun now(): Instant = now
}

/** A clock that follows the virtual time of [scheduler]: [start] plus the time the scheduler has advanced. */
class SchedulerClock(
    private val scheduler: TestCoroutineScheduler,
    private val start: Instant,
) : Clock {
    override fun now(): Instant = start + scheduler.currentTime.milliseconds
}

/**
 * Makes a [StandardTestDispatcher] the Main dispatcher for the duration of a test, so that `viewModelScope` runs on
 * it and `runTest` shares its [scheduler].
 */
class MainDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    val scheduler: TestCoroutineScheduler get() = dispatcher.scheduler

    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)

    override fun finished(description: Description) = Dispatchers.resetMain()
}

/** A saved place of [sourceId] in [group]; [createdAt] defaults to the mockups' 14:05 Kyiv. */
fun place(
    id: Long,
    name: String,
    group: String,
    sourceId: String = LoeScheduleParser.SOURCE_ID,
    changeAlerts: Boolean = true,
    headsUpMinutes: Int = 30,
    createdAt: Instant = Instant.parse("2026-12-16T12:05:00Z"),
): Place = Place(id, name, sourceId, group, changeAlerts, headsUpMinutes, createdAt)

/** The schedule of [date] as published at [publishedAt], with one entry of [groups] per group. */
fun version(
    date: LocalDate,
    publishedAt: LocalDateTime,
    vararg groups: Pair<String, List<TimeRange>>,
    sourceId: String = LoeScheduleParser.SOURCE_ID,
): ScheduleVersion = ScheduleVersion(sourceId, date, publishedAt, groups.toMap())

/**
 * An empty database that lives in memory; the caller closes it. A [queryContext] makes its queries and invalidation
 * run there, such as on a test dispatcher, so that they follow virtual time.
 */
fun inMemoryDatabase(queryContext: CoroutineContext? = null): OutagesDatabase =
    Room
        .inMemoryDatabaseBuilder<OutagesDatabase>(ApplicationProvider.getApplicationContext<Context>())
        .apply { if (queryContext != null) setQueryCoroutineContext(queryContext) }
        .build()

/** The JSON that the server answers a schedule request with: the LOE [days], the source last read at [checkedAt]. */
fun scheduleBody(
    checkedAt: Instant?,
    vararg days: ScheduleVersion,
): String = ApiJson.json.encodeToString(ScheduleResponse(LoeSource.INFO, checkedAt, days.toList()))

/** The push that announces [ranges] for [group] of [sourceId] on [date], published at [publishedAt]. */
fun pushPayload(
    type: PushType,
    date: LocalDate,
    publishedAt: LocalDateTime,
    ranges: List<TimeRange>,
    previous: List<TimeRange>? = null,
    group: String = "3.1",
    sourceId: String = LoeScheduleParser.SOURCE_ID,
): PushPayload = PushPayload(type, sourceId, group, date, publishedAt, ranges, previous)

/**
 * A [TopicSubscriber] that records every call, in order. A call for [failOn] throws an [IOException]; a call for
 * [hangOn] never returns, as FCM's own retrying can leave a call.
 */
class FakeTopicSubscriber : TopicSubscriber {
    var failOn: String? = null
    var hangOn: String? = null
    val subscribeCalls = mutableListOf<String>()
    val unsubscribeCalls = mutableListOf<String>()

    override suspend fun subscribe(topic: String) {
        subscribeCalls += topic
        failOrHangIfAsked(topic)
    }

    override suspend fun unsubscribe(topic: String) {
        unsubscribeCalls += topic
        failOrHangIfAsked(topic)
    }

    private suspend fun failOrHangIfAsked(topic: String) {
        if (topic == failOn) throw IOException("cannot reach FCM for $topic")
        if (topic == hangOn) awaitCancellation()
    }
}
