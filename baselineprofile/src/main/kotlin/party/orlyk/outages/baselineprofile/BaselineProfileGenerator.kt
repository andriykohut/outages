package party.orlyk.outages.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import java.util.regex.Pattern

private const val TIMEOUT_MS = 10_000L

private const val GROUP = """(група|group) \S+"""

private const val ADD_PLACE = "Додати місце|Add place"

/**
 * Writes the app's baseline and startup profiles to `app/src/release/generated/baselineProfiles/` when
 * `./gradlew :app:generateReleaseBaselineProfile` runs with a device connected: API 33 or later, or rooted. An app
 * with no place yet gets one through the place flow, so a fresh install works.
 */
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    // The main screen's date in either language, such as «Середа, 16 грудня»; a no-break space follows the day.
    private val dateHeader = By.text(Pattern.compile("""\p{L}+, \d{1,2}\p{Zs}\p{L}+"""))

    // A place's group, such as «група 3.1»; on the main screen only the place cards show one.
    private val groupPill = By.text(Pattern.compile(GROUP))

    private val addPlace = By.text(Pattern.compile(ADD_PLACE))

    // Until the places load, the main screen shows only the date: then a card's group, or with no places the key.
    private val placesLoaded = By.text(Pattern.compile("$GROUP|$ADD_PLACE"))

    @Test
    fun startupAndScroll() =
        rule.collect("io.github.andriykohut.outages", includeInStartupProfile = true) {
            pressHome()
            startActivityAndWait()
            check(device.wait(Until.hasObject(dateHeader), TIMEOUT_MS)) { "The main screen's date header did not appear" }
            check(device.wait(Until.hasObject(placesLoaded), TIMEOUT_MS)) { "The places did not load" }
            if (!device.hasObject(groupPill)) addFirstPlace()
            // The screen scrolls only when its cards are taller than the display.
            device.findObject(By.scrollable(true))?.run {
                fling(Direction.DOWN)
                fling(Direction.UP)
            }
            device.findObject(groupPill).click()
            check(device.wait(Until.gone(dateHeader), TIMEOUT_MS)) { "The place screen did not open" }
        }

    /**
     * Adds a place in the first group of «Львівська область» through the place flow, and allows notifications when the
     * system asks after the first save (API 33 and later).
     */
    private fun MacrobenchmarkScope.addFirstPlace() {
        device.findObject(addPlace).click()
        waitAndClick(By.text("Львівська область"))
        waitAndClick(By.text(Pattern.compile("""\d+\.\d+""")))
        waitAndClick(enabledKey("Далі|Next"))
        waitAndClick(enabledKey("Готово|Done"))
        device.wait(Until.findObject(By.res("com.android.permissioncontroller:id/permission_allow_button")), TIMEOUT_MS)?.click()
        check(device.wait(Until.hasObject(groupPill), TIMEOUT_MS)) { "The new place did not appear on the main screen" }
    }

    // A key's label is a child of the node that takes the click, and only that node reports whether the key is enabled.
    private fun enabledKey(label: String) = By.clickable(true).enabled(true).hasDescendant(By.text(Pattern.compile(label)))

    private fun MacrobenchmarkScope.waitAndClick(selector: BySelector) {
        checkNotNull(device.wait(Until.findObject(selector), TIMEOUT_MS)) { "Nothing matches $selector" }.click()
    }
}
