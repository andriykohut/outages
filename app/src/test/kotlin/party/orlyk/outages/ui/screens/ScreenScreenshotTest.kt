package party.orlyk.outages.ui.screens

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import party.orlyk.outages.R
import party.orlyk.outages.core.api.HistoryDay
import party.orlyk.outages.core.api.HistoryResponse
import party.orlyk.outages.core.model.ScheduleVersion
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
import party.orlyk.outages.ui.state.HistoryUiState
import party.orlyk.outages.ui.state.HistoryViewFactory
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
            PlaceScreen(home(tomorrow = HOME_TOMORROW, noticeAt = noticeAt), onBack = {}, onEdit = {}, onShowPossible = {}, onHistory = {})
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
            PlaceScreen(mykolaiv("1.1", showPossible = false), onBack = {}, onEdit = {}, onShowPossible = {}, onHistory = {})
        }

    @Test
    fun place_possible() =
        shoot("place_possible") {
            PlaceScreen(mykolaiv("1.1", tomorrow = true), onBack = {}, onEdit = {}, onShowPossible = {}, onHistory = {})
        }

    @Test
    fun place_possible_notice() =
        shoot("place_possible_notice") {
            PlaceScreen(
                mykolaiv("1.1", noticeAt = LocalDateTime(2026, 12, 25, 9, 32, 30)),
                onBack = {},
                onEdit = {},
                onShowPossible = {},
                onHistory = {},
            )
        }

    @Test
    fun place_possible_font150() =
        shoot("place_possible_font150", themes = listOf(false)) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f)) {
                PlaceScreen(mykolaiv("1.1"), onBack = {}, onEdit = {}, onShowPossible = {}, onHistory = {})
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
            PlaceScreen(kherson("2.3"), onBack = {}, onEdit = {}, onShowPossible = {}, onHistory = {})
        }

    @Test
    fun place_kherson_announced() =
        shoot("place_kherson_announced") {
            PlaceScreen(kherson("5.1", listOf(TimeRange(720, 900))), onBack = {}, onEdit = {}, onShowPossible = {}, onHistory = {})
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
                    onHistory = {},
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
            PlaceScreen(home(today = null, todayEmergency = true, tomorrowEmergency = true), onBack = {
            }, onEdit = {}, onShowPossible = {}, onHistory = {})
        }

    @Test
    fun main_fontScale150() =
        shoot("main_fontScale150", themes = listOf(false)) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f)) {
                Main(mainState(home(), work()))
            }
        }

    @Test
    fun main_dragged() =
        shoot(
            "main_dragged",
            before = {
                compose.onNode(hasText("Робота") and hasClickAction()).performTouchInput {
                    down(Offset(width - 22.dp.toPx(), 46.dp.toPx()))
                    moveBy(Offset(0f, -60.dp.toPx()))
                }
            },
        ) { Main(mainState(home(), work())) }

    @Test
    fun main_firstRun() = shoot("main_firstRun") { Main(mainState()) }

    @Test
    fun place() = shoot("place") { PlaceScreen(home(), onBack = {}, onEdit = {}, onShowPossible = {}, onHistory = {}) }

    @Test
    fun history_changes() =
        shoot("history_changes") {
            val moved = listOf(TimeRange(360, 570), TimeRange(1020, 1230))
            History(
                history(
                    LocalDate(2026, 12, 16),
                    versions =
                        listOf(
                            homeVersion(LocalDateTime(2026, 12, 15, 21, 32), HOME_TODAY.take(1)),
                            homeVersion(LocalDateTime(2026, 12, 16, 5, 40), HOME_TODAY),
                            homeVersion(LocalDateTime(2026, 12, 16, 14, 20), moved),
                        ),
                ),
            )
        }

    @Test
    fun history_changes_emergency() =
        shoot("history_changes_emergency") {
            val noticeAt = LocalDateTime(2026, 12, 16, 7, 10)
            History(
                history(
                    LocalDate(2026, 12, 16),
                    versions =
                        listOf(
                            homeVersion(LocalDateTime(2026, 12, 15, 21, 32), HOME_TODAY),
                            homeVersion(noticeAt, HOME_TODAY).copy(emergencyNoticeAt = noticeAt),
                            homeVersion(LocalDateTime(2026, 12, 16, 9, 5), ranges = null).copy(emergency = setOf("3.1")),
                            homeVersion(LocalDateTime(2026, 12, 16, 12, 0), ranges = null),
                            homeVersion(LocalDateTime(2026, 12, 16, 13, 45), HOME_TODAY.drop(1)),
                            homeVersion(LocalDateTime(2026, 12, 16, 14, 0), ranges = null).copy(emergency = setOf("3.1")),
                        ),
                ),
            )
        }

    @Test
    fun history_stats() = shootStats("history_stats", mockupsDays())

    @Test
    fun history_stats_font150() =
        shootStats("history_stats_font150", mockupsDays(), placeLabel = "Батьківська квартира · 3.1", fontScale = 1.5f)

    @Test
    fun history_stats_kyiv() =
        shootStats(
            "history_stats_kyiv",
            history(
                LocalDate(2026, 12, 29),
                (24..29).map { day ->
                    HistoryDay(LocalDate(2026, 12, day), listOf(TimeRange(0, 1050)).takeIf { day == 27 }, emergency = true)
                },
            ),
        )

    @Test
    fun history_stats_onlyEmergency() =
        shootStats(
            "history_stats_onlyEmergency",
            history(LocalDate(2026, 12, 29), (24..29).map { HistoryDay(LocalDate(2026, 12, it), ranges = null, emergency = true) }),
        )

    /**
     * A year like Lviv's: long outages in January, few in spring, two days under emergency and one that was not read. The
     * screen is tall enough to show all twelve months.
     */
    @Test
    @Config(qualifiers = "uk-w360dp-h960dp-xhdpi")
    fun history_stats_year() {
        val today = LocalDate(2026, 11, 29)
        val days =
            daysUntil(today, from = LocalDate(2025, 12, 1))
                .filter { it != LocalDate(2026, 11, 12) }
                .map { date ->
                    val minutes = listOf(245, 300, 15, 0, 0, 30, 60, 0, 0, 45, 150, 90)[date.month.ordinal]
                    val emergency = date in LocalDate(2026, 11, 9)..LocalDate(2026, 11, 10)
                    HistoryDay(date, if (minutes == 0) emptyList() else listOf(TimeRange(0, minutes)), emergency)
                        .let { if (emergency) it.copy(ranges = null) else it }
                }
        shootStats("history_stats_year", history(today, days), themes = listOf(false))
    }

    @Test
    @Config(qualifiers = "en-w360dp-h780dp-xhdpi")
    fun history_stats_firstMonth() {
        val today = LocalDate(2027, 1, 10)
        val days = daysUntil(today, from = LocalDate(2026, 12, 24)).map { HistoryDay(it, HOME_TODAY) }
        shootStats("history_stats_firstMonth", history(today, days), themes = listOf(false))
    }

    @Test
    fun history_failed() = shoot("history_failed") { HistoryScreen("Дім · 3.1", HistoryUiState.Failed, onBack = {}, onRetry = {}) }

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
                if (group == "1.1") place(1, "Дім", group, MykolaivSource.INFO.id) else place(2, "Робота", group, MykolaivSource.INFO.id),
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
                if (announced.isEmpty()) place(1, "Дім", group, "kherson") else place(2, "Робота", group, "kherson"),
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

    private fun history(
        today: LocalDate,
        days: List<HistoryDay> = emptyList(),
        versions: List<ScheduleVersion> = emptyList(),
    ) = HistoryResponse(loe.id, "3.1", today, days, versions)

    private fun homeVersion(
        publishedAt: LocalDateTime,
        ranges: List<TimeRange>?,
    ) = ScheduleVersion(loe.id, LocalDate(2026, 12, 16), publishedAt, ranges?.let { mapOf("3.1" to it) }.orEmpty())

    /** The hours of the mockup's days, weeks and months. */
    private fun mockupsDays(): HistoryResponse {
        val today = LocalDate(2026, 12, 16)
        val november = mapOf(19 to 570, 26 to 660).mapKeys { LocalDate(2026, 11, it.key) }
        val december = mapOf(1 to 240, 3 to 660, 10 to 180, 14 to 420, 15 to 90, 16 to 420).mapKeys { LocalDate(2026, 12, it.key) }
        val minutes = november + december
        val days =
            daysUntil(today, from = LocalDate(2026, 11, 1)).map { date ->
                HistoryDay(date, listOfNotNull(minutes[date]?.let { TimeRange(0, it) }))
            }
        return history(today, days)
    }

    private fun daysUntil(
        today: LocalDate,
        from: LocalDate,
    ): List<LocalDate> = generateSequence(from) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= today }.toList()

    private fun shootStats(
        name: String,
        history: HistoryResponse,
        placeLabel: String = "Дім · 3.1",
        fontScale: Float = 1f,
        themes: List<Boolean> = if (fontScale == 1f) listOf(false, true) else listOf(false),
    ) = shoot(name, themes, before = { compose.onNodeWithText(resources.getString(R.string.history_tab_stats)).performClick() }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { History(history, placeLabel) }
    }

    @Composable
    private fun History(
        history: HistoryResponse,
        placeLabel: String = "Дім · 3.1",
    ) = HistoryScreen(
        placeLabel,
        HistoryUiState.Loaded(HistoryViewFactory(resources).view(history, loe, history.today)),
        onBack = {},
        onRetry = {},
    )

    @Composable
    private fun Main(state: MainUiState) = MainScreen(state, onPlace = {}, onReorder = {}, onAddPlace = {}, onSettings = {})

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
     * [themes] lists the themes to shoot as "is it dark", and [before] acts on the screen first. Everything on the screen that can be tapped must have a
     * large enough touch target.
     */
    private fun shoot(
        name: String,
        themes: List<Boolean> = listOf(false, true),
        before: () -> Unit = {},
        screen: @Composable () -> Unit,
    ) {
        var dark by mutableStateOf(themes.first())
        compose.setContent { OutagesTheme(dark = dark) { screen() } }
        before()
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
