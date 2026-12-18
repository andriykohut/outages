package party.orlyk.outages.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Test
import party.orlyk.outages.ui.theme.DarkColors
import party.orlyk.outages.ui.theme.LightColors
import kotlin.math.max
import kotlin.math.min
import kotlin.test.assertTrue

class ContrastTest {
    @Test
    fun textMeetsAaInBothThemes() {
        for (c in listOf(LightColors, DarkColors)) {
            assertContrast(4.5f, c.ink, c.bg)
            assertContrast(4.5f, c.ink2, c.bg)
            assertContrast(4.5f, c.keyInk, c.keyTop)
            assertContrast(4.5f, c.keyInk, c.keyBottom)
        }
    }

    @Test
    fun graphicsMeetThreeToOne() {
        assertContrast(3.0f, LightColors.needle, LightColors.bg)
        assertContrast(3.0f, DarkColors.needle, DarkColors.bg)
        assertContrast(3.0f, LightColors.capTop, LightColors.bg)
        // On graphite a well cannot be 3:1 darker than the surface, so the lit rim carries the capsule.
        assertContrast(3.0f, DarkColors.capRim, DarkColors.bg)
    }

    private fun assertContrast(
        atLeast: Float,
        a: Color,
        b: Color,
    ) {
        val ratio = contrast(a, b)
        assertTrue(ratio >= atLeast, "contrast of $a on $b is $ratio, below $atLeast")
    }

    /** The WCAG 2 contrast ratio of two opaque colours. */
    private fun contrast(
        a: Color,
        b: Color,
    ): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }
}
