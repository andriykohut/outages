@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.server.poll

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import party.orlyk.outages.core.api.PushPayload
import party.orlyk.outages.core.api.PushType
import party.orlyk.outages.core.api.SourceErrorKind
import party.orlyk.outages.core.api.SourceHealth
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.loe.LoeScheduleParser
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.server.push.PushSender
import party.orlyk.outages.server.push.TestClock
import party.orlyk.outages.server.store.VersionStore
import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class PollerTest {
    @TempDir
    lateinit var tempDir: Path

    private lateinit var store: VersionStore
    private val source = FakeScheduleSource()
    private val push = RecordingPushSender()
    private val clock = TestClock(Instant.parse("2026-12-16T10:00:00Z"))
    private val poller by lazy { Poller(source, store, push, clock) }

    /** A source under LOE's id that has no archive, as YASNO's operators have none, and its poller. */
    private val live = FakeScheduleSource(LoeSource.INFO.copy(capabilities = setOf(Capability.SCHEDULE)))
    private val livePoller by lazy { Poller(live, store, push, clock) }

    private val yesterday = LocalDate(2026, 12, 15)
    private val today = LocalDate(2026, 12, 16)
    private val tomorrow = LocalDate(2026, 12, 17)
    private val newRanges = listOf(TimeRange(600, 660), TimeRange(1020, 1080))

    /** With [clock] on 2026-12-16 in Kyiv, the store keeps dates from 2025-12-16 on. */
    private val tooOldForRetention = scheduleVersion(LocalDate(2025, 12, 15), LocalDateTime(2025, 12, 14, 21, 30))
    private val oldestRetained = scheduleVersion(LocalDate(2025, 12, 16), LocalDateTime(2025, 12, 15, 21, 30))

    private val dbPath get() = tempDir.resolve("outages.db").toString()

    @BeforeEach
    fun openStore() {
        store = VersionStore(dbPath)
    }

    @AfterEach
    fun closeStore() = store.close()

    private fun at(
        day: Int,
        hour: Int,
        minute: Int = 0,
    ) = LocalDateTime(2026, 12, day, hour, minute)

    private fun storedRows(): Int =
        DriverManager.getConnection("jdbc:sqlite:$dbPath").use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT COUNT(*) FROM versions").use { rows ->
                    rows.next()
                    rows.getInt(1)
                }
            }
        }

    /** Stores [version] as an earlier process would have, without polling or pushing. */
    private fun alreadyStored(version: ScheduleVersion) {
        store.record(version, clock.current)
    }

    private fun assertPublishedToEveryGroup(version: ScheduleVersion) {
        assertEquals(LoeScheduleParser.GROUPS.map { "loe-$it" }, push.sent.map { it.first })
        assertEquals(
            LoeScheduleParser.GROUPS.map {
                PushPayload(
                    type = PushType.PUBLISHED,
                    sourceId = "loe",
                    group = it,
                    date = version.date,
                    publishedAt = version.publishedAt,
                    ranges = version.groups.getValue(it),
                    previous = null,
                )
            },
            push.sent.map { it.second },
        )
    }

    @Test
    fun firstPublicationOfTodayPushesEveryGroup() =
        runTest {
            val todaySchedule = scheduleVersion(today, at(16, 9, 15), "3.1" to newRanges)
            source.serve(todaySchedule)

            poller.pollOnce()

            assertEquals(todaySchedule, store.latest("loe", today))
            assertPublishedToEveryGroup(todaySchedule)
            assertEquals(clock.current, store.health("loe").lastSuccess)
        }

    @Test
    fun firstPublicationOfTomorrowPushesEveryGroup() =
        runTest {
            val todaySchedule = scheduleVersion(today, at(15, 21, 30))
            val tomorrowSchedule = scheduleVersion(tomorrow, at(16, 18, 5), "3.1" to newRanges)
            alreadyStored(todaySchedule)
            source.serve(todaySchedule, tomorrowSchedule)

            poller.pollOnce()

            assertPublishedToEveryGroup(tomorrowSchedule)
        }

    @Test
    fun backfilledTodayDoesNotPushOnFirstPoll() =
        runTest {
            val todaySchedule = scheduleVersion(today, at(15, 21, 30))
            val archive = FakeArchiveSource()
            archive.serve(todaySchedule)
            assertEquals(1, poller.backfillIfEmpty(archive))
            source.serve(todaySchedule)

            poller.pollOnce()

            assertEquals(emptyList(), push.sent)
            assertEquals(1, storedRows())
        }

    @Test
    fun afterKyivMidnightYesterdayIsThePast() =
        runTest {
            clock.current = Instant.parse("2026-12-16T22:30:00Z")
            val kyivYesterday = scheduleVersion(today, at(16, 18, 5))
            val kyivToday = scheduleVersion(tomorrow, at(16, 19, 30))
            source.serve(kyivYesterday, kyivToday)

            poller.pollOnce()

            assertEquals(kyivYesterday, store.latest("loe", today))
            assertPublishedToEveryGroup(kyivToday)
        }

    @Test
    fun changedTomorrowPushesScheduleChangedForChangedGroupOnly() =
        runTest {
            val first = scheduleVersion(tomorrow, at(16, 18, 5))
            val corrected = scheduleVersion(tomorrow, at(16, 19, 40), "5.2" to newRanges)
            alreadyStored(first)
            source.serve(corrected)
            poller.pollOnce()

            assertEquals(
                listOf(
                    "loe-5.2" to
                        PushPayload(
                            type = PushType.SCHEDULE_CHANGED,
                            sourceId = "loe",
                            group = "5.2",
                            date = tomorrow,
                            publishedAt = at(16, 19, 40),
                            ranges = newRanges,
                            previous = baseRanges("5.2"),
                        ),
                ),
                push.sent,
            )
        }

    @Test
    fun changePushesOnlyChangedGroup() =
        runTest {
            val original = scheduleVersion(today, at(15, 21, 30))
            val changed = scheduleVersion(today, at(16, 9, 15), "3.1" to newRanges)
            alreadyStored(original)
            source.serve(changed)

            poller.pollOnce()

            assertEquals(
                listOf(
                    "loe-3.1" to
                        PushPayload(
                            type = PushType.SCHEDULE_CHANGED,
                            sourceId = "loe",
                            group = "3.1",
                            date = today,
                            publishedAt = at(16, 9, 15),
                            ranges = newRanges,
                            previous = baseRanges("3.1"),
                        ),
                ),
                push.sent,
            )
            assertEquals(changed, store.latest("loe", today))
        }

    /** The publication time [milliseconds] after 21:30 on the 15th, which [live] below never moves from. */
    private fun raised(milliseconds: Int) = LocalDateTime(2026, 12, 15, 21, 30, 0, milliseconds * 1_000_000)

    @Test
    fun emergencyIsPushedOnceEachWay() =
        runTest {
            val hours = scheduleVersion(today, at(15, 21, 30))
            val emergency = hours.copy(groups = emptyMap(), emergency = LoeScheduleParser.GROUPS.toSet())
            alreadyStored(hours)

            fun changes(
                underEmergency: Boolean,
                publishedAt: LocalDateTime,
            ) = LoeScheduleParser.GROUPS.map {
                "loe-$it" to
                    PushPayload(
                        type = PushType.SCHEDULE_CHANGED,
                        sourceId = "loe",
                        group = it,
                        date = today,
                        publishedAt = publishedAt,
                        ranges = if (underEmergency) emptyList() else baseRanges(it),
                        previous = if (underEmergency) baseRanges(it) else null,
                        emergency = underEmergency,
                    )
            }

            live.serve(emergency)
            livePoller.pollOnce()
            assertEquals(changes(underEmergency = true, raised(1)), push.sent)

            push.sent.clear()
            livePoller.pollOnce()
            assertEquals(emptyList(), push.sent)
            assertEquals(2, storedRows())

            live.serve(hours)
            livePoller.pollOnce()
            assertEquals(changes(underEmergency = false, raised(2)), push.sent)

            push.sent.clear()
            livePoller.pollOnce()
            assertEquals(emptyList(), push.sent)
            assertEquals(3, storedRows())
            assertEquals(hours.copy(publishedAt = raised(2)), store.latest("loe", today))
        }

    @Test
    fun emergencyWithANewPublicationTimeKeepsIt() =
        runTest {
            alreadyStored(scheduleVersion(today, at(15, 21, 30)))
            val emergency = ScheduleVersion("loe", today, at(15, 22, 30), emptyMap(), LoeScheduleParser.GROUPS.toSet())
            live.serve(emergency)

            livePoller.pollOnce()

            assertEquals(List(LoeScheduleParser.GROUPS.size) { at(15, 22, 30) }, push.sent.map { it.second.publishedAt })
            assertEquals(emergency, store.latest("loe", today))
        }

    @Test
    fun correctionAfterAnEmergencyIsPushed() =
        runTest {
            val hours = scheduleVersion(today, at(15, 21, 30))
            val corrected = scheduleVersion(today, at(15, 21, 30), "3.1" to newRanges)
            alreadyStored(hours)
            live.serve(hours.copy(groups = emptyMap(), emergency = LoeScheduleParser.GROUPS.toSet()))
            livePoller.pollOnce()
            live.serve(hours)
            livePoller.pollOnce()
            push.sent.clear()

            live.serve(corrected)
            livePoller.pollOnce()

            assertEquals(listOf("loe-3.1" to raised(3)), push.sent.map { it.first to it.second.publishedAt })
            assertEquals(corrected.copy(publishedAt = raised(3)), store.latest("loe", today))

            livePoller.pollOnce()

            assertEquals(1, push.sent.size)
            assertEquals(4, storedRows())
        }

    @Test
    fun correctionOfAnotherGroupDuringAnEmergencyIsPushed() =
        runTest {
            val hours = scheduleVersion(today, at(15, 21, 30))
            val emergency = hours.copy(groups = hours.groups - "3.1", emergency = setOf("3.1"))
            val corrected = emergency.copy(groups = emergency.groups + ("5.2" to newRanges))
            alreadyStored(hours)
            live.serve(emergency)
            livePoller.pollOnce()
            push.sent.clear()

            live.serve(corrected)
            livePoller.pollOnce()

            assertEquals(listOf("loe-5.2" to raised(2)), push.sent.map { it.first to it.second.publishedAt })
            assertEquals(corrected.copy(publishedAt = raised(2)), store.latest("loe", today))
        }

    /** Some operators' updates list only the hours still to come. */
    @Test
    fun anUpdateWithoutThePastHoursIsPushedWithTheHoursBefore() =
        runTest {
            val lastHours = TimeRange(1320, 1440)
            val morning = listOf(TimeRange(600, 840), TimeRange(960, 1200))
            val morningAndNight = listOf(TimeRange(600, 840), lastHours)
            val first = scheduleVersion(today, at(16, 9, 15), "1.1" to morning, "2.1" to morningAndNight)
            val update = scheduleVersion(today, at(16, 11, 55), "1.1" to emptyList(), "2.1" to listOf(lastHours))
            pollLive(first)
            push.sent.clear()

            pollLive(update)

            fun change(
                group: String,
                ranges: List<TimeRange>,
                previous: List<TimeRange>,
            ) = "loe-$group" to PushPayload(PushType.SCHEDULE_CHANGED, "loe", group, today, update.publishedAt, ranges, previous)
            assertEquals(
                listOf(change("1.1", emptyList(), morning), change("2.1", listOf(lastHours), morningAndNight)),
                push.sent,
            )
        }

    /** [version] with every group under emergency instead of its hours, published at [publishedAt]. */
    private fun emergencyInsteadOf(
        version: ScheduleVersion,
        publishedAt: LocalDateTime,
    ) = ScheduleVersion("loe", version.date, publishedAt, emptyMap(), LoeScheduleParser.GROUPS.toSet())

    private fun waiting(
        date: LocalDate,
        publishedAt: LocalDateTime,
    ) = ScheduleVersion("loe", date, publishedAt, emptyMap())

    /** Polls [live] once for each of [answers], three minutes apart, and leaves [clock] at the time of the next poll. */
    private suspend fun pollLive(vararg answers: ScheduleVersion) {
        for (answer in answers) {
            live.serve(answer)
            livePoller.pollOnce()
            clock.current += 3.minutes
        }
    }

    @Test
    fun aDayThatWaitsAfterAnEmergencyHasNeitherHoursNorEmergency() =
        runTest {
            val todaySchedule = scheduleVersion(today, at(16, 11, 30))
            val tomorrowSchedule = scheduleVersion(tomorrow, at(16, 18, 5))
            alreadyStored(emergencyInsteadOf(todaySchedule, at(15, 21, 30)))
            alreadyStored(emergencyInsteadOf(tomorrowSchedule, at(15, 21, 30)))

            live.serve(todaySchedule, waiting(tomorrow, at(16, 11, 30)))
            livePoller.pollOnce()

            assertEquals(LoeScheduleParser.GROUPS.map { it to today }, push.sent.map { it.second.group to it.second.date })
            assertEquals(waiting(tomorrow, at(16, 11, 30)), store.latest("loe", tomorrow))
            assertEquals(4, storedRows())

            push.sent.clear()
            livePoller.pollOnce()
            assertEquals(emptyList(), push.sent)
            assertEquals(4, storedRows())

            live.serve(todaySchedule, tomorrowSchedule)
            livePoller.pollOnce()
            assertEquals(LoeScheduleParser.GROUPS.map { it to tomorrow }, push.sent.map { it.second.group to it.second.date })
            assertEquals(LoeScheduleParser.GROUPS.map { baseRanges(it) }, push.sent.map { it.second.ranges })
        }

    @Test
    fun aDayThatWaitsIsNotStoredWithoutAnEmergencyBeforeIt() =
        runTest {
            val hours = scheduleVersion(today, at(15, 21, 30))
            alreadyStored(hours)
            live.serve(waiting(today, at(16, 11, 30)), waiting(tomorrow, at(16, 11, 30)))

            livePoller.pollOnce()

            assertEquals(emptyList(), push.sent)
            assertEquals(hours, store.latest("loe", today))
            assertNull(store.latest("loe", tomorrow))
            assertEquals(1, storedRows())
        }

    private val hoursBefore = scheduleVersion(today, LocalDateTime(2026, 12, 15, 21, 30))
    private val emergencySince = emergencyInsteadOf(hoursBefore, LocalDateTime(2026, 12, 16, 9, 15))
    private val hoursAgain = hoursBefore.copy(publishedAt = LocalDateTime(2026, 12, 16, 9, 15, 0, 1_000_000))

    @Test
    fun anAnswerThatWentBackInTimeCountsAfterMoreThanTenMinutes() =
        runTest {
            alreadyStored(emergencySince)

            pollLive(hoursBefore, hoursBefore, hoursBefore, hoursBefore)

            assertEquals(emptyList(), push.sent)
            assertEquals(emergencySince, store.latest("loe", today))
            assertEquals(1, storedRows())

            pollLive(hoursBefore, hoursBefore)

            assertEquals(LoeScheduleParser.GROUPS, push.sent.map { it.second.group })
            assertEquals(List(LoeScheduleParser.GROUPS.size) { hoursAgain.publishedAt }, push.sent.map { it.second.publishedAt })
            assertEquals(hoursAgain, store.latest("loe", today))
            assertEquals(2, storedRows())
        }

    /** [hoursBefore] with emergency shutdowns announced at 09:32:30. */
    private val noticeSince =
        LocalDateTime(2026, 12, 16, 9, 32, 30).let { hoursBefore.copy(publishedAt = it, emergencyNoticeAt = it) }

    /** One push for each group with [hoursBefore] unchanged, for a version of [publishedAt] with the notice [noticeAt]. */
    private fun noticeChanges(
        publishedAt: LocalDateTime,
        noticeAt: LocalDateTime?,
    ) = LoeScheduleParser.GROUPS.map {
        "loe-$it" to
            PushPayload(
                type = PushType.SCHEDULE_CHANGED,
                sourceId = "loe",
                group = it,
                date = today,
                publishedAt = publishedAt,
                ranges = baseRanges(it),
                previous = baseRanges(it),
                emergencyNoticeAt = noticeAt,
            )
    }

    @Test
    fun aPushHasThePossibleHoursOfItsGroupButTheirChangeAloneIsNotPushed() =
        runTest {
            val possible = LoeScheduleParser.GROUPS.associateWith { emptyList<TimeRange>() }
            val before = scheduleVersion(today, at(16, 8)).copy(possible = possible)
            val onlyPossible = scheduleVersion(today, at(16, 9)).copy(possible = possible + ("3.1" to listOf(TimeRange(0, 60))))
            val hours = scheduleVersion(today, at(16, 10), "3.1" to newRanges).copy(possible = onlyPossible.possible)
            alreadyStored(before)

            source.serve(onlyPossible)
            poller.pollOnce()
            assertEquals(emptyList(), push.sent)
            assertEquals(onlyPossible, store.latest("loe", today))

            source.serve(hours)
            poller.pollOnce()
            assertEquals(listOf("loe-3.1" to listOf(TimeRange(0, 60))), push.sent.map { it.first to it.second.possible })
        }

    @Test
    fun aSourceThatAnnouncesLatePushesOnlyAnnouncedOutages() =
        runTest {
            val late = FakeScheduleSource(live.info.copy(announcesLate = true))
            val latePoller = Poller(late, store, push, clock)
            val possible = LoeScheduleParser.GROUPS.associateWith { newRanges }
            val none = scheduleVersion(today, at(16, 8)).let { it.copy(groups = it.groups.mapValues { emptyList() }, possible = possible) }
            val one = none.copy(publishedAt = at(16, 9), groups = none.groups + ("3.1" to newRanges))

            late.serve(none.copy(groups = none.groups - "2.1"), one.copy(date = tomorrow))
            latePoller.pollOnce()
            assertEquals(listOf("loe-3.1" to tomorrow), push.sent.map { it.first to it.second.date })

            push.sent.clear()
            late.serve(one)
            latePoller.pollOnce()
            assertEquals(listOf("loe-3.1" to PushType.SCHEDULE_CHANGED), push.sent.map { it.first to it.second.type })

            push.sent.clear()
            late.serve(none.copy(publishedAt = at(16, 10)))
            latePoller.pollOnce()
            assertEquals(listOf("loe-3.1" to emptyList<TimeRange>()), push.sent.map { it.first to it.second.ranges })
        }

    @Test
    fun aNoticeIsPushedOnceEachWay() =
        runTest {
            alreadyStored(hoursBefore)

            pollLive(noticeSince, noticeSince)
            assertEquals(noticeChanges(noticeSince.publishedAt, noticeSince.emergencyNoticeAt), push.sent)
            assertEquals(noticeSince, store.latest("loe", today))

            push.sent.clear()
            val ended = hoursBefore.copy(publishedAt = at(16, 11))
            pollLive(ended, ended)
            assertEquals(noticeChanges(at(16, 11), noticeAt = null), push.sent)
            assertEquals(ended, store.latest("loe", today))
            assertEquals(3, storedRows())
        }

    @Test
    fun aNoticeThatDisappearsGoesAfterMoreThanTenMinutes() =
        runTest {
            alreadyStored(noticeSince)

            pollLive(hoursBefore, hoursBefore, hoursBefore, hoursBefore)
            assertEquals(emptyList(), push.sent)
            assertEquals(noticeSince, store.latest("loe", today))

            pollLive(hoursBefore, hoursBefore)
            val after = LocalDateTime(2026, 12, 16, 9, 32, 30, 1_000_000)
            assertEquals(noticeChanges(after, noticeAt = null), push.sent)
            assertEquals(hoursBefore.copy(publishedAt = after), store.latest("loe", today))
        }

    @Test
    fun aStaleAnswerBetweenCurrentOnesChangesNothing() =
        runTest {
            alreadyStored(emergencySince)

            pollLive(emergencySince, hoursBefore, emergencySince)

            assertEquals(emptyList(), push.sent)
            assertEquals(emergencySince, store.latest("loe", today))
            assertEquals(1, storedRows())
        }

    @Test
    fun anotherAnswerStartsTheWaitAgain() =
        runTest {
            val otherHours = scheduleVersion(today, at(15, 21, 30), "3.1" to newRanges)
            val withoutToday = scheduleVersion(tomorrow, at(15, 21, 30))
            for (other in listOf(emergencySince, otherHours, waiting(today, at(15, 21, 30)), withoutToday)) {
                store.pruneBefore(LocalDate(2026, 12, 18))
                alreadyStored(emergencySince)

                pollLive(hoursBefore, hoursBefore, hoursBefore, other, hoursBefore, hoursBefore, hoursBefore, hoursBefore)
                assertEquals(emergencySince, store.latest("loe", today), "after $other")

                pollLive(hoursBefore)
                assertEquals(hoursAgain, store.latest("loe", today), "after $other")
            }
        }

    @Test
    fun aFailedPollDoesNotStartTheWaitAgain() =
        runTest {
            alreadyStored(emergencySince)
            pollLive(hoursBefore, hoursBefore)

            live.respond = { throw SourceFetchException("boom") }
            assertFailsWith<SourceFetchException> { livePoller.pollOnce() }
            clock.current += 3.minutes
            live.respond = { CurrentResult(emptyList(), listOf(ScheduleParseException("unknown status"))) }
            assertFailsWith<ScheduleParseException> { livePoller.pollOnce() }
            clock.current += 3.minutes
            pollLive(hoursBefore)

            assertEquals(hoursAgain, store.latest("loe", today))
        }

    @Test
    fun aRestartStartsTheWaitAgain() =
        runTest {
            alreadyStored(emergencySince)
            pollLive(hoursBefore, hoursBefore, hoursBefore, hoursBefore)

            Poller(live, store, push, clock).pollOnce()

            assertEquals(emptyList(), push.sent)
            assertEquals(emergencySince, store.latest("loe", today))
        }

    @Test
    fun aDayThatWaitsUnderAnEarlierTimeCountsAfterMoreThanTenMinutes() =
        runTest {
            val waitingToday = waiting(today, at(15, 21, 30))
            alreadyStored(emergencySince)

            pollLive(waitingToday, waitingToday, waitingToday, waitingToday)
            assertEquals(emergencySince, store.latest("loe", today))

            pollLive(waitingToday)
            assertEquals(waiting(today, hoursAgain.publishedAt), store.latest("loe", today))
            assertEquals(emptyList(), push.sent)
        }

    @Test
    fun hoursThatComeBackUnderOnePublicationTimeArePushedEachTime() =
        runTest {
            val other = scheduleVersion(today, at(15, 21, 30), "3.1" to newRanges)
            alreadyStored(hoursBefore)

            pollLive(other, other)
            assertEquals(other.copy(publishedAt = raised(1)), store.latest("loe", today))
            pollLive(hoursBefore, hoursBefore)
            assertEquals(hoursBefore.copy(publishedAt = raised(2)), store.latest("loe", today))

            assertEquals(
                listOf(Triple("3.1", newRanges, raised(1)), Triple("3.1", baseRanges("3.1"), raised(2))),
                push.sent.map { (_, payload) -> Triple(payload.group, payload.ranges, payload.publishedAt) },
            )
        }

    @Test
    fun republishedSameContentDoesNotPush() =
        runTest {
            val original = scheduleVersion(today, at(15, 21, 30))
            alreadyStored(original)
            source.serve(original.copy(publishedAt = at(16, 9, 15)))

            poller.pollOnce()

            assertEquals(emptyList(), push.sent)
            assertEquals(original, store.latest("loe", today))
            assertEquals(1, storedRows())
        }

    @Test
    fun lateCorrectionForYesterdayDoesNotPush() =
        runTest {
            val original = scheduleVersion(yesterday, at(14, 21, 30))
            val corrected = scheduleVersion(yesterday, at(16, 9, 15), "3.1" to newRanges)
            source.serve(original)
            poller.pollOnce()

            source.serve(corrected)
            poller.pollOnce()

            assertEquals(emptyList(), push.sent)
            assertEquals(corrected, store.latest("loe", yesterday))
        }

    @Test
    fun todayItemStillYesterdayAfterMidnight() =
        runTest {
            val staleToday = scheduleVersion(today, at(15, 21, 30))
            alreadyStored(staleToday)
            source.serve(staleToday)
            clock.current = Instant.parse("2026-12-16T22:30:00Z")

            poller.pollOnce()

            assertEquals(emptyList(), push.sent)
            assertEquals(1, storedRows())
            assertEquals(staleToday, store.latest("loe", today))
        }

    @Test
    fun olderVersionIsStoredWithoutPushing() =
        runTest {
            val newer = scheduleVersion(today, at(16, 9, 15), "3.1" to newRanges)
            val older = scheduleVersion(today, at(15, 21, 30))
            alreadyStored(newer)
            source.serve(older)

            poller.pollOnce()

            assertEquals(emptyList(), push.sent)
            assertEquals(newer, store.latest("loe", today))
            assertEquals(2, storedRows())
        }

    @Test
    fun restartDoesNotRepush() =
        runTest {
            val original = scheduleVersion(today, at(15, 21, 30))
            val changed = scheduleVersion(today, at(16, 9, 15), "3.1" to newRanges)
            source.serve(original)
            poller.pollOnce()
            source.serve(changed)
            poller.pollOnce()
            val pushedBeforeRestart = push.sent.toList()
            assertEquals(LoeScheduleParser.GROUPS.size + 1, pushedBeforeRestart.size)

            Poller(source, store, push, clock).pollOnce()

            assertEquals(pushedBeforeRestart, push.sent)
        }

    @Test
    fun fetchErrorIsRecorded() =
        runTest {
            val original = scheduleVersion(today, at(15, 21, 30))
            source.serve(original)
            poller.pollOnce()
            source.respond = { throw SourceFetchException("boom") }

            val failure = assertFailsWith<SourceFetchException> { poller.pollOnce() }

            assertEquals("boom", failure.message)
            val health = store.health("loe")
            assertEquals("boom", health.lastError)
            assertEquals(SourceErrorKind.UNREACHABLE, health.lastErrorKind)
            assertEquals(clock.current, health.lastErrorAt)
            assertEquals(listOf(original), store.currentDays("loe", today))
        }

    @Test
    fun parseErrorIsRecorded() =
        runTest {
            source.respond = {
                CurrentResult(emptyList(), listOf(ScheduleParseException("unknown line"), ScheduleParseException("missing groups: 6.2")))
            }

            val failure = assertFailsWith<ScheduleParseException> { poller.pollOnce() }

            assertEquals("unknown line; missing groups: 6.2", failure.message)
            assertEquals("unknown line; missing groups: 6.2", store.health("loe").lastError)
            assertEquals(SourceErrorKind.FORMAT, store.health("loe").lastErrorKind)
            assertNull(store.health("loe").lastSuccess)
        }

    @Test
    fun unexpectedFailureIsRecordedByItsClassOnly() =
        runTest {
            source.respond = { error("/data/outages.db is locked") }

            val failure = assertFailsWith<IllegalStateException> { poller.pollOnce() }

            assertEquals("/data/outages.db is locked", failure.message)
            assertEquals(
                SourceHealth("loe", null, "java.lang.IllegalStateException", clock.current, SourceErrorKind.INTERNAL),
                store.health("loe"),
            )
        }

    @Test
    fun unexpectedFailureWhilePushingIsRecordedAfterTheSuccess() =
        runTest {
            val published = scheduleVersion(tomorrow, at(16, 18, 5))
            source.serve(published)
            val broken =
                object : PushSender {
                    override val mode = "broken"

                    override suspend fun send(
                        topic: String,
                        payload: PushPayload,
                    ) = error("boom")
                }

            assertFailsWith<IllegalStateException> { Poller(source, store, broken, clock).pollOnce() }

            assertEquals(published, store.latest("loe", tomorrow))
            assertEquals(
                SourceHealth("loe", clock.current, "java.lang.IllegalStateException", clock.current, SourceErrorKind.INTERNAL),
                store.health("loe"),
            )
        }

    @Test
    fun aFailureThatCannotBeRecordedIsStillTheOneThrown() =
        runTest {
            source.respond = {
                store.close()
                error("boom")
            }

            val failure = assertFailsWith<IllegalStateException> { poller.pollOnce() }

            assertEquals("boom", failure.message)
            assertIs<SQLException>(failure.suppressedExceptions.single())
        }

    @Test
    fun aCancelledPollIsNotAnError() =
        runTest {
            source.respond = { awaitCancellation() }
            val poll = launch { poller.pollOnce() }
            runCurrent()

            poll.cancelAndJoin()

            assertNull(store.health("loe").lastError)
        }

    @Test
    fun parseFailureInOneDocumentStillStoresAndPushesTheOther() =
        runTest {
            val tomorrowSchedule = scheduleVersion(tomorrow, at(16, 18, 5))
            source.respond = { CurrentResult(listOf(tomorrowSchedule), listOf(ScheduleParseException("unknown line"))) }

            assertFailsWith<ScheduleParseException> { poller.pollOnce() }

            assertEquals(tomorrowSchedule, store.latest("loe", tomorrow))
            assertPublishedToEveryGroup(tomorrowSchedule)
            assertEquals("unknown line", store.health("loe").lastError)
            assertNull(store.health("loe").lastSuccess)
        }

    /** Takes 180 seconds of virtual time for each push; [started] holds the second it began at, its date and its group. */
    private class SlowPushSender(
        private val scope: TestScope,
    ) : PushSender {
        override val mode = "slow"

        val started = mutableListOf<Triple<Long, LocalDate, String>>()

        override suspend fun send(
            topic: String,
            payload: PushPayload,
        ) {
            started += Triple(scope.currentTime / 1000, payload.date, payload.group)
            delay(180.seconds)
        }
    }

    @Test
    fun slowPushesDoNotHoldUpTheSchedule() =
        runTest {
            val todaySchedule = scheduleVersion(today, at(16, 9, 15))
            val tomorrowSchedule = scheduleVersion(tomorrow, at(16, 9, 15))
            val slow = SlowPushSender(this)
            source.serve(todaySchedule, tomorrowSchedule)

            val poll = launch { Poller(source, store, slow, clock).pollOnce() }
            runCurrent()

            assertEquals(listOf(todaySchedule, tomorrowSchedule), store.currentDays("loe", today))
            assertEquals(clock.current, store.health("loe").lastSuccess)

            poll.join()

            val groups = LoeScheduleParser.GROUPS
            assertEquals(groups.map { Triple(0L, today, it) } + groups.map { Triple(180L, tomorrow, it) }, slow.started)
            assertEquals(360_000, currentTime)
        }

    @Test
    fun aParseFailureIsRecordedBeforeThePushes() =
        runTest {
            val slow = SlowPushSender(this)
            source.respond = {
                CurrentResult(listOf(scheduleVersion(tomorrow, at(16, 18, 5))), listOf(ScheduleParseException("unknown line")))
            }

            val poll = async { runCatching { Poller(source, store, slow, clock).pollOnce() } }
            runCurrent()

            assertEquals("unknown line", store.health("loe").lastError)
            assertEquals(LoeScheduleParser.GROUPS.size, slow.started.size)
            assertEquals("unknown line", assertIs<ScheduleParseException>(poll.await().exceptionOrNull()).message)
            assertEquals(180_000, currentTime)
        }

    @Test
    fun backfillStoresWithoutPushing() =
        runTest {
            val archive = FakeArchiveSource()
            archive.serve(
                scheduleVersion(yesterday, at(14, 21, 30)),
                scheduleVersion(today, at(15, 21, 30)),
                scheduleVersion(tomorrow, at(16, 18, 5)),
            )

            assertEquals(3, poller.backfillIfEmpty(archive))

            assertEquals(emptyList(), push.sent)
            assertEquals(3, storedRows())

            assertEquals(0, poller.backfillIfEmpty(archive))
            assertEquals(1, archive.calls)
        }

    @Test
    fun archiveSyncPushesMissedChange() =
        runTest {
            val original = scheduleVersion(today, at(15, 21, 30))
            val changed = scheduleVersion(today, at(16, 9, 15), "3.1" to newRanges)
            alreadyStored(original)
            val archive = FakeArchiveSource()
            archive.serve(original, changed)

            assertEquals(1, poller.syncArchive(archive))

            assertEquals(listOf("loe-3.1"), push.sent.map { it.first })
            assertEquals(
                PushType.SCHEDULE_CHANGED,
                push.sent
                    .single()
                    .second.type,
            )
            assertEquals(
                newRanges,
                push.sent
                    .single()
                    .second.ranges,
            )
            assertEquals(
                baseRanges("3.1"),
                push.sent
                    .single()
                    .second.previous,
            )
            assertEquals(changed, store.latest("loe", today))

            assertEquals(0, poller.syncArchive(archive))
            assertEquals(1, push.sent.size)
        }

    @Test
    fun archiveSyncDoesNotPushThePast() =
        runTest {
            val archive = FakeArchiveSource()
            archive.serve(
                scheduleVersion(yesterday, at(14, 21, 30)),
                scheduleVersion(yesterday, at(15, 8, 0), "3.1" to newRanges),
            )

            assertEquals(2, poller.syncArchive(archive))

            assertEquals(emptyList(), push.sent)
        }

    @Test
    fun laterPollWinsAPublishedAtTie() =
        runTest {
            val first = scheduleVersion(tomorrow, at(16, 21, 32))
            val sameMinuteCorrection = scheduleVersion(tomorrow, at(16, 21, 32), "3.1" to newRanges)
            alreadyStored(first)
            source.serve(sameMinuteCorrection)

            poller.pollOnce()

            assertEquals(listOf("loe-3.1"), push.sent.map { it.first })
            assertEquals(sameMinuteCorrection, store.latest("loe", tomorrow))
        }

    @Test
    fun archivedCopyNeverWinsAPublishedAtTie() =
        runTest {
            val first = scheduleVersion(tomorrow, at(16, 21, 32))
            val sameMinuteCorrection = scheduleVersion(tomorrow, at(16, 21, 32), "3.1" to newRanges)
            alreadyStored(sameMinuteCorrection)
            val archive = FakeArchiveSource()
            archive.serve(first, sameMinuteCorrection)

            assertEquals(0, poller.syncArchive(archive))

            assertEquals(emptyList(), push.sent)
            assertEquals(sameMinuteCorrection, store.latest("loe", tomorrow))
            assertEquals(listOf(sameMinuteCorrection), store.currentDays("loe", tomorrow))
        }

    @Test
    fun backfillSkipsVersionsOlderThanTheRetentionPeriod() =
        runTest {
            val archive = FakeArchiveSource()
            archive.serve(tooOldForRetention, oldestRetained)

            assertEquals(1, poller.backfillIfEmpty(archive))

            assertNull(store.latest("loe", tooOldForRetention.date))
            assertEquals(oldestRetained, store.latest("loe", oldestRetained.date))
        }

    @Test
    fun archiveSyncSkipsVersionsOlderThanTheRetentionPeriod() =
        runTest {
            val archive = FakeArchiveSource()
            archive.serve(tooOldForRetention, oldestRetained)

            assertEquals(1, poller.syncArchive(archive))

            assertNull(store.latest("loe", tooOldForRetention.date))
            assertEquals(oldestRetained, store.latest("loe", oldestRetained.date))
        }

    @Test
    fun archiveFetchFailurePropagates() =
        runTest {
            val archive = FakeArchiveSource()
            archive.respond = { throw SourceFetchException("archive down") }

            assertFailsWith<SourceFetchException> { poller.backfillIfEmpty(archive) }
            assertFailsWith<SourceFetchException> { poller.syncArchive(archive) }
        }
}
