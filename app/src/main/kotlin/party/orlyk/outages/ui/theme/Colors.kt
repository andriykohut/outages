package party.orlyk.outages.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The fixed palette of direction A «Вимикач». Every surface is [bg]; depth comes only from the
 * paired shadows [lo] and [hi], so the palette never follows the wallpaper.
 *
 * @property bg the one surface colour: screens, cards, keys and wells.
 * @property hi the lit side of a relief, cast towards the top left.
 * @property lo the shaded side of a relief, cast towards the bottom right.
 * @property ink primary text and glyphs.
 * @property ink2 secondary text and glyphs.
 * @property lamp the pilot lamp: "power on" and "switched on", never "selected".
 * @property needle the "now" needle of the day bar.
 * @property groove the engraved line between rows of a card, with [grooveLip] directly below it.
 * @property hair the day bar's engraved hairline, with [hairLip] directly below it.
 * @property tick the day bar's hour ticks; the six-hour ticks use [ink].
 * @property capTop the top of an outage capsule's well, which runs down to [capBottom].
 * @property capRim the lit ring that outlines an outage capsule on graphite. It is transparent on
 *   porcelain, where the well is dark enough against the surface and its edge is engraved instead.
 * @property slot the outline of the hollow slot that marks hours in which an outage is only possible: [ink2] on
 *   porcelain, and on graphite [capRim], which [ink2] would outshine.
 * @property keyTop the top of the opposite-tone primary key, which runs down to [keyBottom] and
 *   carries [keyInk].
 * @property note the surface of a system notification, which Android draws flat.
 * @property noteOn a notification bar's segment with power, the same in both themes. Android darkens
 *   it to a mid grey on a light card, where it has less than 3:1 of contrast.
 * @property noteOff a notification bar's segment without power, the same in both themes and the
 *   darker of the two on either card. Android lightens it to a mid grey on a dark card.
 */
@Immutable
data class OutagesColors(
    val bg: Color,
    val hi: Color,
    val lo: Color,
    val ink: Color,
    val ink2: Color,
    val lamp: Color,
    val needle: Color,
    val groove: Color,
    val grooveLip: Color,
    val hair: Color,
    val hairLip: Color,
    val tick: Color,
    val capTop: Color,
    val capBottom: Color,
    val capRim: Color,
    val slot: Color,
    val keyTop: Color,
    val keyBottom: Color,
    val keyInk: Color,
    val note: Color,
    val noteOn: Color,
    val noteOff: Color,
)

/** Porcelain: the light theme. */
val LightColors =
    OutagesColors(
        bg = Color(0xFFE4E8EF),
        hi = Color(0xFFFFFFFF),
        lo = Color(0xFFB3BDCC),
        ink = Color(0xFF1B2430),
        ink2 = Color(0xFF465160),
        lamp = Color(0xFFF6B436),
        needle = Color(0xFFC2620A),
        groove = Color(0xFFC6CEDA),
        grooveLip = Color(0xD9FFFFFF),
        hair = Color(0xFF9DA8B8),
        hairLip = Color(0xFFFFFFFF),
        tick = Color(0xFF7B8697),
        capTop = Color(0xFF263040),
        capBottom = Color(0xFF394456),
        capRim = Color.Transparent,
        slot = Color(0xFF465160),
        keyTop = Color(0xFF2D3848),
        keyBottom = Color(0xFF1B2430),
        keyInk = Color(0xFFF2F5F9),
        note = Color(0xFFF6F8FB),
        noteOn = Color(0xFFCBD2DC),
        noteOff = Color(0xFF21252B),
    )

/** Graphite: the dark theme. Outages stay the darkest thing on screen, black wells inside a lit rim. */
val DarkColors =
    OutagesColors(
        bg = Color(0xFF262A31),
        hi = Color(0xFF353A45),
        lo = Color(0xFF131519),
        ink = Color(0xFFE9EDF3),
        ink2 = Color(0xFFA7B0BE),
        lamp = Color(0xFFF6B436),
        needle = Color(0xFFC2620A),
        groove = Color(0xFF16181D),
        grooveLip = Color(0x12FFFFFF),
        hair = Color(0xFF0E1014),
        hairLip = Color(0xFF474D5A),
        tick = Color(0xFF7E8898),
        capTop = Color(0xFF030405),
        capBottom = Color(0xFF0C0F13),
        capRim = Color(0xFF828C9B),
        slot = Color(0xFF828C9B),
        keyTop = Color(0xFFF4F6F9),
        keyBottom = Color(0xFFD7DCE5),
        keyInk = Color(0xFF1B2430),
        note = Color(0xFF2A2E36),
        noteOn = Color(0xFFCBD2DC),
        noteOff = Color(0xFF21252B),
    )
