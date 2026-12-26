package party.orlyk.outages.data

import android.app.Application
import android.app.LocaleManager
import android.content.ComponentCallbacks
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.util.Locale

/** Which language the app's texts are in: the phone's ([SYSTEM]) or a fixed one, whose language code is [code]. */
enum class AppLanguage(
    val code: String?,
) {
    SYSTEM(null),
    UKRAINIAN("uk"),
    ENGLISH("en"),
}

/**
 * The language that the user chose for this app alone. Android 13 and later keep it, apply it to everything the app
 * shows, and offer the same choice in their own settings; earlier versions have no such choice.
 */
@Inject
@SingleIn(AppScope::class)
class LanguageStore(
    private val application: Application,
) {
    /** Counts the moments at which the language may have become another one. */
    private val changes = MutableStateFlow(0)

    init {
        application.registerComponentCallbacks(
            object : ComponentCallbacks {
                override fun onConfigurationChanged(newConfig: Configuration) = changes.update { it + 1 }

                @Deprecated("Deprecated in Java")
                override fun onLowMemory() = Unit
            },
        )
    }

    /**
     * Emits the choice, and null before Android 13. It emits again, also with the same value, after every change of the
     * app's configuration, so that whoever keeps texts made from the app's resources can make them again in the new
     * language.
     */
    val language: Flow<AppLanguage?> = changes.map { current() }

    /** The choice right now; null before Android 13. */
    fun current(): AppLanguage? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val locales = localeManager().applicationLocales
        // Android's settings can add a region, as in en-GB.
        return AppLanguage.entries.firstOrNull { !locales.isEmpty && it.code == locales[0].language } ?: AppLanguage.SYSTEM
    }

    /** Changes the language of the whole app, which starts its activities again; does nothing before Android 13. */
    fun choose(language: AppLanguage) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        localeManager().applicationLocales =
            if (language.code == null) LocaleList.getEmptyLocaleList() else LocaleList(Locale.forLanguageTag(language.code))
        // The configuration stays as it is when the choice is the language that the phone has anyway.
        changes.update { it + 1 }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun localeManager() = application.getSystemService(LocaleManager::class.java)
}
