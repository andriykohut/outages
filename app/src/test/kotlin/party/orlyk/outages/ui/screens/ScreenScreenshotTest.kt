package party.orlyk.outages.ui.screens

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.kherson.KhersonSource
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.core.source.mykolaiv.MykolaivSource
import party.orlyk.outages.data.AppLanguage
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.ThemeMode
import party.orlyk.outages.data.db.SourceSync
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.assertTouchTargetsAreLargeEnough
import party.orlyk.outages.testing.place
import party.orlyk.outages.text.DayLabel
import party.orlyk.outages.text.dateHeader
import party.orlyk.outages.ui.state.MainUiState
import party.orlyk.outages.ui.state.PlaceCard
import party.orlyk.outages.ui.state.PlaceCardFactory
import party.orlyk.outages.ui.state.PlaceDraft
import party.orlyk.outages.ui.state.PlaceFlowState
import party.orlyk.outages.ui.state.SettingsUiState
import party.orlyk.outages.ui.state.regionOptions
import party.orlyk.outages.ui.theme.OutagesTheme
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The goldens of the screens, each in the light and the dark theme: the visual contract with
 * `docs/design/screens.html`. They show the mockups' day, 16 December 2026 at 14:05 in Kyiv, in
 * Ukrainian, on a phone 360 dp wide at 2 px per dp. The mockups' status bar is the system's, so
 * a golden starts where the app's own content does.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "uk-w360dp-h780dp-xhdpi")
class ScreenScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val cards = PlaceCardFactory(resources)
    private val now = Instant.parse("2026-12-16T12:05:00Z")
    private val loe = LoeSource.INFO

    @Test
    fun main() = shoot("main") { Main(mainState(home(), work())) }

    @Test
    fun main_tomorrowPublished() =
        shoot("main_tomorrowPublished") {
            Main(mainState(home(tomorrow = HOME_TOMORROW), work(tomorrow = emptyList())))
        }

    @Test
    fun main_unknownToday() = shoot("main_unknownToday") { Main(mainState(home(today = null), work(today = null))) }

    @Test
    fun main_emergency() =
        shoot("main_emergency") {
            Main(
                mainState(
                    home(today = null, todayEmergency = true, tomorrowEmergency = true),
                    work(today = null, todayEmergency = true, tomorrowEmergency = true),
                ),
            )
        }

    @Test
    fun main_notice() = shoot("main_notice") { Main(noticeState()) }

    @Test
    fun main_notice_off() = shoot("main_notice_off") { Main(noticeState(at = now + 270.minutes)) }

    @Test
    fun main_notice_font150() =
        shoot("main_notice_font150", themes = listOf(false)) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f)) {
                Main(noticeState())
            }
        }

    @Test
    fun place_notice() =
        shoot("place_notice") {
            PlaceScreen(home(tomorrow = HOME_TOMORROW, noticeAt = noticeAt), onBack = {}, onEdit = {}, onShowPossible = {})
        }

    @Test
    fun main_possible() = shoot("main_possible") { Main(possibleState()) }

    @Test
    fun main_possible_font150() =
        shoot("main_possible_font150", themes = listOf(false)) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f)) {
                Main(possibleState())
            }
        }

    @Test
    fun place_possible_off() =
        shoot("place_possible_off") {
            PlaceScreen(mykolaiv("1.1", showPossible = false), onBack = {}, onEdit = {}, onShowPossible = {})
        }

    @Test
    fun place_possible() =
        shoot("place_possible") {
            PlaceScreen(mykolaiv("1.1", tomorrow = true), onBack = {}, onEdit = {}, onShowPossible = {})
        }

    @Test
    fun place_possible_notice() =
        shoot("place_possible_notice") {
            PlaceScreen(
                mykolaiv("1.1", noticeAt = LocalDateTime(2026, 12, 25, 9, 32, 30)),
                onBack = {},
                onEdit = {},
                onShowPossible = {},
            )
        }

    @Test
    fun place_possible_font150() =
        shoot("place_possible_font150", themes = listOf(false)) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f)) {
                PlaceScreen(mykolaiv("1.1"), onBack = {}, onEdit = {}, onShowPossible = {})
            }
        }

    @Test
    fun main_kherson() =
        shoot("main_kherson") {
            Main(
                mainState(kherson("2.3"), kherson("5.1", listOf(TimeRange(720, 900))))
                    .copy(dateHeader = resources.dateHeader(LocalDate(2026, 12, 27))),
            )
        }

    @Test
    fun place_kherson() =
        shoot("place_kherson") {
            PlaceScreen(kherson("2.3"), onBack = {}, onEdit = {}, onShowPossible = {})
        }

    @Test
    fun place_kherson_announced() =
        shoot("place_kherson_announced") {
            PlaceScreen(kherson("5.1", listOf(TimeRange(720, 900))), onBack = {}, onEdit = {}, onShowPossible = {})
        }

    @Test
    fun group_kherson() =
        shoot("group_kherson") {
            val source = KhersonSource.INFO
            val state = flowState(newDraft.copy(sourceId = source.id, groupId = "2.3"), source)
            GroupScreen(state.copy(groupPreview = kherson("2.3").today), onBack = {}, onGroup = {}, onNext = {})
        }

    @Test
    fun theWholeRowSwitchesPossibleOutages() {
        val changes = mutableListOf<Boolean>()
        compose.setContent {
            OutagesTheme {
                PlaceScreen(
                    mykolaiv("1.1", showPossible = false),
                    onBack = {},
                    onEdit = {},
                    onShowPossible = { changes += it },
                )
            }
        }

        compose
            .onNodeWithText("Можливі відключення")
            .assertIsOff()
            .assertTextContains("Якщо обмеження посилять")
            .performClick()

        assertEquals(listOf(true), changes)
    }

    @Test
    fun main_tomorrowDiffers() {
        shoot("main_tomorrowDiffers") { Main(mainState(home(), work(tomorrowEmergency = true))) }

        compose.onNodeWithText("Графік на завтра ще не опубліковано").assertIsDisplayed()
        compose.onNodeWithText("Екстрені відключення: графік не діє").assertIsDisplayed()
    }

    @Test
    fun place_emergency() =
        shoot("place_emergency") {
            PlaceScreen(home(today = null, todayEmergency = true, tomorrowEmergency = true), onBack = {}, onEdit = {}, onShowPossible = {})
        }

    @Test
    fun main_fontScale150() =
        shoot("main_fontScale150", themes = listOf(false)) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f)) {
                Main(mainState(home(), work()))
            }
        }

    @Test
    fun main_firstRun() = shoot("main_firstRun") { Main(mainState()) }

    @Test
    fun place() = shoot("place") { PlaceScreen(home(), onBack = {}, onEdit = {}, onShowPossible = {}) }

    @Test
    fun region() = shoot("region") { RegionScreen(regions, onBack = {}, onRegion = {}) }

    @Test
    fun group() =
        shoot("group") {
            GroupScreen(flowState(newDraft.copy(groupId = "3.1")), onBack = {}, onGroup = {}, onNext = {})
        }

    @Test
    fun group_kyiv() =
        shoot("group_kyiv") {
            val kyiv = SourceList.BuiltIn.first { it.id == "dtek-kem" }
            GroupScreen(flowState(newDraft.copy(sourceId = kyiv.id), kyiv), onBack = {}, onGroup = {}, onNext = {})
        }

    @Test
    fun nextStaysInViewWhenThePreviewComesAfterTheScroll() {
        val kyiv = SourceList.BuiltIn.first { it.id == "dtek-kem" }
        val draft = newDraft.copy(sourceId = kyiv.id)
        var state by mutableStateOf(flowState(draft, kyiv))
        compose.setContent {
            OutagesTheme {
                GroupScreen(
                    state,
                    onBack = {},
                    onGroup = { state = flowState(draft.copy(groupId = it), kyiv).copy(groupPreview = null) },
                    onNext = {},
                )
            }
        }

        compose.onNodeWithText("5.1").performClick()
        compose.onNodeWithText("Далі").assertIsDisplayed()
        state = flowState(draft.copy(groupId = "5.1"), kyiv)

        compose.onNodeWithText("Група 5.1 сьогодні").assertIsDisplayed()
        compose.onNodeWithText("Далі").assertIsDisplayed()
    }

    @Test
    fun editor_new() = shoot("editor_new") { Editor(flowState(newDraft.copy(groupId = "3.1"))) }

    @Test
    fun editor_edit() = shoot("editor_edit") { Editor(flowState(newDraft.copy(placeId = 1, groupId = "3.1"))) }

    @Test
    @Config(qualifiers = "+h880dp")
    fun settings() = shoot("settings") { Settings(settingsState()) }

    @Test
    fun settings_permissionsMissing() =
        shoot("settings_permissionsMissing") {
            Settings(settingsState().copy(exactAlarmsAllowed = false, notificationsAllowed = false))
        }

    @Test
    fun settingsHaveNoLanguageWhereAndroidKeepsNone() {
        compose.setContent { OutagesTheme { Settings(settingsState().copy(language = null)) } }

        compose.onNodeWithText("Тема").assertExists()
        compose.onNodeWithText("Мова").assertDoesNotExist()
    }

    private fun home(
        today: List<TimeRange>? = HOME_TODAY,
        tomorrow: List<TimeRange>? = null,
        todayEmergency: Boolean = false,
        tomorrowEmergency: Boolean = false,
        noticeAt: LocalDateTime? = null,
        at: Instant = now,
    ) = card(PlaceDays(place(1, "Дім", "3.1"), today, tomorrow, null, todayEmergency, tomorrowEmergency, noticeAt), at)

    private fun work(
        today: List<TimeRange>? = WORK_TODAY,
        tomorrow: List<TimeRange>? = null,
        todayEmergency: Boolean = false,
        tomorrowEmergency: Boolean = false,
        noticeAt: LocalDateTime? = null,
        at: Instant = now,
    ) = card(PlaceDays(place(2, "Робота", "2.1"), today, tomorrow, null, todayEmergency, tomorrowEmergency, noticeAt), at)

    /**
     * Mykolaiv's [group] on 25 December 2026 at 10:15, with the hours that the operator published for it. With [tomorrow] there
     * are hours for the 26th too, in which possible outages touch the outages on both sides.
     */
    private fun mykolaiv(
        group: String,
        showPossible: Boolean = true,
        tomorrow: Boolean = false,
        noticeAt: LocalDateTime? = null,
    ): PlaceCard {
        val day = MykolaivDays.getValue(group)
        val at = Instant.parse("2026-12-25T08:15:00Z")
        val days =
            PlaceDays(
                place(1, if (group == "1.1") "Дім" else "Робота", group, MykolaivSource.INFO.id),
                today = day.first,
                tomorrow = listOf(TimeRange(480, 600), TimeRange(960, 1080)).takeIf { tomorrow },
                todayNoticeAt = noticeAt,
                todayPossible = day.second,
                tomorrowPossible =
                    listOf(
                        TimeRange(120, 360),
                        TimeRange(600, 720),
                        TimeRange(840, 960),
                        TimeRange(1200, 1440),
                    ).takeIf { tomorrow },
            )
        return cards.card(days, SourceSync(MykolaivSource.INFO.id, checkedAt = at - 3.minutes), at, SourceList.BuiltIn, showPossible)
    }

    /** Kherson's [group], of the second or the fifth queue, on 27 December 2026 at 12:30, with the [announced] outages. */
    private fun kherson(
        group: String,
        announced: List<TimeRange> = emptyList(),
    ): PlaceCard {
        val at = Instant.parse("2026-12-27T10:30:00Z")
        val table = listOf(TimeRange(180, 360), TimeRange(720, 900), TimeRange(1260, 1440))
        val days =
            PlaceDays(
                place(1, if (announced.isEmpty()) "Дім" else "Робота", group, "kherson"),
                today = announced,
                tomorrow = emptyList(),
                todayPossible = table - announced.toSet(),
                tomorrowPossible = table,
            )
        return cards.card(days, SourceSync("kherson", checkedAt = at - 3.minutes), at, listOf(KhersonSource.INFO))
    }

    private fun possibleState() =
        mainState(mykolaiv("1.1", tomorrow = true), mykolaiv("6.2", tomorrow = true))
            .copy(dateHeader = resources.dateHeader(LocalDate(2026, 12, 25)))

    private val noticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30)

    /** The main screen at [at], with emergency shutdowns announced at 09:32 for both places. */
    private fun noticeState(at: Instant = now) = mainState(home(noticeAt = noticeAt, at = at), work(noticeAt = noticeAt, at = at))

    /** A card as the app builds it at [at], from a source that was checked three minutes before. */
    private fun card(
        days: PlaceDays,
        at: Instant,
    ): PlaceCard = cards.card(days, SourceSync(loe.id, checkedAt = at - 3.minutes), at, SourceList.BuiltIn)

    private fun mainState(vararg places: PlaceCard) =
        MainUiState(
            dateHeader = resources.dateHeader(LocalDate(2026, 12, 16)),
            sourceLines = places.map { it.sourceLine }.distinct(),
            places = places.toList(),
            loaded = true,
            nowMinute = 845,
            nowLabel = "14:05",
        )

    private val regions = regionOptions(SourceList.BuiltIn)

    private val newDraft =
        PlaceDraft(
            placeId = null,
            name = "Дім",
            sourceId = loe.id,
            groupId = null,
            changeAlerts = true,
            headsUpMinutes = 30,
            powerBackAlerts = false,
            countdown = false,
        )

    /** The flow's state as the view model derives it from [draft] in [source], with today's hours stored for its group. */
    private fun flowState(
        draft: PlaceDraft,
        source: SourceInfo = loe,
    ) = PlaceFlowState(
        regions = regions,
        draft = draft,
        groups = source.groups,
        regionLine = "${source.region} · ${source.name}",
        groupPreview = draft.groupId?.let { cards.dayView(DayLabel.TODAY, HOME_TODAY, now) },
        groupLine = draft.groupId?.let { "$it · ${source.name}" }.orEmpty(),
        headsUpText = "${draft.headsUpMinutes} хв",
        canDecrease = true,
        canIncrease = true,
        canSave = draft.groupId != null,
        isNew = draft.placeId == null,
    )

    private fun settingsState() =
        SettingsUiState(
            quietHoursEnabled = true,
            quietStart = LocalTime(23, 0),
            quietEnd = LocalTime(7, 0),
            quietStartText = "23:00",
            quietEndText = "07:00",
            summaryEnabled = true,
            summaryTitle = "Ранкове зведення о 07:00",
            theme = ThemeMode.SYSTEM,
            language = AppLanguage.SYSTEM,
            exactAlarmsAllowed = true,
            notificationsAllowed = true,
            versionName = "0.1.0",
            repositoryUrl = "https://example.org/outages",
            privacyUrl = "https://example.org/privacy",
        )

    @Composable
    private fun Main(state: MainUiState) = MainScreen(state, onPlace = {}, onAddPlace = {}, onSettings = {})

    @Composable
    private fun Editor(state: PlaceFlowState) =
        PlaceEditorScreen(
            state,
            onBack = {},
            onDone = {},
            onName = {},
            onGroupClick = {},
            onChangeAlerts = {},
            onCountdown = {},
            onDecrease = {},
            onIncrease = {},
            onPowerBackAlerts = {},
            onDelete = {},
        )

    @Composable
    private fun Settings(state: SettingsUiState) =
        SettingsScreen(
            state,
            onBack = {},
            onQuietHours = {},
            onQuietStart = {},
            onQuietEnd = {},
            onSummary = {},
            onTheme = {},
            onLanguage = {},
            onNotificationCategories = {},
            onAllowExactAlarms = {},
            onAllowNotifications = {},
            onRepository = {},
            onPrivacy = {},
        )

    /**
     * Records or verifies `<name>_light.png` and `<name>_dark.png`, the whole screen in each theme;
     * [themes] lists the themes to shoot as "is it dark". Everything on the screen that can be tapped must have a
     * large enough touch target.
     */
    private fun shoot(
        name: String,
        themes: List<Boolean> = listOf(false, true),
        screen: @Composable () -> Unit,
    ) {
        var dark by mutableStateOf(themes.first())
        compose.setContent { OutagesTheme(dark = dark) { screen() } }
        for (theme in themes) {
            dark = theme
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("src/test/screenshots/${name}_${if (theme) "dark" else "light"}.png")
        }
        compose.assertTouchTargetsAreLargeEnough()
    }

    private companion object {
        /** The outages and the possible outages of Mykolaiv's groups on 25 December 2026. */
        val MykolaivDays =
            mapOf(
                "1.1" to
                    (
                        listOf(TimeRange(960, 1080)) to
                            listOf(TimeRange(120, 360), TimeRange(480, 720), TimeRange(840, 960), TimeRange(1200, 1440))
                    ),
                "6.2" to
                    (
                        listOf(TimeRange(1080, 1200)) to
                            listOf(TimeRange(0, 240), TimeRange(360, 600), TimeRange(720, 960), TimeRange(1200, 1320))
                    ),
            )
    }
}
