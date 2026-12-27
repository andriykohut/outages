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
import party.orlyk.outages.R
import party.orlyk.outages.alarm.Countdown
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.status.Outage
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.place
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class NotificationTextTest {
    private val res: Resources get() = ApplicationProvider.getApplicationContext<Context>().resources
    private val label = "Дім · 3.1"
    private val today = LocalDate(2026, 12, 16)

    @Test
    fun changeAlert() {
        val new = listOf(TimeRange(360, 570), TimeRange(1020, 1230))

        assertEquals(
            NotificationText("Дім · 3.1: графік змінився", "16:30–20:00 → 17:00–20:30"),
            res.changeNotification(label, HOME_TODAY, new),
        )
    }

    @Test
    fun publishedTomorrow() {
        assertEquals(
            NotificationText("Дім · 3.1: графік на завтра", "03:30–07:00, 14:00–17:30"),
            res.publishedNotification(label, DayLabel.TOMORROW, HOME_TOMORROW),
        )
    }

    @Test
    fun publishedToday() {
        assertEquals(
            NotificationText("Дім · 3.1: графік на сьогодні", "06:00–09:30, 16:30–20:00"),
            res.publishedNotification(label, DayLabel.TODAY, HOME_TODAY),
        )
    }

    @Test
    fun emergency() {
        val title = "Дім · 3.1: екстрені відключення"

        assertEquals(NotificationText(title, "Графік сьогодні не діє"), res.emergencyNotification(label, DayLabel.TODAY))
        assertEquals(NotificationText(title, "Графік на завтра не діє"), res.emergencyNotification(label, DayLabel.TOMORROW))
    }

    @Test
    @Config(qualifiers = "en")
    fun emergencyInEnglish() {
        assertEquals("Today's schedule does not apply", res.emergencyNotification(label, DayLabel.TODAY).text)
        assertEquals("Tomorrow's schedule does not apply", res.emergencyNotification(label, DayLabel.TOMORROW).text)
    }

    @Test
    @Config(qualifiers = "en")
    fun aNoticeDoesNotReadLikeAnEmergencyInEnglish() {
        assertEquals(
            NotificationText("Дім · 3.1: schedule may not hold", "Emergency outages announced at 09:32"),
            res.noticeNotification(label, LocalDateTime(2026, 12, 16, 9, 32, 30)),
        )
        assertEquals("Schedule may not hold", res.getString(R.string.notice_widget))
    }

    @Test
    fun headsUp() {
        val outage = Outage(LocalDateTime(2026, 12, 16, 16, 30), LocalDateTime(2026, 12, 16, 20, 0))

        assertEquals(
            NotificationText("Дім · 3.1: світло вимкнуть о 16:30", "Без світла з 16:30 до 20:00"),
            res.headsUpNotification(label, outage, today),
        )
    }

    @Test
    fun headsUpPastMidnight() {
        val outage = Outage(LocalDateTime(2026, 12, 16, 21, 30), LocalDateTime(2026, 12, 17, 2, 0))

        assertEquals("Без світла з 21:30 до 02:00 завтра", res.headsUpNotification(label, outage, today).text)
    }

    @Test
    fun countdownToTheStart() {
        val outage = Outage(LocalDateTime(2026, 12, 16, 16, 30), LocalDateTime(2026, 12, 16, 20, 0))

        assertEquals(
            NotificationText("Світло вимкнуть о 16:30", "Дім · 3.1 · з 16:30 до 20:00"),
            res.countdownNotification(label, Countdown(7, outage, started = false), today),
        )
    }

    @Test
    fun countdownToTheEnd() {
        val outage = Outage(LocalDateTime(2026, 12, 16, 16, 30), LocalDateTime(2026, 12, 16, 20, 0))

        assertEquals(
            NotificationText("Світло повернеться о 20:00", "Дім · 3.1 · за графіком"),
            res.countdownNotification(label, Countdown(7, outage, started = true), today),
        )
    }

    @Test
    fun countdownToAnEndPastMidnight() {
        val outage = Outage(LocalDateTime(2026, 12, 16, 23, 0), LocalDateTime(2026, 12, 17, 2, 0))

        assertEquals(
            "Світло повернеться о 02:00 завтра",
            res.countdownNotification(label, Countdown(7, outage, started = true), today).title,
        )
    }

    @Test
    fun powerBack() {
        assertEquals(
            NotificationText("Дім · 3.1: за графіком світло вже є", "Відключення закінчилося о 20:00"),
            res.powerBackNotification(label, LocalDateTime(2026, 12, 16, 20, 0), today),
        )
        assertEquals(
            "Відключення закінчилося о 00:00",
            res.powerBackNotification(label, LocalDateTime(2026, 12, 17, 0, 0), LocalDate(2026, 12, 17)).text,
        )
    }

    @Test
    fun summary() {
        val entries =
            listOf(
                "Дім · 3.1" to today(HOME_TODAY),
                "Робота · 2.1" to today(WORK_TODAY),
                "Дача · 1.1" to today(emptyList()),
                "Батьки · 4.2" to today(null),
            )

        assertEquals(
            NotificationText(
                "Сьогодні без світла",
                "Дім · 3.1 — 06:00–09:30, 16:30–20:00\n" +
                    "Робота · 2.1 — 09:30–12:30, 18:30–20:30\n" +
                    "Дача · 1.1 — без відключень\n" +
                    "Батьки · 4.2 — графік ще не отримано",
            ),
            res.summaryNotification(entries),
        )
    }

    @Test
    fun summaryNamesEmergency() {
        val entries = listOf("Робота · 2.1" to today(WORK_TODAY), label to today(null, emergency = true))

        assertEquals(
            NotificationText(
                "Графік на сьогодні",
                "Робота · 2.1 — 09:30–12:30, 18:30–20:30\n" +
                    "Дім · 3.1 — екстрені відключення, графік не діє",
            ),
            res.summaryNotification(entries),
        )
    }

    @Test
    fun summaryHasThePossibleHoursItIsGiven() {
        val entries =
            listOf(
                "Дім · 1.1" to today(HOME_TODAY).copy(todayPossible = WORK_TODAY),
                "Робота · 2.1" to today(emptyList()).copy(todayPossible = WORK_TODAY),
                "Дача · 3.1" to today(emptyList()).copy(todayPossible = emptyList()),
            )

        assertEquals(
            "Дім · 1.1 — 06:00–09:30, 16:30–20:00, можливо 09:30–12:30, 18:30–20:30\n" +
                "Робота · 2.1 — можливо 09:30–12:30, 18:30–20:30\n" +
                "Дача · 3.1 — без відключень",
            res.summaryNotification(entries).text,
        )
    }

    @Test
    fun notice() {
        assertEquals(
            NotificationText("Дім · 3.1: аварійні відключення", "Оголошено о 09:32, графік сьогодні може не діяти"),
            res.noticeNotification(label, LocalDateTime(2026, 12, 16, 9, 32, 30)),
        )
    }

    @Test
    fun summaryNamesTheNotice() {
        val entries =
            listOf(
                label to today(HOME_TODAY).copy(todayNoticeAt = LocalDateTime(2026, 12, 16, 6, 42)),
                "Робота · 2.1" to today(WORK_TODAY),
            )

        assertEquals(
            NotificationText(
                "Сьогодні без світла",
                "Дім · 3.1 — 06:00–09:30, 16:30–20:00, аварійні відключення\n" +
                    "Робота · 2.1 — 09:30–12:30, 18:30–20:30",
            ),
            res.summaryNotification(entries),
        )
    }

    @Test
    @Config(qualifiers = "en")
    fun summaryNamesEmergencyInEnglish() {
        assertEquals("Today's schedule", res.summaryNotification(listOf(label to today(null, emergency = true))).title)
    }

    private fun today(
        ranges: List<TimeRange>?,
        emergency: Boolean = false,
    ) = PlaceDays(place(1, "Дім", "3.1"), ranges, tomorrow = null, todayEmergency = emergency)
}
