package party.orlyk.outages.text

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.status.PowerStatus
import kotlin.test.assertEquals
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class StatusTextTest {
    private val res: Resources get() = ApplicationProvider.getApplicationContext<Context>().resources
    private val at1405 = Instant.parse("2026-12-16T12:05:00Z")

    @Test
    fun onLines() {
        val lines = res.statusLines(PowerStatus.On(LocalDateTime(2026, 12, 16, 16, 30)), at1405)

        assertEquals(StatusLines("Світло є", "до 16:30", "(ще 2 год 25 хв)", "Світло є до 16:30", "16:30", null), lines)
    }

    @Test
    fun offLines() {
        val lines = res.statusLines(PowerStatus.Off(LocalDateTime(2026, 12, 16, 20, 0)), Instant.parse("2026-12-16T16:20:00Z"))

        assertEquals(StatusLines("Світла немає", "повернеться о 20:00", "(ще 1 год 40 хв)", "Світла немає до 20:00", "20:00", null), lines)
    }

    @Test
    fun byScheduleTheHeadlineSpeaksForTheSchedule() {
        val on = res.statusLines(PowerStatus.On(LocalDateTime(2026, 12, 16, 16, 30)), at1405, bySchedule = true)
        val onHeadline = "За\u00A0графіком світло\u00A0є"
        assertEquals(StatusLines(onHeadline, "до 16:30", "(ще 2 год 25 хв)", "За графіком є до 16:30", "16:30", null), on)

        val at1820 = Instant.parse("2026-12-16T16:20:00Z")
        val off = res.statusLines(PowerStatus.Off(LocalDateTime(2026, 12, 16, 20, 0)), at1820, bySchedule = true)
        val offHeadline = "За\u00A0графіком світла\u00A0немає"
        assertEquals(StatusLines(offHeadline, "повернеться о 20:00", "(ще 1 год 40 хв)", "За графіком немає до 20:00", "20:00", null), off)

        val noOutageAhead = res.statusLines(PowerStatus.On(until = null), at1405, bySchedule = true)
        assertEquals(StatusLines(onHeadline, "відключень за графіком більше немає", null, onHeadline, null, null), noOutageAhead)
    }

    @Test
    fun byScheduleChangesNoStateWithoutHours() {
        for (status in listOf(PowerStatus.Unknown, PowerStatus.Emergency)) {
            assertEquals(res.statusLines(status, at1405), res.statusLines(status, at1405, bySchedule = true))
        }
    }

    @Test
    fun emergencyLines() {
        val lines = res.statusLines(PowerStatus.Emergency, at1405)

        val headline = "Екстрені відключення"
        assertEquals(StatusLines(headline, "Графік не діє, час увімкнення невідомий", null, headline, null, null), lines)
    }

    @Test
    fun tomorrowTime() {
        val lines = res.statusLines(PowerStatus.On(LocalDateTime(2026, 12, 17, 3, 30)), Instant.parse("2026-12-16T20:00:00Z"))

        assertEquals("до 03:30 завтра", lines.until)
        assertEquals("03:30", lines.nextTime)
        assertEquals("завтра", lines.nextDay)
    }

    @Test
    fun midnightReadsTwentyFour() {
        val lines = res.statusLines(PowerStatus.Off(LocalDateTime(2026, 12, 17, 0, 0)), Instant.parse("2026-12-16T21:00:00Z"))

        assertEquals("повернеться о 24:00", lines.until)
        assertEquals("(ще 1 год)", lines.remaining)
        assertEquals("24:00", lines.nextTime)
        assertEquals(null, lines.nextDay)
    }

    @Test
    fun endOfTomorrowReadsTwentyFourTomorrow() {
        val time = LocalDateTime(2026, 12, 18, 0, 0)

        assertEquals("24:00 завтра", formatTime(time, LocalDate(2026, 12, 16), res))
    }

    @Test
    fun noMoreOutages() {
        val lines = res.statusLines(PowerStatus.On(until = null), at1405)

        assertEquals(StatusLines("Світло є", "відключень за графіком більше немає", null, "Світло є", null, null), lines)
    }

    @Test
    fun unknownLines() {
        val lines = res.statusLines(PowerStatus.Unknown, at1405)

        assertEquals(StatusLines("Графік невідомий", null, null, "Графік невідомий", null, null), lines)
    }

    @Test
    fun remainingRoundsUp() {
        val inMidMinute = res.statusLines(PowerStatus.On(LocalDateTime(2026, 12, 16, 16, 30)), Instant.parse("2026-12-16T12:05:30Z"))
        val underOneHour = res.statusLines(PowerStatus.On(LocalDateTime(2026, 12, 16, 14, 30)), at1405)

        assertEquals("(ще 2 год 25 хв)", inMidMinute.remaining)
        assertEquals("(ще 25 хв)", underOneHour.remaining)
    }

    @Test
    fun remainingAcrossDst() {
        val lines = res.statusLines(PowerStatus.On(LocalDateTime(2027, 3, 28, 5, 0)), Instant.parse("2027-03-28T00:30:00Z"))

        assertEquals("(ще 1 год 30 хв)", lines.remaining)
    }

    @Test
    fun remainingNeverNegativeDuringDstFallBack() {
        // 25 October 2026 03:15 EET (second 03:xx hour, 01:15Z): LocalDateTime(03:30) resolves to the first 03:30 (00:30Z).
        val lines = res.statusLines(PowerStatus.On(LocalDateTime(2026, 10, 25, 3, 30)), Instant.parse("2026-10-25T01:15:00Z"))

        assertEquals("(ще 0 хв)", lines.remaining)
    }

    @Test
    @Config(qualifiers = "en")
    fun onLinesEnglish() {
        val lines = res.statusLines(PowerStatus.On(LocalDateTime(2026, 12, 16, 16, 30)), at1405)

        assertEquals(StatusLines("Power on", "until 16:30", "(2 h 25 min left)", "Power on until 16:30", "16:30", null), lines)
    }
}
