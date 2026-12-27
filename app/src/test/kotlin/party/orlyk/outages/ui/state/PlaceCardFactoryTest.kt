package party.orlyk.outages.ui.state

import android.app.Application
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import kotlinx.datetime.LocalDateTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.kherson.KhersonSource
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.db.SourceSync
import party.orlyk.outages.status.PowerStatus
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.place
import party.orlyk.outages.text.DayLabel
import party.orlyk.outages.text.StatusLines
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class PlaceCardFactoryTest {
    private val res: Resources get() = ApplicationProvider.getApplicationContext<Application>().resources
    private val factory get() = PlaceCardFactory(res)
    private val now = Instant.parse("2026-12-16T12:05:00Z")
    private val home = place(1, "Дім", "3.1")

    @Test
    fun mockupCard() {
        val sync = SourceSync("loe", checkedAt = now - 3.minutes)

        val card = factory.card(PlaceDays(home, HOME_TODAY, null), sync, now, sources = SourceList.BuiltIn)

        assertEquals(1, card.placeId)
        assertEquals("Дім", card.name)
        assertEquals("3.1", card.group)
        assertEquals("Львівобленерго · оновлено 3 хв тому", card.sourceLine)
        assertEquals(PowerStatus.On(LocalDateTime(2026, 12, 16, 16, 30)), card.status)
        assertEquals(StatusLines("Світло є", "до 16:30", "(ще 2 год 25 хв)", "Світло є до 16:30", "16:30", null), card.lines)
        assertEquals(HOME_TODAY, card.today.ranges)
        assertEquals("06:00–09:30, 16:30–20:00", card.today.text)
        assertEquals("Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00", card.today.description)
        assertEquals(845, card.today.nowMinute)
        assertEquals("14:05", card.today.nowLabel)
        assertNull(card.tomorrow.ranges)
        assertEquals("Графік на завтра ще не опубліковано", card.tomorrow.text)
        assertEquals("Графік на завтра ще не опубліковано", card.tomorrow.description)
        assertNull(card.tomorrow.nowMinute)
        assertNull(card.tomorrow.nowLabel)
    }

    @Test
    fun unknownTodayIsNotAnEmptyBar() {
        val card = factory.card(PlaceDays(home, null, null), sync = null, now = now, sources = SourceList.BuiltIn)

        assertNull(card.today.ranges)
        assertEquals("Графік на сьогодні ще не отримано", card.today.text)
        assertEquals("Графік на сьогодні ще не отримано", card.today.description)
        assertEquals(PowerStatus.Unknown, card.status)
        assertEquals("Графік невідомий", card.lines.headline)
        assertEquals("Львівобленерго · ще не оновлено", card.sourceLine)
    }

    @Test
    fun emergencyToday() {
        val card = factory.card(PlaceDays(home, null, null, todayEmergency = true), sync = null, now = now, sources = SourceList.BuiltIn)

        assertEquals(PowerStatus.Emergency, card.status)
        assertNull(card.today.ranges)
        assertEquals("Екстрені відключення: графік не діє", card.today.text)
        assertEquals("Екстрені відключення: графік не діє", card.today.description)
        assertEquals(845, card.today.nowMinute)
    }

    @Test
    fun emergencyTomorrowLeavesTodaysHours() {
        val card =
            factory.card(
                PlaceDays(home, HOME_TODAY, null, tomorrowEmergency = true),
                sync = null,
                now = now,
                sources = SourceList.BuiltIn,
            )

        assertEquals(PowerStatus.On(LocalDateTime(2026, 12, 16, 16, 30)), card.status)
        assertEquals(HOME_TODAY, card.today.ranges)
        assertNull(card.tomorrow.ranges)
        assertEquals("Екстрені відключення: графік не діє", card.tomorrow.text)
        assertEquals("Екстрені відключення: графік не діє", card.tomorrow.description)
    }

    @Test
    fun noticeOfToday() {
        val days = PlaceDays(home, HOME_TODAY, HOME_TOMORROW, todayNoticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30))
        val without = factory.card(days.copy(todayNoticeAt = null), sync = null, now = now, sources = SourceList.BuiltIn)

        val card = factory.card(days, sync = null, now = now, sources = SourceList.BuiltIn)

        assertEquals("09:32", card.noticeTime)
        assertEquals("За\u00A0графіком світло\u00A0є", card.lines.headline)
        assertEquals(PowerStatus.On(LocalDateTime(2026, 12, 16, 16, 30)), card.status)
        assertEquals(without.today, card.today)
        assertEquals(without.tomorrow, card.tomorrow)
        assertNull(without.noticeTime)
    }

    @Test
    fun noNoticeWithoutHours() {
        val days = PlaceDays(home, null, null, todayNoticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30))

        val card = factory.card(days, sync = null, now = now, sources = SourceList.BuiltIn)

        assertNull(card.noticeTime)
        assertEquals("Графік невідомий", card.lines.headline)
    }

    private val possible = listOf(TimeRange(120, 360), TimeRange(840, 990))

    private fun card(
        days: PlaceDays,
        showPossible: Boolean,
    ) = factory.card(days, sync = null, now = now, sources = SourceList.BuiltIn, showPossible = showPossible)

    /** The present, 14:05, is inside a possible outage. */
    @Test
    fun possibleOutagesAreShownOnlyWhenSwitchedOn() {
        val days = PlaceDays(home, HOME_TODAY, HOME_TOMORROW, todayPossible = possible, tomorrowPossible = emptyList())
        val unmarked = card(days.copy(todayPossible = null, tomorrowPossible = null), showPossible = true)

        val off = card(days, showPossible = false)
        val on = card(days, showPossible = true)

        assertNull(unmarked.possibleSwitch)
        assertEquals(PossibleSwitch(on = false, "Якщо обмеження посилять"), off.possibleSwitch)
        assertEquals(unmarked, off.copy(possibleSwitch = null))
        assertEquals(PossibleSwitch(on = true, "02:00–\u206006:00, 14:00–\u206016:30"), on.possibleSwitch)
        assertEquals(possible, on.today.possible)
        assertEquals("02:00–\u206006:00, 14:00–\u206016:30", on.today.possibleText)
        assertEquals(
            "Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00. Можливі відключення з 02:00 до 06:00 і з 14:00 до 16:30",
            on.today.description,
        )
        assertEquals(unmarked.tomorrow, on.tomorrow)
        assertEquals(unmarked.status to unmarked.lines, on.status to on.lines)
    }

    @Test
    fun theSwitchSaysWhenTodayHasNoPossibleOutages() {
        val today = card(PlaceDays(home, HOME_TODAY, null, todayPossible = emptyList()), showPossible = true)
        val unknown = card(PlaceDays(home, null, HOME_TOMORROW, tomorrowPossible = possible), showPossible = true)

        assertEquals(PossibleSwitch(on = true, "Сьогодні немає"), today.possibleSwitch)
        assertNull(today.today.possibleText)
        assertEquals(PossibleSwitch(on = true, "Якщо обмеження посилять"), unknown.possibleSwitch)
        assertEquals(possible, unknown.tomorrow.possible)
    }

    @Test
    fun aSourceThatAnnouncesLateAlwaysShowsPossibleOutages() {
        val place = place(1, "Дім", "2.3", sourceId = "kherson")
        val days = PlaceDays(place, emptyList(), emptyList(), todayPossible = possible, tomorrowPossible = possible)

        for (showPossible in listOf(false, true)) {
            val card = factory.card(days, sync = null, now = now, sources = listOf(KhersonSource.INFO), showPossible = showPossible)

            assertNull(card.possibleSwitch)
            assertEquals(PowerStatus.On(until = null), card.status)
            assertEquals("відключень не оголошено", card.lines.until)
            for (day in listOf(card.today, card.tomorrow)) {
                assertEquals("відключень не оголошено", day.text)
                assertEquals(possible, day.possible)
                assertEquals("02:00–\u206006:00, 14:00–\u206016:30", day.possibleText)
            }
            assertEquals(
                "Сьогодні відключень не оголошено. Можливі відключення з 02:00 до 06:00 і з 14:00 до 16:30",
                card.today.description,
            )
        }
    }

    @Test
    fun aSourceThatAnnouncesLateHasAnnouncedOutagesAsOthersDo() {
        val place = place(1, "Дім", "2.3", sourceId = "kherson")
        val announced = PlaceDays(place, HOME_TODAY, null, todayPossible = possible)
        val late = factory.card(announced, sync = null, now = now, sources = listOf(KhersonSource.INFO))
        val other = factory.card(announced.copy(place = home), sync = null, now = now, sources = SourceList.BuiltIn, showPossible = true)

        assertEquals(other.today, late.today)
        assertEquals(other.tomorrow, late.tomorrow)
        assertEquals(other.lines, late.lines)
    }

    @Test
    fun publishedEmptyDay() {
        val card = factory.card(PlaceDays(home, emptyList(), null), sync = null, now = now, sources = SourceList.BuiltIn)

        assertEquals(emptyList(), card.today.ranges)
        assertEquals("без відключень", card.today.text)
        assertEquals("Сьогодні без відключень", card.today.description)
    }

    @Test
    fun dayViewOfTomorrowHasNoNowMarker() {
        val view = factory.dayView(DayLabel.TOMORROW, HOME_TODAY, now)

        assertEquals(HOME_TODAY, view.ranges)
        assertEquals("Завтра без світла з 06:00 до 09:30 і з 16:30 до 20:00", view.description)
        assertNull(view.nowMinute)
        assertNull(view.nowLabel)
    }

    @Test
    fun aSourceOutsideTheListIsNamedByItsId() {
        val sync = SourceSync("loe", checkedAt = now - 3.minutes)

        val card = factory.card(PlaceDays(home, HOME_TODAY, null), sync, now, sources = emptyList())

        assertEquals("loe · оновлено 3 хв тому", card.sourceLine)
    }
}
