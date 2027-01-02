package eu.darken.capod.debug.press

import android.content.*
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.runtime.*
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.common.compose.PreviewWrapper
import eu.darken.capod.common.music.MusicSessionControl
import eu.darken.capod.main.ui.presscontrols.*
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import kotlin.concurrent.thread

@AndroidEntryPoint
class PressTestReceiver : BroadcastReceiver() {
    @Inject lateinit var music: MusicSessionControl
    override fun onReceive(context: Context, intent: Intent) {
        val fav = intent.getStringExtra("fav")
        thread {
            runBlocking {
                music.refreshAccess()
                val r = music.dispatch(MusicSessionControl.Command.PLAY_PAUSE, fav)
                val text = if (r is MusicSessionControl.Result.Sent) "${r.target.label} playing=${r.target.isPlayingAfterwards()} sessions=${r.sessions}" else "$r"
                Log.i("FAKE", "CAPOD press fav=$fav -> $text")
            }
        }
    }
}

@AndroidEntryPoint
class FavoriteTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PreviewWrapper {
                val vm: FavoriteMediaAppViewModel = hiltViewModel()
                val s by vm.state.collectAsState(null)
                s?.let { FavoriteMediaAppScreen(it, eu.darken.capod.common.permissions.Permission.IGNORE_BATTERY_OPTIMIZATION.isGranted(this), {}, { on -> vm.setEnabled(on) }, { a -> vm.select(a.packageName) }, {}, {}) }
            }
        }
    }
}
