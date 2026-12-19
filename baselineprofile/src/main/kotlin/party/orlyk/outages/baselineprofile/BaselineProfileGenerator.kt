package party.orlyk.outages.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import java.util.regex.Pattern

private const val TIMEOUT_MS = 10_000L

/**
 * Writes the app's baseline and startup profiles to `app/src/release/generated/baselineProfiles/` when
 * `./gradlew :app:generateReleaseBaselineProfile` runs with a device connected: API 33 or later, or rooted. The app on
 * the device must already have at least one place, or the test fails when it looks for one to open.
 */
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    // The main screen's date in either language, such as «Середа, 16 грудня»; a no-break space follows the day.
    private val dateHeader = By.text(Pattern.compile("""\p{L}+, \d{1,2}\p{Zs}\p{L}+"""))

    // A place's group, such as «група 3.1»; on the main screen only the place cards show one.
    private val groupPill = By.text(Pattern.compile("""(група|group) \S+"""))

    @Test
    fun startupAndScroll() =
        rule.collect("party.orlyk.outages.dev", includeInStartupProfile = true) {
            pressHome()
            startActivityAndWait()
            check(device.wait(Until.hasObject(dateHeader), TIMEOUT_MS)) { "The main screen's date header did not appear" }
            // The screen scrolls only when its cards are taller than the display.
            device.findObject(By.scrollable(true))?.run {
                fling(Direction.DOWN)
                fling(Direction.UP)
            }
            checkNotNull(device.findObject(groupPill)) { "No place to open: add one in the app first" }.click()
            check(device.wait(Until.gone(dateHeader), TIMEOUT_MS)) { "The place screen did not open" }
        }
}
