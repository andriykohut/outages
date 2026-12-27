package party.orlyk.outages.text

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.testing.HOME_TODAY
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class ScheduleTextTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val res: Resources get() = context.resources
    private val english: Resources
        get() = context.createConfigurationContext(Configuration().apply { setLocale(Locale.ENGLISH) }).resources

    @Test
    fun rangesAndEmpty() {
        assertEquals("06:00–09:30, 16:30–20:00", res.rangesText(HOME_TODAY))
        assertEquals("без відключень", res.rangesText(emptyList()))
        assertEquals("no outages", english.rangesText(emptyList()))
    }

    @Test
    fun change() {
        val new = listOf(TimeRange(360, 570), TimeRange(1020, 1230))

        assertEquals("16:30–20:00 → 17:00–20:30", res.changeText(HOME_TODAY, new))
        assertEquals("06:00–09:30 → без відключень", res.changeText(listOf(TimeRange(360, 570)), emptyList()))
    }

    @Test
    fun changeAddsRange() {
        val evening = TimeRange(1260, 1380)

        assertEquals("додано 21:00–23:00", res.changeText(HOME_TODAY, HOME_TODAY + evening))
        assertEquals("added 21:00–23:00", english.changeText(HOME_TODAY, HOME_TODAY + evening))
    }

    @Test
    fun changeCancelsRange() {
        val morning = listOf(TimeRange(360, 570))

        assertEquals("скасовано 16:30–20:00", res.changeText(HOME_TODAY, morning))
        assertEquals("cancelled 16:30–20:00", english.changeText(HOME_TODAY, morning))
    }

    @Test
    fun changeFromOrToNoOutagesKeepsBothSides() {
        val evening = listOf(TimeRange(1260, 1380))

        assertEquals("без відключень → 21:00–23:00", res.changeText(emptyList(), evening))
        assertEquals("21:00–23:00 → без відключень", res.changeText(evening, emptyList()))
    }

    @Test
    fun changeOfASourceThatAnnouncesLateNeverSaysNoOutages() {
        val evening = listOf(TimeRange(1260, 1380))

        assertEquals("додано 21:00–23:00", res.changeText(emptyList(), evening, announcesLate = true))
        assertEquals("скасовано 21:00–23:00", res.changeText(evening, emptyList(), announcesLate = true))
        assertEquals("16:30–20:00 → 21:00–23:00", res.changeText(listOf(TimeRange(990, 1200)), evening, announcesLate = true))
    }

    @Test
    fun barDescriptionTwo() {
        assertEquals("Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00", res.dayBarDescription(DayLabel.TODAY, HOME_TODAY))
    }

    @Test
    fun barDescriptionThree() {
        val ranges = listOf(TimeRange(210, 420), TimeRange(720, 780), TimeRange(1290, 1440))

        assertEquals(
            "Завтра без світла з 03:30 до 07:00, з 12:00 до 13:00 і з 21:30 до 24:00",
            res.dayBarDescription(DayLabel.TOMORROW, ranges),
        )
    }

    @Test
    fun barDescriptionWithPossibleOutages() {
        val possible = listOf(TimeRange(120, 360), TimeRange(1200, 1440))

        assertEquals(
            "Сьогодні без світла з 16:00 до 18:00. Можливі відключення з 02:00 до 06:00 і з 20:00 до 24:00",
            res.dayBarDescription(DayLabel.TODAY, listOf(TimeRange(960, 1080)), possible),
        )
        assertEquals(
            "Tomorrow no outages. Outages possible from 02:00 to 06:00 and from 20:00 to 24:00",
            english.dayBarDescription(DayLabel.TOMORROW, emptyList(), possible),
        )
    }

    @Test
    fun possibleHoursDoNotBreakInsideARange() {
        assertEquals("02:00–\u206006:00, 20:00–\u206024:00", possibleText(listOf(TimeRange(120, 360), TimeRange(1200, 1440))))
    }

    @Test
    fun barDescriptionNone() {
        assertEquals("Сьогодні без відключень", res.dayBarDescription(DayLabel.TODAY, emptyList()))
    }

    @Test
    fun dateHeader() {
        val date = LocalDate(2026, 12, 16)

        assertEquals("Середа, 16 грудня", res.dateHeader(date))
        assertEquals("Wednesday, 16 December", english.dateHeader(date))
    }

    @Test
    @Config(qualifiers = "ru")
    fun dateHeaderFollowsTheLanguageOfTheStrings() {
        assertEquals("Середа, 16 грудня", res.dateHeader(LocalDate(2026, 12, 16)))
    }

    @Test
    fun sourceLineAges() {
        val now = Instant.parse("2026-12-16T12:05:00Z")
        val source = "Львівобленерго"

        assertEquals("Львівобленерго · ще не оновлено", res.sourceLine(source, null, now))
        assertEquals("Львівобленерго · оновлено щойно", res.sourceLine(source, now - 30.seconds, now))
        assertEquals("Львівобленерго · оновлено 3 хв тому", res.sourceLine(source, now - 3.minutes, now))
        assertEquals("Львівобленерго · оновлено 2 год тому", res.sourceLine(source, now - 2.hours - 10.minutes, now))
        assertEquals("Львівобленерго · оновлено 15.12 о 12:05", res.sourceLine(source, now - 26.hours, now))
        assertEquals("Львівобленерго · оновлено щойно", res.sourceLine(source, now + 5.minutes, now))
    }

    @Test
    fun placeLabel() {
        assertEquals("Дім · 3.1", res.placeLabel("Дім", "3.1"))
    }
}
