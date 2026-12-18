package party.orlyk.outages.ui.theme

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.InnerShadowPainter
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/**
 * How far a surface stands out of the screen or sinks into it. The light comes from the top
 * left: a raised surface casts [OutagesColors.lo] to the bottom right and catches
 * [OutagesColors.hi] at the top left; a pressed one is shaded inside its top-left edge and lit
 * inside its bottom-right edge.
 */
enum class Relief(
    internal val raised: Boolean,
    internal val offset: Dp,
    internal val blur: Dp,
) {
    /** Small keys: round icon buttons, pill buttons, chips, a selected tab. */
    RaisedS(raised = true, offset = 3.dp, blur = 7.dp),

    /** Keys: buttons and the group keys. */
    RaisedM(raised = true, offset = 5.dp, blur = 11.dp),

    /** Cards. */
    RaisedL(raised = true, offset = 7.dp, blur = 16.dp),

    /** Shallow wells: the group pill, a time chip, the track of the tabs. */
    PressedS(raised = false, offset = 2.dp, blur = 4.dp),

    /** Wells: a text field, an inset row, the first-run socket. */
    PressedM(raised = false, offset = 4.dp, blur = 9.dp),
}

/**
 * Gives a surface of [shape] the given [relief]. A raised surface is also filled with
 * [OutagesColors.bg], which hides the part of its shadows that falls under it. A pressed
 * surface's shadows are drawn behind its content.
 */
@Composable
fun Modifier.relief(
    relief: Relief,
    shape: Shape,
): Modifier =
    if (relief.raised) {
        raised(shape, relief.offset, relief.blur)
    } else {
        pressed(shape, relief.offset, relief.blur)
    }

/**
 * A raised surface with any shadow geometry; [Modifier.relief] covers the standard ones. The lit
 * side takes [hiOffset] and [hiBlur] when it is tighter than the shaded side.
 */
@Composable
internal fun Modifier.raised(
    shape: Shape,
    offset: Dp,
    blur: Dp,
    hiOffset: Dp = offset,
    hiBlur: Dp = blur,
): Modifier {
    val colors = OutagesTheme.colors
    return this
        .dropShadow(shape, shadow(colors.hi, -hiOffset, hiBlur))
        .dropShadow(shape, shadow(colors.lo, offset, blur))
        .background(colors.bg, shape)
}

/** A pressed surface with any shadow geometry; [Modifier.relief] covers the standard ones. */
@Composable
internal fun Modifier.pressed(
    shape: Shape,
    offset: Dp,
    blur: Dp,
): Modifier {
    val colors = OutagesTheme.colors
    val lit = shadow(colors.hi, -offset, blur)
    val shaded = shadow(colors.lo, offset, blur)
    // Modifier.innerShadow draws over the content, which would tint text near the edge of a well.
    val painters = remember(shape, lit, shaded) { listOf(InnerShadowPainter(shape, lit), InnerShadowPainter(shape, shaded)) }
    return drawBehind { painters.forEach { with(it) { draw(size) } } }
}

/** A shadow of [color] moved by [offset] on both axes, as soft as a CSS shadow of blur radius [blur]. */
@Composable
internal fun shadow(
    color: Color,
    offset: Dp,
    blur: Dp,
): Shadow = Shadow(radius = with(LocalDensity.current) { cssBlur(blur) }, color = color, offset = DpOffset(offset, offset))

/**
 * The shadow radius that looks like a CSS blur radius of [blur], which is how the mockups give
 * their shadows. CSS blurs with a standard deviation of half the radius; Android's blur mask
 * uses `0.57735 × radius + 0.5` px.
 */
internal fun Density.cssBlur(blur: Dp): Dp = ((blur.toPx() / 2 - 0.5f) / 0.57735f).coerceAtLeast(0f).toDp()
