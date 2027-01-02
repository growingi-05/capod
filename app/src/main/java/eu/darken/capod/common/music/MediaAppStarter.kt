package eu.darken.capod.common.music

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.os.IBinder
import android.view.KeyEvent
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.common.TimeSource
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.asLog
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Makes an app play that has no media session, usually because it isn't running.
 *
 * The app's media service stays bound meanwhile. That starts the app, and Android only lets it turn itself into a
 * foreground service from the background while an app that may do so, like this one, is bound to it.
 */
@Singleton
class MediaAppStarter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatcherProvider: DispatcherProvider,
    private val mediaApps: MediaApps,
    private val timeSource: TimeSource,
) {

    /**
     * @param session looks up the app's active media session
     * @return whether the app plays
     */
    suspend fun start(packageName: String, session: () -> MediaController?): Boolean =
        // MediaBrowser needs a thread with a looper
        withContext(dispatcherProvider.Main) {
            val service = mediaApps.browserService(packageName)
            val binding = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) = Unit
                override fun onServiceDisconnected(name: ComponentName) = Unit
            }
            var browser: MediaBrowser? = null
            try {
                if (service != null) {
                    bind(service, binding)
                    browser = connect(service)
                }
                val isPlaying = { session()?.playbackState.isPlaying() }

                // Apps may turn unknown browsers away. Their service can still have opened a session by now.
                val controller = browser?.let { MediaController(context, it.sessionToken) } ?: session()
                if (controller != null) {
                    log(TAG, INFO) { "start($packageName): playing through its session" }
                    controller.transportControls.play()
                    if (waitUntil(SESSION_TIMEOUT_MS, isPlaying)) return@withContext true
                }

                val receiver = mediaApps.mediaButtonReceiver(packageName)
                if (receiver != null) {
                    log(TAG, INFO) { "start($packageName): sending a play key to $receiver" }
                    sendPlayKey(receiver)
                    if (waitUntil(KEY_TIMEOUT_MS, isPlaying)) return@withContext true
                }
                log(TAG, WARN) { "start($packageName): doesn't play, service=$service, receiver=$receiver" }
                false
            } finally {
                browser?.disconnect()
                if (service != null) context.unbindService(binding)
            }
        }

    private fun bind(service: ComponentName, binding: ServiceConnection) {
        val intent = Intent(MediaApps.MEDIA_BROWSER_ACTION).setComponent(service)
        try {
            context.bindService(intent, binding, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            log(TAG, WARN) { "Not allowed to bind $service: ${e.asLog()}" }
        }
    }

    private suspend fun connect(service: ComponentName): MediaBrowser? {
        val isConnected = CompletableDeferred<Boolean>()
        val callback = object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                isConnected.complete(true)
            }

            override fun onConnectionFailed() {
                isConnected.complete(false)
            }
        }
        val browser = MediaBrowser(context, service, callback, null)
        var result: MediaBrowser? = null
        try {
            browser.connect()
            if (withTimeoutOrNull(CONNECT_TIMEOUT_MS) { isConnected.await() } == true && browser.isConnected) {
                result = browser
            }
        } finally {
            if (result == null) browser.disconnect()
        }
        log(TAG) { "connect($service): connected=${result != null}" }
        return result
    }

    private suspend fun sendPlayKey(receiver: ComponentName) {
        val downTime = timeSource.uptimeMillis()
        listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { action ->
            val key = KeyEvent(downTime, timeSource.uptimeMillis(), action, KeyEvent.KEYCODE_MEDIA_PLAY, 0)
            val intent = Intent(Intent.ACTION_MEDIA_BUTTON)
                .setComponent(receiver)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra(Intent.EXTRA_KEY_EVENT, key)
            context.sendBroadcast(intent)
            if (action == KeyEvent.ACTION_DOWN) delay(KEY_PRESS_MS)
        }
    }

    private suspend fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean = withTimeoutOrNull(timeoutMs) {
        while (!condition()) delay(POLL_MS)
        true
    } ?: false

    companion object {
        private val TAG = logTag("MusicSession", "Starter")
        private const val CONNECT_TIMEOUT_MS = 5_000L
        private const val SESSION_TIMEOUT_MS = 4_000L
        private const val KEY_TIMEOUT_MS = 6_000L
        private const val KEY_PRESS_MS = 100L
        private const val POLL_MS = 250L
    }
}
