@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.server.poll

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.api.PushPayload
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ArchiveResult
import party.orlyk.outages.core.source.ArchiveSource
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.loe.LoeScheduleParser
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.server.push.PushSender
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** Ranges for every LOE group, distinct per group, so that a test changes one group by overriding it. */
private val BASE_GROUPS: Map<String, List<TimeRange>> =
    LoeScheduleParser.GROUPS.withIndex().associate { (index, group) ->
        group to listOf(TimeRange(index * 60, index * 60 + 90))
    }

/** A LOE schedule for all twelve groups: the base ranges, with the groups in [overrides] replaced. */
internal fun scheduleVersion(
    date: LocalDate,
    publishedAt: LocalDateTime,
    vararg overrides: Pair<String, List<TimeRange>>,
) = ScheduleVersion(LoeScheduleParser.SOURCE_ID, date, publishedAt, BASE_GROUPS + overrides)

/** The ranges that [scheduleVersion] gives [group] unless overridden. */
internal fun baseRanges(group: String): List<TimeRange> = BASE_GROUPS.getValue(group)

/** A [ScheduleSource] that answers each fetch with whatever [respond] returns or throws. */
internal class FakeScheduleSource(
    override val info: SourceInfo = LoeSource.INFO,
) : ScheduleSource {
    var calls = 0
        private set

    var respond: suspend () -> CurrentResult = { CurrentResult(emptyList(), emptyList()) }

    fun serve(vararg versions: ScheduleVersion) {
        respond = { CurrentResult(versions.toList(), emptyList()) }
    }

    override suspend fun fetchCurrent(): CurrentResult {
        calls++
        return respond()
    }
}

/** An [ArchiveSource] that answers each fetch with whatever [respond] returns or throws. */
internal class FakeArchiveSource : ArchiveSource {
    var calls = 0
        private set

    var respond: suspend () -> ArchiveResult = { ArchiveResult(emptyList(), 0) }

    fun serve(vararg versions: ScheduleVersion) {
        respond = { ArchiveResult(versions.toList(), 0) }
    }

    override suspend fun fetchArchive(): ArchiveResult {
        calls++
        return respond()
    }
}

/** A [PushSender] that remembers every push in [sent] as its topic and payload. */
internal class RecordingPushSender : PushSender {
    override val mode = "recording"

    val sent = mutableListOf<Pair<String, PushPayload>>()

    override suspend fun send(
        topic: String,
        payload: PushPayload,
    ) {
        sent += topic to payload
    }
}

/** A [Clock] that starts at [start] and moves with this test's virtual time. */
internal fun TestScope.virtualClock(start: Instant): Clock =
    object : Clock {
        override fun now(): Instant = start + testScheduler.currentTime.milliseconds
    }
