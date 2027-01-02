package eu.darken.capod.common.music

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.common.TimeSource
import eu.darken.capod.common.coroutine.AppScope
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.asLog
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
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
 *
 * A favorite app gets every press that isn't meant for something playing, and is started when it isn't running.
 */
@Singleton
class MusicSessionControl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioManager: AudioManager,
    private val mediaApps: MediaApps,
    private val starter: MediaAppStarter,
    private val timeSource: TimeSource,
    @AppScope private val appScope: CoroutineScope,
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

    class Target internal constructor(val label: String, private val awaitIsPlaying: suspend () -> Boolean) {
        /** Whether it plays once the app had time to react. */
        suspend fun isPlayingAfterwards(): Boolean = awaitIsPlaying()
    }

    private val listenerComponent = ComponentName(context, MusicSessionListenerService::class.java)

    private val _hasAccess = MutableStateFlow(readAccess())
    val hasAccess: StateFlow<Boolean> = _hasAccess.asStateFlow()

    @Volatile private var lastPackage: String? = null
    @Volatile private var lastDispatchAt: Long = 0L
    @Volatile private var starting: Deferred<Boolean>? = null

    fun refreshAccess() {
        _hasAccess.value = readAccess()
    }

    private fun readAccess(): Boolean =
        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    /** @param favorite package of the app that gets the press when nothing plays */
    fun dispatch(command: Command, favorite: String? = null): Result {
        // Media keys answer and end calls, a media session doesn't.
        if (audioManager.mode == AudioManager.MODE_IN_CALL || audioManager.mode == AudioManager.MODE_RINGTONE) {
            return Result.InCall
        }
        val controllers = try {
            activeSessions()
        } catch (e: SecurityException) {
            log(TAG, WARN) { "Media sessions are not accessible: ${e.asLog()}" }
            refreshAccess()
            return Result.NoAccess
        }

        val candidates = controllers.map { it.toCandidate() }
        val sessions = candidates.map { SessionInfo(mediaApps.labelOf(it.packageName), it.isPlaying, it.isGame) }
        val now = timeSource.elapsedRealtime()
        val choice = MusicSessionSelector.select(
            candidates = candidates,
            lastPackage = lastPackage,
            favorite = favorite?.takeIf { mediaApps.isInstalled(it) },
            isLastRecent = now - lastDispatchAt < RECENT_MS,
        )
        log(TAG, INFO) { "dispatch($command): last=$lastPackage, favorite=$favorite, choice=$choice of $candidates" }
        val index = when (choice) {
            null -> return Result.NoMusicApp(sessions)
            is MusicSessionSelector.Choice.Start -> return Result.Sent(start(choice.packageName), sessions)
            is MusicSessionSelector.Choice.Session -> choice.index
        }
        // This press is the newer wish, e.g. a pause right after the app began to play.
        starting?.cancel()

        val controller = controllers[index]
        val controls = controller.transportControls
        when (command) {
            Command.PLAY_PAUSE -> if (candidates[index].isPlaying) controls.pause() else controls.play()
            Command.NEXT -> controls.skipToNext()
            Command.PREVIOUS -> controls.skipToPrevious()
        }
        lastPackage = controller.packageName
        lastDispatchAt = now
        val target = Target(sessions[index].label) {
            delay(SETTLE_MS)
            controller.playbackState.isPlaying()
        }
        return Result.Sent(target, sessions)
    }

    /** Presses while the app is still starting don't start it again. */
    private fun start(packageName: String): Target {
        val job = starting?.takeIf { it.isActive } ?: appScope.async {
            try {
                starter.start(packageName) { activeSessions().firstOrNull { it.packageName == packageName } }
            } catch (e: SecurityException) {
                log(TAG, WARN) { "Failed to start $packageName: ${e.asLog()}" }
                false
            }
        }.also { starting = it }
        lastPackage = packageName
        return Target(mediaApps.labelOf(packageName)) { job.await() }
    }

    private fun activeSessions(): List<MediaController> = context.getSystemService(MediaSessionManager::class.java)
        .getActiveSessions(listenerComponent)
        .filter { it.packageName != context.packageName }

    private fun MediaController.toCandidate() = MusicSessionSelector.Candidate(
        packageName = packageName,
        isPlaying = playbackState.isPlaying(),
        isGame = mediaApps.isGame(packageName),
        isMusicApp = mediaApps.isMusicApp(packageName),
        hasMetadata = metadata?.description?.title?.isNotBlank() == true,
    )

    companion object {
        private val TAG = logTag("MusicSession", "Control")
        private const val SETTLE_MS = 1_500L

        /** For this long a paused app keeps getting the presses before the favorite one does. */
        private const val RECENT_MS = 5 * 60 * 1000L
    }
}

internal fun PlaybackState?.isPlaying(): Boolean = when (this?.state) {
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
