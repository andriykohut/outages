package party.orlyk.outages.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import party.orlyk.outages.R
import party.orlyk.outages.ui.components.AppBar
import party.orlyk.outages.ui.components.FocusRingIndication
import party.orlyk.outages.ui.state.RegionOption
import party.orlyk.outages.ui.theme.Glyph
import party.orlyk.outages.ui.theme.OutagesIcons
import party.orlyk.outages.ui.theme.OutagesTheme
import party.orlyk.outages.ui.theme.Relief
import party.orlyk.outages.ui.theme.relief
import party.orlyk.outages.ui.theme.tabular

private val OptionShape = RoundedCornerShape(24.dp)
private val OptionFocus = FocusRingIndication(OptionShape)

/** Step 1 of adding a place: the regions whose schedules the app can show, each a raised key. */
@Composable
fun RegionScreen(
    regions: List<RegionOption>,
    onBack: () -> Unit,
    onRegion: (String) -> Unit,
) {
    ScreenFrame(bar = { AppBar(stringResource(R.string.new_place_title), onBack) { StepCounter(step = 1) } }) {
        ScreenHeading(stringResource(R.string.region_heading))
        for (region in regions) {
            Option(region, onClick = { onRegion(region.sourceId) })
        }
    }
}

@Composable
private fun Option(
    region: RegionOption,
    onClick: () -> Unit,
) {
    val colors = OutagesTheme.colors
    val type = OutagesTheme.type
    val interactions = remember { MutableInteractionSource() }
    val held by interactions.collectIsPressedAsState()
    Row(
        Modifier
            .padding(top = 16.dp)
            .fillMaxWidth()
            .relief(if (held) Relief.RaisedS else Relief.RaisedL, OptionShape)
            .clickable(interactions, indication = OptionFocus, role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, top = 14.dp, end = 18.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(region.region, style = type.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = { colors.ink })
            BasicText(
                region.sourceName,
                Modifier.padding(top = 2.dp),
                style = type.caption.copy(fontSize = 12.5.sp),
                color = { colors.ink2 },
            )
        }
        Glyph(OutagesIcons.Chevron, colors.ink2)
    }
}

/** «Крок 1 з 2» at the far end of the app bar of the two steps that add a place. */
@Composable
internal fun RowScope.StepCounter(step: Int) {
    val ink2 = OutagesTheme.colors.ink2
    Spacer(Modifier.weight(1f))
    BasicText(
        stringResource(R.string.step_of, step, 2),
        Modifier.padding(end = 6.dp),
        style =
            OutagesTheme.type.caption
                .copy(fontSize = 12.sp)
                .tabular(),
        color = { ink2 },
    )
}
