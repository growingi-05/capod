package eu.darken.capod.monitor.core.aap

import android.view.KeyEvent
import eu.darken.capod.common.MediaControl
import eu.darken.capod.common.TimeSource
import eu.darken.capod.common.VoiceAssistantLauncher
import eu.darken.capod.common.coroutine.AppScope
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.flow.setupCommonEventHandlers
import eu.darken.capod.common.music.MusicSessionControl
import eu.darken.capod.common.upgrade.UpgradeRepo
import eu.darken.capod.common.upgrade.hasProAccess
import eu.darken.capod.monitor.core.companion.CompanionLinkReminder
import eu.darken.capod.pods.core.apple.aap.AapConnectionManager
import eu.darken.capod.pods.core.apple.aap.protocol.AapCommand
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import eu.darken.capod.pods.core.apple.aap.protocol.StemPressEvent
import eu.darken.capod.profiles.core.AppleDeviceProfile
import eu.darken.capod.profiles.core.DeviceProfilesRepo
import eu.darken.capod.reaction.core.camera.CameraRemote
import eu.darken.capod.reaction.core.stem.StemAction
import eu.darken.capod.reaction.core.stem.StemActionsConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StemPressReaction @Inject constructor(
    private val aapManager: AapConnectionManager,
    private val profilesRepo: DeviceProfilesRepo,
    private val mediaControl: MediaControl,
    private val voiceAssistantLauncher: VoiceAssistantLauncher,
    private val companionLinkReminder: CompanionLinkReminder,
    private val upgradeRepo: UpgradeRepo,
    private val pressOverridesSource: PressOverridesSource,
    private val musicSessionControl: MusicSessionControl,
    private val cameraRemote: CameraRemote,
    private val diagnostics: PressDiagnostics,
    private val timeSource: TimeSource,
    @AppScope private val appScope: CoroutineScope,
) {
    fun monitor(): Flow<Unit> = aapManager.stemPressEvents
        .onEach { (address, event) ->
            val overrides = pressOverridesSource.overrides.first()
            val isShutterPress = overrides.cameraShutter &&
                    event.pressType == StemPressEvent.PressType.SINGLE &&
                    profileFor(address) != null
            if (isShutterPress && cameraRemote.shoot()) {
                record(event, StemAction.None, PressDiagnostics.Outcome.Photo)
                return@onEach
            }
            val action = resolveAction(address, event, overrides).let {
                // The press was only claimed for the camera, so the earbuds didn't act on it.
                if (isShutterPress && it is StemAction.None) StemAction.PlayPause else it
            }
            log(TAG) { "Stem ${event.bud} ${event.pressType} @ $address -> $action" }
            val command = action.toMusicCommand()
            if (command != null) {
                executeMusicCommand(event, action, command, overrides)
            } else {
                executeAction(address, action)
                record(event, action, PressDiagnostics.Outcome.Handled)
            }
        }
        .map { }
        .setupCommonEventHandlers(TAG) { "stemReaction" }

    private fun StemAction.toMusicCommand(): MusicSessionControl.Command? = when (this) {
        is StemAction.PlayPause -> MusicSessionControl.Command.PLAY_PAUSE
        is StemAction.NextTrack -> MusicSessionControl.Command.NEXT
        is StemAction.PreviousTrack -> MusicSessionControl.Command.PREVIOUS
        else -> null
    }

    private suspend fun executeMusicCommand(
        event: StemPressEvent,
        action: StemAction,
        command: MusicSessionControl.Command,
        overrides: PressOverrides,
    ) {
        val result = if (overrides.musicControl) musicSessionControl.dispatch(command, overrides.favoriteApp) else null
        if (result is MusicSessionControl.Result.Sent) {
            if (command == MusicSessionControl.Command.PLAY_PAUSE) mediaControl.onUserTookOver()
            val outcome = PressDiagnostics.Outcome.MusicApp(result.target.label, result.sessions)
            val entry = record(event, action, outcome)
            appScope.launch {
                val isPlaying = result.target.isPlayingAfterwards()
                log(TAG) { "${result.target.label} after $command: playing=$isPlaying" }
                diagnostics.update(entry, entry.copy(outcome = outcome.copy(isPlaying = isPlaying)))
            }
            return
        }
        when (command) {
            MusicSessionControl.Command.PLAY_PAUSE -> mediaControl.sendPlayPause()
            MusicSessionControl.Command.NEXT -> mediaControl.sendKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            MusicSessionControl.Command.PREVIOUS -> mediaControl.sendKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
        val sessions = (result as? MusicSessionControl.Result.NoMusicApp)?.sessions.orEmpty()
        record(event, action, PressDiagnostics.Outcome.MediaKey(sessions))
    }

    private fun record(
        event: StemPressEvent,
        action: StemAction,
        outcome: PressDiagnostics.Outcome,
    ): PressDiagnostics.Entry = PressDiagnostics.Entry(timeSource.now(), event.pressType, action, outcome)
        .also { diagnostics.record(it) }

    private suspend fun resolveAction(
        address: String,
        event: StemPressEvent,
        overrides: PressOverrides,
    ): StemAction {
        val profile = profileFor(address) ?: return StemAction.None
        return overrides.applyTo(profile.stemActions.inEffect(upgradeRepo.hasProAccess())).actionFor(event.bud, event.pressType)
    }

    private fun StemActionsConfig.actionFor(bud: StemPressEvent.Bud, pressType: StemPressEvent.PressType): StemAction =
        when (bud) {
            StemPressEvent.Bud.LEFT -> when (pressType) {
                StemPressEvent.PressType.SINGLE -> leftSingle
                StemPressEvent.PressType.DOUBLE -> leftDouble
                StemPressEvent.PressType.TRIPLE -> leftTriple
                StemPressEvent.PressType.LONG -> leftLong
            }

            StemPressEvent.Bud.RIGHT -> when (pressType) {
                StemPressEvent.PressType.SINGLE -> rightSingle
                StemPressEvent.PressType.DOUBLE -> rightDouble
                StemPressEvent.PressType.TRIPLE -> rightTriple
                StemPressEvent.PressType.LONG -> rightLong
            }
        }

    private suspend fun executeAction(address: String, action: StemAction) {
        when (action) {
            is StemAction.None, is StemAction.NoAction -> Unit
            // Handled in executeMusicCommand()
            is StemAction.PlayPause, is StemAction.NextTrack, is StemAction.PreviousTrack -> Unit
            is StemAction.VolumeUp -> mediaControl.adjustVolumeUp()
            is StemAction.VolumeDown -> mediaControl.adjustVolumeDown()
            is StemAction.Stop -> mediaControl.sendStop()
            is StemAction.FastForward -> mediaControl.sendKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            is StemAction.Rewind -> mediaControl.sendKey(KeyEvent.KEYCODE_MEDIA_REWIND)
            is StemAction.MuteToggle -> {
                if (!mediaControl.toggleMuteMusic()) companionLinkReminder.onAudioControlIgnored(address)
            }
            is StemAction.CycleAnc -> cycleAnc(address)
            is StemAction.ToggleAncTransparency -> toggleAncTransparency(address)
            is StemAction.VoiceAssistant -> voiceAssistantLauncher.launch()
        }
    }

    private suspend fun profileFor(address: String): AppleDeviceProfile? = profilesRepo.profiles.first()
        .filterIsInstance<AppleDeviceProfile>()
        .firstOrNull { it.address == address }

    private suspend fun cycleAnc(address: String) {
        val profile = profileFor(address) ?: return
        if (!profile.model.features.hasListeningModeCycle) return
        val aapState = aapManager.allStates.first()[address] ?: return
        val state = resolveEffectiveAncState(aapState, profile) ?: return
        val next = nextGestureAncMode(state) ?: return
        sendAncCommand(address, next)
    }

    private suspend fun toggleAncTransparency(address: String) {
        val profile = profileFor(address) ?: return
        val aapState = aapManager.allStates.first()[address] ?: return
        val state = resolveEffectiveAncState(aapState, profile) ?: return
        val supported = state.supported
        val target = if (state.current == AapSetting.AncMode.Value.TRANSPARENCY) {
            supported.firstOrNull { it == AapSetting.AncMode.Value.ON }
                ?: supported.firstOrNull { it == AapSetting.AncMode.Value.ADAPTIVE }
                ?: supported.firstOrNull { it == AapSetting.AncMode.Value.OFF }
                ?: return
        } else {
            if (AapSetting.AncMode.Value.TRANSPARENCY in supported) AapSetting.AncMode.Value.TRANSPARENCY else return
        }
        sendAncCommand(address, target)
    }

    private suspend fun sendAncCommand(address: String, mode: AapSetting.AncMode.Value) {
        try {
            aapManager.sendCommand(address, AapCommand.SetAncMode(mode))
        } catch (e: Exception) {
            log(TAG, WARN) { "SetAncMode($mode) failed for $address: $e" }
        }
    }

    companion object {
        private val TAG = logTag("Monitor", "StemPressReaction")
    }
}
