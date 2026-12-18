package party.orlyk.outages

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.res.stringResource
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        (applicationContext as OutagesApp).graph.refreshScheduler.refreshNow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = (applicationContext as OutagesApp).graph
        setContent {
            CompositionLocalProvider(LocalMetroViewModelFactory provides graph.viewModelFactory) {
                BasicText(stringResource(R.string.app_name))
            }
        }
    }
}
