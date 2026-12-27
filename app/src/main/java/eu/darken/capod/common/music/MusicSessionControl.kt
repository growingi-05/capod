package eu.darken.capod.common.music

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.asLog
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Controls the music app through its media session instead of a media key.
 *
 * The system delivers a media key to the app that started audio last. During a game that is the game, so a key can
 * pause playing music but never reaches the paused music app again.
 */
@Singleton
class MusicSessionControl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioManager: AudioManager,
) {

    enum class Command { PLAY_PAUSE, NEXT, PREVIOUS }

    data class SessionInfo(val label: String, val isPlaying: Boolean, val isGame: Boolean)

    sealed interface Result {
        data class Sent(val target: Target, val sessions: List<SessionInfo>) : Result
        data class NoMusicApp(val sessions: List<SessionInfo>) : Result
        data object NoAccess : Result
        /** A phone call owns the press. */
        data object InCall : Result
    }

    class Target internal constructor(val label: String, private val controller: MediaController) {
        /** Whether it plays once the app had time to react. */
        suspend fun isPlayingAfterwards(): Boolean {
            delay(SETTLE_MS)
            return controller.playbackState.isPlaying()
        }
    }

    private val listenerComponent = ComponentName(context, MusicSessionListenerService::class.java)

    private val _hasAccess = MutableStateFlow(readAccess())
    val hasAccess: StateFlow<Boolean> = _hasAccess.asStateFlow()

    @Volatile private var lastPackage: String? = null

    fun refreshAccess() {
        _hasAccess.value = readAccess()
    }

    private fun readAccess(): Boolean =
        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    fun dispatch(command: Command): Result {
        // Media keys answer and end calls, a media session doesn't.
        if (audioManager.mode == AudioManager.MODE_IN_CALL || audioManager.mode == AudioManager.MODE_RINGTONE) {
            return Result.InCall
        }
        val controllers = try {
            val manager = context.getSystemService(MediaSessionManager::class.java)
            manager.getActiveSessions(listenerComponent).filter { it.packageName != context.packageName }
        } catch (e: SecurityException) {
            log(TAG, WARN) { "Media sessions are not accessible: ${e.asLog()}" }
            refreshAccess()
            return Result.NoAccess
        }

        val candidates = controllers.map { it.toCandidate() }
        val sessions = candidates.map { SessionInfo(labelOf(it.packageName), it.isPlaying, it.isGame) }
        val index = MusicSessionSelector.select(candidates, lastPackage)
        log(TAG, INFO) { "dispatch($command): last=$lastPackage, selected=$index of $candidates" }
        if (index == null) return Result.NoMusicApp(sessions)

        val controller = controllers[index]
        val controls = controller.transportControls
        when (command) {
            Command.PLAY_PAUSE -> if (candidates[index].isPlaying) controls.pause() else controls.play()
            Command.NEXT -> controls.skipToNext()
            Command.PREVIOUS -> controls.skipToPrevious()
        }
        lastPackage = controller.packageName
        return Result.Sent(Target(sessions[index].label, controller), sessions)
    }

    private fun MediaController.toCandidate(): MusicSessionSelector.Candidate {
        val app = appInfo(packageName)
        val browserIntent = Intent("android.media.browse.MediaBrowserService").setPackage(packageName)
        return MusicSessionSelector.Candidate(
            packageName = packageName,
            isPlaying = playbackState.isPlaying(),
            isGame = app != null && app.isGame(),
            isMusicApp = app?.category == ApplicationInfo.CATEGORY_AUDIO ||
                    context.packageManager.queryIntentServices(browserIntent, 0).isNotEmpty(),
            hasMetadata = metadata?.description?.title?.isNotBlank() == true,
        )
    }

    @Suppress("DEPRECATION")
    private fun ApplicationInfo.isGame(): Boolean =
        category == ApplicationInfo.CATEGORY_GAME || flags and ApplicationInfo.FLAG_IS_GAME != 0

    private fun appInfo(packageName: String): ApplicationInfo? = try {
        context.packageManager.getApplicationInfo(packageName, 0)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    private fun labelOf(packageName: String): String =
        appInfo(packageName)?.let { context.packageManager.getApplicationLabel(it).toString() } ?: packageName

    companion object {
        private val TAG = logTag("MusicSession", "Control")
        private const val SETTLE_MS = 1_500L
    }
}

private fun PlaybackState?.isPlaying(): Boolean = when (this?.state) {
    PlaybackState.STATE_PLAYING,
    PlaybackState.STATE_BUFFERING,
    PlaybackState.STATE_CONNECTING,
    PlaybackState.STATE_FAST_FORWARDING,
    PlaybackState.STATE_REWINDING,
    PlaybackState.STATE_SKIPPING_TO_NEXT,
    PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
    PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> true

    else -> false
}
