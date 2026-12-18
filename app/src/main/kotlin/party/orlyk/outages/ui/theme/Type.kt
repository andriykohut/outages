package party.orlyk.outages.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import party.orlyk.outages.R

/**
 * The text styles of direction A, all in Geologica. A style carries no colour: the component that
 * draws the text picks [OutagesColors.ink], [OutagesColors.ink2] or [OutagesColors.keyInk].
 *
 * @property date the day at the top of the main screen.
 * @property state a place's power state, the largest text on screen.
 * @property until the time under the state, and other emphasised times; tabular figures.
 * @property title an app bar's title.
 * @property heading a screen's heading or question.
 * @property body running text.
 * @property bodyStrong a row's title.
 * @property label a section label above a card.
 * @property caption a description under a title, a field's label and other small print.
 * @property tick the day bar's hour labels; tabular figures.
 */
@Immutable
data class OutagesType(
    val date: TextStyle,
    val state: TextStyle,
    val until: TextStyle,
    val title: TextStyle,
    val heading: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val label: TextStyle,
    val caption: TextStyle,
    val tick: TextStyle,
)

/** The same style with tabular figures, so times and numbers keep their width as they change. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/** Geologica's weight axis starts at 100, so each weight in use names its `wght` value. */
private fun geologica(weight: Int): Font =
    Font(
        R.font.geologica,
        FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
    )

private val Geologica = FontFamily(geologica(400), geologica(500), geologica(600), geologica(700))

private fun style(
    size: TextUnit,
    weight: Int,
    lineHeight: TextUnit,
    letterSpacing: TextUnit = 0.em,
): TextStyle =
    TextStyle(
        fontFamily = Geologica,
        fontSize = size,
        fontWeight = FontWeight(weight),
        lineHeight = lineHeight,
        letterSpacing = letterSpacing,
        // Extra line height is split evenly above and below the text, as the mockups' CSS does.
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )

internal val Type =
    OutagesType(
        date = style(25.sp, 600, lineHeight = 1.15.em, letterSpacing = (-0.015).em),
        state = style(34.sp, 600, lineHeight = 1.1.em, letterSpacing = (-0.02).em),
        until = style(15.sp, 500, lineHeight = 1.35.em).tabular(),
        title = style(20.sp, 600, lineHeight = 1.35.em, letterSpacing = (-0.01).em),
        heading = style(23.sp, 600, lineHeight = 1.2.em, letterSpacing = (-0.015).em),
        body = style(14.sp, 400, lineHeight = 1.35.em),
        bodyStrong = style(14.5.sp, 500, lineHeight = 1.3.em),
        label = style(12.sp, 600, lineHeight = 1.35.em, letterSpacing = 0.02.em),
        caption = style(11.5.sp, 400, lineHeight = 1.4.em),
        tick = style(11.sp, 400, lineHeight = 1.em).tabular(),
    )
