package party.orlyk.outages.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.datetime.LocalTime
import party.orlyk.outages.R
import party.orlyk.outages.data.AppLanguage
import party.orlyk.outages.data.ThemeMode
import party.orlyk.outages.ui.components.AppBar
import party.orlyk.outages.ui.components.FocusRingIndication
import party.orlyk.outages.ui.components.InsetRow
import party.orlyk.outages.ui.components.LineCard
import party.orlyk.outages.ui.components.SegmentedTabs
import party.orlyk.outages.ui.components.SwitchLine
import party.orlyk.outages.ui.components.TimeChip
import party.orlyk.outages.ui.components.TimePickerDialog
import party.orlyk.outages.ui.state.SettingsUiState
import party.orlyk.outages.ui.theme.Glyph
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme

/** Which end of the quiet hours the time picker is open for. */
private enum class QuietEnd { START, END }

private val LinkFocus = FocusRingIndication(RoundedCornerShape(12.dp))

/**
 * The settings: quiet hours, the morning summary, the theme, the language, and what the app is. A permission the alerts
 * need and the system has not given stands first, as a row that asks for it; the rows are absent while both are given.
 * The language is absent where the app can only follow the phone.
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onBack: () -> Unit,
    onQuietHours: (Boolean) -> Unit,
    onQuietStart: (LocalTime) -> Unit,
    onQuietEnd: (LocalTime) -> Unit,
    onSummary: (Boolean) -> Unit,
    onTheme: (ThemeMode) -> Unit,
    onLanguage: (AppLanguage) -> Unit,
    onNotificationCategories: () -> Unit,
    onAllowExactAlarms: () -> Unit,
    onAllowNotifications: () -> Unit,
    onRepository: () -> Unit,
    onPrivacy: () -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf<QuietEnd?>(null) }
    ScreenFrame(bar = { AppBar(stringResource(R.string.settings_title), onBack) }) {
        if (!state.notificationsAllowed) {
            InsetRow(
                stringResource(R.string.notifications_off_title),
                stringResource(R.string.notifications_off_description),
                onAllowNotifications,
                Modifier.padding(top = 16.dp).fillMaxWidth(),
                external = true,
            )
        }
        if (!state.exactAlarmsAllowed) {
            InsetRow(
                stringResource(R.string.exact_alarms_title),
                stringResource(R.string.exact_alarms_description),
                onAllowExactAlarms,
                Modifier.padding(top = 16.dp).fillMaxWidth(),
                external = true,
            )
        }
        LineCard(Modifier.padding(top = 16.dp).fillMaxWidth()) {
            SwitchLine(
                stringResource(R.string.quiet_hours_title),
                state.quietHoursEnabled,
                onQuietHours,
                description = stringResource(R.string.quiet_hours_description),
            )
            QuietTimes(state, onPick = { picking = it })
        }
        LineCard(Modifier.padding(top = 16.dp).fillMaxWidth()) {
            SwitchLine(state.summaryTitle, state.summaryEnabled, onSummary, description = stringResource(R.string.summary_description))
        }
        SectionLabel(stringResource(R.string.theme_label))
        SegmentedTabs(
            listOf(stringResource(R.string.theme_system), stringResource(R.string.theme_light), stringResource(R.string.theme_dark)),
            selected = state.theme.ordinal,
            onSelect = { onTheme(ThemeMode.entries[it]) },
            Modifier.padding(top = 10.dp).fillMaxWidth(),
        )
        Note(stringResource(R.string.theme_note))
        if (state.language != null) {
            SectionLabel(stringResource(R.string.language_label))
            SegmentedTabs(
                listOf(
                    stringResource(R.string.language_system),
                    stringResource(R.string.language_ukrainian),
                    stringResource(R.string.language_english),
                ),
                selected = state.language.ordinal,
                onSelect = { onLanguage(AppLanguage.entries[it]) },
                Modifier.padding(top = 10.dp).fillMaxWidth(),
            )
        }
        InsetRow(
            stringResource(R.string.notification_categories_title),
            stringResource(R.string.notification_categories_description),
            onNotificationCategories,
            Modifier.padding(top = 14.dp).fillMaxWidth(),
            external = true,
        )
        SectionLabel(stringResource(R.string.about_label))
        About(state, onRepository, onPrivacy)
    }
    when (picking) {
        QuietEnd.START -> {
            TimePickerDialog(
                state.quietStart,
                stringResource(R.string.quiet_start_title),
                onConfirm = {
                    picking = null
                    onQuietStart(it)
                },
                onDismiss = { picking = null },
            )
        }

        QuietEnd.END -> {
            TimePickerDialog(
                state.quietEnd,
                stringResource(R.string.quiet_end_title),
                onConfirm = {
                    picking = null
                    onQuietEnd(it)
                },
                onDismiss = { picking = null },
            )
        }

        null -> {}
    }
}

/** «з 23:00 до 07:00»: a row of the quiet hours' card, 50 dp tall with its padding, lower than a full line. */
@Composable
private fun QuietTimes(
    state: SettingsUiState,
    onPick: (QuietEnd) -> Unit,
) {
    val ink2 = OutagesTheme.colors.ink2
    val body = OutagesTheme.type.body
    val from = stringResource(R.string.quiet_from)
    val to = stringResource(R.string.quiet_to)
    Row(
        Modifier.heightIn(min = 50.dp).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(from, Modifier.clearAndSetSemantics {}, style = body, color = { ink2 })
        TimeChip(
            state.quietStartText,
            onClick = { onPick(QuietEnd.START) },
            contentDescription = "$from ${state.quietStartText}",
        )
        BasicText(to, Modifier.clearAndSetSemantics {}, style = body, color = { ink2 })
        TimeChip(
            state.quietEndText,
            onClick = { onPick(QuietEnd.END) },
            contentDescription = "$to ${state.quietEndText}",
        )
    }
}

@Composable
private fun About(
    state: SettingsUiState,
    onRepository: () -> Unit,
    onPrivacy: () -> Unit,
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    val small = type.caption.copy(fontSize = 12.5.sp)
    Column(Modifier.padding(start = TextInset, top = 14.dp, end = TextInset)) {
        for (fact in listOf(R.string.fact_official, R.string.fact_open_source, R.string.fact_private)) {
            Row(
                Modifier.padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(OutagesIcons.Tick, colors.ink, Modifier.size(16.dp))
                BasicText(stringResource(fact), style = type.body.copy(fontSize = 13.5.sp), color = { colors.ink })
            }
        }
        BasicText(
            stringResource(R.string.not_affiliated),
            Modifier.padding(top = 8.dp),
            style = small.copy(lineHeight = 1.45.em),
            color = { colors.ink2 },
        )
        FlowRow(
            Modifier.padding(top = 8.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ExternalLink(stringResource(R.string.repository_link), onRepository)
            ExternalLink(stringResource(R.string.privacy_link), onPrivacy)
            BasicText(stringResource(R.string.version, state.versionName), style = small, color = { colors.ink2 })
        }
    }
}

/** An underlined link that leaves the app. */
@Composable
private fun ExternalLink(
    text: String,
    onClick: () -> Unit,
) {
    val ink = OutagesTheme.colors.ink
    Row(
        // The padding is part of the link, which makes it tall enough to tap.
        Modifier
            .clickable(interactionSource = null, indication = LinkFocus, role = Role.Button, onClick = onClick)
            .padding(top = 14.dp, end = 12.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text,
            style =
                OutagesTheme.type.caption.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    textDecoration = TextDecoration.Underline,
                ),
            color = { ink },
        )
        Glyph(OutagesIcons.External, ink, Modifier.size(13.dp))
    }
}
