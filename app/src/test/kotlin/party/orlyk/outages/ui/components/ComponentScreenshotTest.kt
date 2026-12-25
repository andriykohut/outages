package party.orlyk.outages.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.datetime.LocalTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.ui.nav.ExactAlarmsDialog
import party.orlyk.outages.ui.theme.Glyph
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme

/**
 * The goldens of the component set, each in the light and the dark theme. They are the visual
 * contract with `docs/design/`: in Ukrainian as the mockups are, at 2 px per dp. The screen is
 * 380 dp wide so that content as wide as a 360 dp phone shows it, [CONTENT], keeps the surface
 * its shadows fall on.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "uk-w380dp-h780dp-xhdpi")
class ComponentScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun dayBar_home() =
        shoot("dayBar_home", width = BAR) {
            DayBar(HOME_TODAY, nowMinute = 845, contentDescription = null, nowLabel = "14:05")
        }

    @Test
    fun dayBar_needleInCapsule() =
        shoot("dayBar_needleInCapsule", width = BAR) {
            DayBar(HOME_TODAY, nowMinute = 1100, contentDescription = null, nowLabel = "18:20")
        }

    @Test
    fun dayBar_toMidnight() =
        shoot("dayBar_toMidnight", width = BAR) {
            DayBar(listOf(TimeRange(1290, 1440)), nowMinute = 1425, contentDescription = null, nowLabel = "23:45")
        }

    @Test
    fun dayBar_empty() =
        shoot("dayBar_empty", width = BAR) {
            DayBar(emptyList(), nowMinute = 10, contentDescription = null, nowLabel = "00:10")
        }

    @Test
    fun dayBar_slim() =
        shoot("dayBar_slim", width = BAR) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DayBar(HOME_TODAY, nowMinute = 845, contentDescription = null, slim = true)
                DayBar(listOf(TimeRange(360, 570), TimeRange(1020, 1230)), nowMinute = null, contentDescription = null, slim = true)
            }
        }

    /** Half an hour, slots that touch an outage on each side, one that ends at midnight, and the needle in a slot. */
    @Test
    fun dayBar_possible() =
        shoot("dayBar_possible", width = BAR) {
            val ranges = listOf(TimeRange(600, 720), TimeRange(960, 1080))
            val possible = listOf(TimeRange(180, 210), TimeRange(480, 600), TimeRange(720, 780), TimeRange(1290, 1440))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DayBar(ranges, nowMinute = 520, contentDescription = null, nowLabel = "08:40", possible = possible)
                DayBar(ranges, nowMinute = null, contentDescription = null, slim = true, possible = possible)
            }
        }

    @Test
    fun placeCardSurface() =
        shoot("placeCardSurface", width = CONTENT) {
            PlaceCardSurface(onClick = {}, Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words("Дім")
                    GroupPill("група 3.1")
                }
                Row(
                    Modifier.padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PilotLamp(lit = true)
                    val ink = OutagesTheme.colors.ink
                    BasicText("Світло є", style = OutagesTheme.type.state, color = { ink })
                }
            }
        }

    @Test
    fun primaryKey() =
        shoot("primaryKey", width = CONTENT) {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                PrimaryKey("Додати місце", onClick = {}, Modifier.fillMaxWidth(), icon = OutagesIcons.Add)
                PrimaryKey("Далі", onClick = {}, Modifier.fillMaxWidth())
                PrimaryKey("Далі", onClick = {}, Modifier.fillMaxWidth(), enabled = false)
            }
        }

    @Test
    fun keyButton() =
        shoot("keyButton", width = CONTENT) {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                KeyButton("Повідомити про відсутність світла", onClick = {}, Modifier.fillMaxWidth(), icon = OutagesIcons.External)
                KeyButton("Скасувати", onClick = {})
            }
        }

    @Test
    fun pillButton() = shoot("pillButton") { PillButton("Готово", onClick = {}) }

    @Test
    fun pillButton_disabled() = shoot("pillButton_disabled") { PillButton("Готово", onClick = {}, enabled = false) }

    @Test
    fun roundIconButton() =
        shoot("roundIconButton") {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                RoundIconButton(OutagesIcons.Back, "Назад", onClick = {})
                RoundIconButton(OutagesIcons.Settings, "Налаштування", onClick = {})
                RoundIconButton(OutagesIcons.Add, "Додати місце", onClick = {})
                RoundIconButton(OutagesIcons.Edit, "Редагувати", onClick = {})
            }
        }

    @Test
    fun groupKeys() =
        shoot("groupKeys", width = CONTENT) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for (row in listOf("1.1", "1.2", "2.1", "2.2", "3.1", "3.2", "4.1", "4.2", "5.1", "5.2", "6.1", "6.2").chunked(4)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        for (group in row) {
                            GroupKey(group, selected = group == "3.1", onClick = {}, Modifier.weight(1f))
                        }
                    }
                }
            }
        }

    @Test
    fun toggleSwitch_on() = shoot("toggleSwitch_on") { ToggleSwitch(checked = true, onCheckedChange = {}) }

    @Test
    fun toggleSwitch_off() = shoot("toggleSwitch_off") { ToggleSwitch(checked = false, onCheckedChange = {}) }

    @Test
    fun stepper() =
        shoot("stepper") {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Stepper("30 хв", onDecrease = {}, onIncrease = {}, canDecrease = true, canIncrease = true, "менше", "більше")
                Stepper("5 хв", onDecrease = {}, onIncrease = {}, canDecrease = false, canIncrease = true, "менше", "більше")
            }
        }

    @Test
    fun segmentedTabs() =
        shoot("segmentedTabs", width = CONTENT) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                SegmentedTabs(listOf("Зміни графіка", "Статистика"), selected = 0, onSelect = {}, Modifier.fillMaxWidth())
                SegmentedTabs(listOf("Як у системі", "Світла", "Темна"), selected = 1, onSelect = {}, Modifier.fillMaxWidth())
            }
        }

    @Test
    fun insetField() =
        shoot("insetField", width = CONTENT) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                InsetField("Назва", "Дім", onValueChange = {}, Modifier.fillMaxWidth())
                InsetField("Назва", "", onValueChange = {}, Modifier.fillMaxWidth(), placeholder = "Наприклад, Дім")
            }
        }

    @Test
    fun lineCard() =
        shoot("lineCard", width = CONTENT) {
            LineCard(Modifier.fillMaxWidth()) {
                SwitchLine(
                    "Сповіщати про зміни графіка",
                    checked = true,
                    onCheckedChange = {},
                    description = "Лише коли змінюється ваш час",
                )
                Line(
                    "3.1 · Львівобленерго",
                    label = "Група",
                    onClick = {},
                    trailing = { Glyph(OutagesIcons.Chevron, OutagesTheme.colors.ink2) },
                )
            }
        }

    @Test
    fun insetRow() =
        shoot("insetRow", width = CONTENT) {
            InsetRow("Чому немає світла?", "На вул. Стрийській зараз відключень немає", onClick = {}, Modifier.fillMaxWidth())
        }

    @Test
    fun groupPill() = shoot("groupPill") { GroupPill("група 3.1") }

    @Test
    fun timeChip() =
        shoot("timeChip") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Words("з")
                TimeChip("23:00", onClick = {})
                Words("до")
                TimeChip("07:00", onClick = {})
            }
        }

    @Test
    fun pilotLamp_lit() = shoot("pilotLamp_lit") { PilotLamp(lit = true) }

    @Test
    fun pilotLamp_unlit() = shoot("pilotLamp_unlit") { PilotLamp(lit = false) }

    @Test
    fun appBar() =
        shoot("appBar", width = CONTENT) {
            Column {
                AppBar("Місце", onBack = {}) {
                    Spacer(Modifier.weight(1f))
                    PillButton("Готово", onClick = {})
                }
                AppBar("Дім", onBack = {}) {
                    GroupPill("група 3.1")
                    Spacer(Modifier.weight(1f))
                    RoundIconButton(OutagesIcons.Edit, "Редагувати", onClick = {})
                }
                AppBar("Налаштування", onBack = null)
            }
        }

    @Test
    fun timePickerDialog() =
        shootDialog("timePickerDialog") {
            TimePickerDialog(LocalTime(23, 0), "Початок тихих годин", onConfirm = {}, onDismiss = {})
        }

    @Test
    fun confirmDialog() =
        shootDialog("confirmDialog") {
            ConfirmDialog(
                title = "Видалити місце «Дім»?",
                text = "Його графік, сповіщення та віджети зникнуть.",
                confirm = "Видалити",
                dismiss = "Скасувати",
                onConfirm = {},
                onDismiss = {},
            )
        }

    @Test
    fun exactAlarmsDialog() = shootDialog("exactAlarmsDialog") { ExactAlarmsDialog(onAllow = {}, onDismiss = {}) }

    /**
     * Records or verifies `<name>_light.png` and `<name>_dark.png`: [content] on the theme's surface,
     * with room around it for its shadows. [width] fixes the width of [content]; without it the
     * content keeps its own.
     */
    private fun shoot(
        name: String,
        width: Dp? = null,
        content: @Composable () -> Unit,
    ) {
        var dark by mutableStateOf(false)
        compose.setContent {
            OutagesTheme(dark = dark) {
                Box(Modifier.background(OutagesTheme.colors.bg).padding(24.dp)) {
                    Box(if (width != null) Modifier.width(width) else Modifier) { content() }
                }
            }
        }
        compose.onRoot().captureRoboImage(golden(name, "light"))
        dark = true
        compose.onRoot().captureRoboImage(golden(name, "dark"))
    }

    /** As [shoot], for a dialog: the whole screen, with the dialog over the theme's dimmed surface. */
    private fun shootDialog(
        name: String,
        dialog: @Composable () -> Unit,
    ) {
        var dark by mutableStateOf(false)
        compose.setContent {
            OutagesTheme(dark = dark) {
                Box(Modifier.background(OutagesTheme.colors.bg).fillMaxSize().padding(24.dp)) { Words("Дім") }
                dialog()
            }
        }
        compose.onNode(isDialog()).captureRoboImage(golden(name, "light"))
        dark = true
        compose.waitForIdle()
        compose.onNode(isDialog()).captureRoboImage(golden(name, "dark"))
    }

    private fun golden(
        name: String,
        theme: String,
    ) = "src/test/screenshots/${name}_$theme.png"

    @Composable
    private fun Words(text: String) {
        val ink = OutagesTheme.colors.ink
        BasicText(text, style = OutagesTheme.type.until, color = { ink })
    }

    private companion object {
        /** The width of a screen's content on a phone 360 dp wide: the screen less its 14 dp gutters. */
        val CONTENT = 332.dp

        /** The width of a day bar in a place card: [CONTENT] less the card's 16 dp padding. */
        val BAR = 300.dp
    }
}
