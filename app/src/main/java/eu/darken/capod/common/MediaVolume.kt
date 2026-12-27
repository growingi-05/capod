package eu.darken.capod.common

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** The media volume, changed without the system's own volume panel showing up. */
@Singleton
class MediaVolume @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    /** 0..1 */
    val level: Flow<Float> = callbackFlow {
        fun current() = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(current())
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(VOLUME_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        send(current())
        awaitClose { context.unregisterReceiver(receiver) }
    }.conflate().distinctUntilChanged()

    fun set(level: Float) = try {
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max).roundToInt().coerceIn(0, max), 0)
    } catch (e: SecurityException) {
        // Do not disturb can refuse muting.
        log(TAG, WARN) { "Volume change refused: ${e.message}" }
    }

    companion object {
        private val TAG = logTag("MediaVolume")

        /** Not in the SDK, but sent by every Android version. */
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
    }
}
