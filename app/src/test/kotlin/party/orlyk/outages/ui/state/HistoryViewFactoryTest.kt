package party.orlyk.outages.ui.state

import android.app.Application
import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.core.api.HistoryDay
import party.orlyk.outages.core.api.HistoryResponse
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.kherson.KhersonSource
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.version
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class HistoryViewFactoryTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val morning = listOf(TimeRange(360, 570))
    private val evening = listOf(TimeRange(990, 1200))
    private val today = december(16)

    private fun december(day: Int) = LocalDate(2026, 12, day)

    private fun at(
        day: Int,
        hour: Int,
        minute: Int = 0,
    ) = LocalDateTime(2026, 12, day, hour, minute)

    private fun hours(
        publishedAt: LocalDateTime,
        ranges: List<TimeRange>,
        noticeAt: LocalDateTime? = null,
    ) = version(today, publishedAt, "3.1" to ranges, emergencyNoticeAt = noticeAt)

    private fun emergency(publishedAt: LocalDateTime) = version(today, publishedAt, emergency = setOf("3.1"))

    private fun view(
        history: HistoryResponse,
        source: SourceInfo = LoeSource.INFO,
        today: LocalDate = history.today,
        resources: Resources = app.resources,
    ) = HistoryViewFactory(resources).view(history, source, today)

    private fun changes(
        vararg versions: ScheduleVersion,
        source: SourceInfo = LoeSource.INFO,
    ) = view(HistoryResponse("loe", "3.1", today, days = emptyList(), versions.toList()), source).changes

    private fun stats(
        today: LocalDate,
        days: List<HistoryDay>,
        resources: Resources = app.resources,
    ) = assertNotNull(view(HistoryResponse("loe", "3.1", today, days, versions = emptyList()), resources = resources).stats)

    private val kyivsDays =
        (24..29).map { day -> HistoryDay(december(day), listOf(TimeRange(0, 1050)).takeIf { day == 27 }, emergency = true) }

    @Test
    fun theMockupsChanges() {
        val moved = morning + TimeRange(1020, 1230)

        val changes =
            changes(
                hours(at(15, 21, 32), morning),
                hours(at(16, 5, 40), HOME_TODAY),
                hours(at(16, 11, 2), HOME_TODAY),
                hours(at(16, 14, 20), moved),
            )

        assertEquals("Сьогодні, 16 грудня", changes.title)
        assertEquals("2 оновлення сьогодні, останнє о 14:20", changes.summary)
        assertEquals(
            listOf(
                ChangeRow("14:20", "останнє", "16:30–20:00 → 17:00–20:30", HOME_TODAY to moved),
                ChangeRow("05:40", null, "Додано 16:30–20:00", morning to HOME_TODAY),
                ChangeRow("21:32", "учора", "Перший графік на 16 грудня:\nбез світла 06:00–09:30", bars = null, isFirstSchedule = true),
            ),
            changes.rows,
        )
        assertEquals("Львівобленерго: лише оновлення, що змінили щось для групи 3.1.", changes.foot)
    }

    @Test
    fun onlyTheFirstSchedule() {
        val changes = changes(hours(at(14, 21), emptyList()))

        assertEquals("Сьогодні оновлень не було", changes.summary)
        assertEquals(
            listOf(ChangeRow("21:00", "14.12", "Перший графік на 16 грудня:\nбез відключень", bars = null, isFirstSchedule = true)),
            changes.rows,
        )
    }

    @Test
    fun oneUpdate() = assertEquals("1 оновлення сьогодні, о 05:00", changes(hours(at(15, 21), morning), hours(at(16, 5), evening)).summary)

    @Test
    fun noticeAndEmergencyRows() {
        val changes =
            changes(
                hours(at(15, 21), morning),
                hours(at(16, 6), morning, noticeAt = at(16, 6)),
                hours(at(16, 7), morning),
                emergency(at(16, 8)),
                hours(at(16, 9), evening),
                hours(at(16, 10), morning, noticeAt = at(16, 10)),
                emergency(at(16, 11)),
                version(today, at(16, 12)),
            )

        assertEquals(
            listOf(
                "Екстрені відключення скасовано, нового графіка ще немає",
                "Екстрені відключення: графік не діє",
                "16:30–20:00 → 06:00–09:30\nАварійні відключення, графік може не діяти",
                "Графік знову діє: 16:30–20:00",
                "Екстрені відключення: графік не діє",
                "Аварійні відключення скасовано",
                "Аварійні відключення, графік може не діяти",
                "Перший графік на 16 грудня:\nбез світла 06:00–09:30",
            ),
            changes.rows.map { it.text },
        )
        assertEquals(listOf(evening to morning), changes.rows.mapNotNull { it.bars })
    }

    @Test
    fun aDayThatStartsUnderEmergency() =
        assertEquals(listOf("Екстрені відключення: графік не діє"), changes(emergency(at(16, 0))).rows.map { it.text })

    @Test
    fun aScheduleThatIsWithdrawn() =
        assertEquals("Графік скасовано", changes(hours(at(15, 21), morning), version(today, at(16, 5))).rows.first().text)

    @Test
    fun noVersionsToday() {
        val changes = changes()

        assertEquals("Графік на сьогодні ще не отримано", changes.summary)
        assertEquals(emptyList(), changes.rows)
    }

    @Test
    fun anAnswerFromYesterdayIsNotCalledToday() {
        val history =
            HistoryResponse(
                "loe",
                "3.1",
                today,
                days = listOf(HistoryDay(december(15), morning), HistoryDay(today, HOME_TODAY)),
                versions = listOf(hours(at(15, 21), morning), hours(at(16, 5), HOME_TODAY)),
            )

        val view = view(history, today = december(17))

        assertEquals("16 грудня", view.changes.title)
        assertNull(view.changes.summary)
        assertEquals(listOf(null, "15.12"), view.changes.rows.map { it.timeNote })
        val days = assertNotNull(view.stats).sections.single().rows
        assertEquals(listOf("вт, 15.12", "ср, 16.12"), days.map { it.label })
        assertFalse(days.any { it.isToday })
    }

    @Test
    fun aWeekThatEndedYesterdayIsNotCalledTheLastSevenDays() {
        val week = HistoryResponse("loe", "3.1", today, (10..16).map { HistoryDay(december(it), morning) }, versions = emptyList())

        assertEquals("без світла за графіком\nза останні 7 днів", view(week, today = today).stats?.note)
        assertEquals("без світла за графіком\nз 10 грудня", view(week, today = december(17)).stats?.note)
    }

    @Test
    fun hoursThatRoundToZeroHaveNoBar() {
        val rows =
            stats(today, listOf(HistoryDay(december(15), listOf(TimeRange(960, 962))), HistoryDay(today, morning))).sections.first().rows

        assertEquals(listOf("0 год" to 0f, "3,5 год" to 1f), rows.map { it.value to it.share })
    }

    @Test
    fun kyivsStatistics() {
        val stats = stats(december(29), kyivsDays)

        assertEquals("17,5 год", stats.headline)
        assertEquals("без світла за графіком\nз 24 грудня", stats.note)
        assertEquals("+ 5\u00A0днів екстрених відключень", stats.extra)
        assertEquals("Львівобленерго, група 3.1. Це години за графіком, а не справжні відключення.", stats.foot)
        val section = stats.sections.single()
        assertEquals("По днях", section.label)
        assertEquals(StatRow("чт, 24.12", value = null, share = 0f, "екстрені відключення"), section.rows.first())
        assertEquals(StatRow("нд, 27.12", "17,5 год", share = 1f, note = null), section.rows[3])
        assertEquals(StatRow("сьогодні", value = null, share = 0f, "екстрені відключення", isToday = true), section.rows.last())
    }

    @Test
    fun aSectionReadsAsOneSentence() =
        assertEquals(
            "По днях: чт, 24.12 — екстрені відключення; пт, 25.12 — екстрені відключення; сб, 26.12 — екстрені відключення; " +
                "нд, 27.12 — 17,5 год; пн, 28.12 — екстрені відключення; сьогодні — екстрені відключення",
            stats(december(29), kyivsDays).sections.single().description,
        )

    @Test
    fun onlyEmergencyDays() {
        val stats = stats(december(29), (24..29).map { HistoryDay(december(it), ranges = null, emergency = true) })

        assertEquals("6\u00A0днів екстрених відключень", stats.headline)
        assertEquals("з 24 грудня, години невідомі", stats.note)
        assertNull(stats.extra)
        assertFalse("0 год" in stats.toString())
    }

    @Test
    fun aDayThatWasNotRead() {
        val days = listOf(24, 26, 27, 28, 29).map { HistoryDay(december(it), ranges = null) }

        val stats = stats(december(29), days)

        assertEquals("0 год", stats.headline)
        assertEquals("+ 1\u00A0день без даних", stats.extra)
        assertEquals(StatRow("пт, 25.12", value = null, share = 0f, "немає даних"), stats.sections.single().rows[1])

        val withEmergency = days.map { if (it.date.day > 27) it.copy(emergency = true) else it }
        assertEquals("+ 2\u00A0дні екстрених відключень, 1\u00A0день без даних", stats(december(29), withEmergency).extra)
    }

    @Test
    fun aWeekThatWasNotRead() {
        val stats = stats(december(29), listOf(HistoryDay(december(10), morning)))

        assertEquals("7\u00A0днів без даних", stats.headline)
        assertEquals("за останні 7 днів, години невідомі", stats.note)
        assertNull(stats.extra)
    }

    @Test
    fun weeksAndMonths() {
        val days =
            generateSequence(LocalDate(2026, 11, 20)) { it.plus(1, DateTimeUnit.DAY) }
                .takeWhile { it <= december(22) }
                .map { date ->
                    if (date in december(3)..december(4)) {
                        HistoryDay(date, ranges = null, emergency = true)
                    } else {
                        HistoryDay(date, listOf(TimeRange(0, 60)))
                    }
                }.toList()

        val stats = stats(december(22), days)

        assertEquals("7 год", stats.headline)
        assertEquals("без світла за графіком\nза останні 7 днів", stats.note)
        val (_, weeks, months) = stats.sections
        assertEquals("По тижнях" to "По місяцях", weeks.label to months.label)
        assertEquals(listOf("25 лист.–1 груд.", "2–8 груд.", "9–15 груд.", "16–22 груд."), weeks.rows.map { it.label })
        assertEquals(StatRow("2–8 груд.", "5 год", share = 5 / 7f, "+ 2\u00A0дні екстрених відключень"), weeks.rows[1])
        assertEquals(listOf("листопад (з 20-го)", "грудень (до 22-го)"), months.rows.map { it.label })
        assertEquals(listOf("11 год", "20 год"), months.rows.map { it.value })
    }

    @Test
    fun hoursHaveAtMostOneDecimal() {
        val days =
            listOf(1050, 420, 0, 20).mapIndexed { i, minutes ->
                HistoryDay(december(26 + i), if (minutes == 0) emptyList() else listOf(TimeRange(0, minutes)))
            }
        val english = app.createConfigurationContext(Configuration().apply { setLocale(Locale.ENGLISH) }).resources

        fun values(resources: Resources) =
            stats(december(29), days, resources)
                .sections
                .first()
                .rows
                .map { it.value }

        assertEquals(listOf<String?>("17,5 год", "7 год", "0 год", "0,3 год"), values(app.resources))
        assertEquals(listOf<String?>("17.5 h", "7 h", "0 h", "0.3 h"), values(english))
    }

    @Test
    fun khersonsFootSaysAnnouncedOnly() {
        val history =
            HistoryResponse("kherson", "3.1", today, listOf(HistoryDay(today, emptyList())), listOf(hours(at(15, 21), emptyList())))

        val view = view(history, KhersonSource.INFO)

        assertEquals("${KhersonSource.INFO.name}, група 3.1. Лише оголошені відключення.", assertNotNull(view.stats).foot)
        assertEquals(
            "Перший графік на 16 грудня:\nвідключень не оголошено",
            view.changes.rows
                .single()
                .text,
        )
    }

    @Test
    fun noDaysNoStatistics() = assertNull(view(HistoryResponse("loe", "3.1", today, emptyList(), emptyList())).stats)
}
