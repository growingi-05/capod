package eu.darken.capod.debug.press

import android.content.*
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.common.MediaControl
import eu.darken.capod.common.music.MusicSessionControl
import eu.darken.capod.reaction.core.camera.CameraRemote
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.concurrent.thread

@AndroidEntryPoint
class PressTestReceiver : BroadcastReceiver() {
    @Inject lateinit var mediaControl: MediaControl
    @Inject lateinit var music: MusicSessionControl
    @Inject lateinit var camera: CameraRemote
    override fun onReceive(context: Context, intent: Intent) {
        val what = intent.getStringExtra("what")
        thread {
            runBlocking {
                val r = when (what) {
                    "key" -> mediaControl.sendPlayPause()
                    "direct" -> { music.refreshAccess(); "access=${music.hasAccess.value} " + music.dispatch(MusicSessionControl.Command.PLAY_PAUSE).let { if (it is MusicSessionControl.Result.Sent) "${it.target.label} after=${it.target.isPlayingAfterwards()} ${it.sessions}" else "$it" } }
                    "next" -> music.dispatch(MusicSessionControl.Command.NEXT).toString()
                    "shoot" -> "service=${camera.isServiceRunning.value} open=${camera.isCameraOpen.value} shot=${withTimeoutOrNull(5000) { camera.shoot() }} missed=${camera.missedButtons.value}"
                    else -> "?"
                }
                Log.i("FAKE", "CAPOD $what -> $r")
            }
        }
    }
}
