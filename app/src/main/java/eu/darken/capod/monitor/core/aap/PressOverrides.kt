package eu.darken.capod.monitor.core.aap

import eu.darken.capod.common.music.MusicSessionControl
import eu.darken.capod.main.core.GeneralSettings
import eu.darken.capod.reaction.core.camera.CameraRemote
import eu.darken.capod.reaction.core.stem.StemAction
import eu.darken.capod.reaction.core.stem.StemActionsConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton

/** App-wide features that take presses in addition to the mappings of a profile. */
data class PressOverrides(
    /** Presses left on default control the music app directly, see [MusicSessionControl]. */
    val musicControl: Boolean = false,
    /** Package of the app that gets these presses when nothing plays. */
    val favoriteApp: String? = null,
    /** A camera app is open and a single press takes a photo. */
    val cameraShutter: Boolean = false,
) {
    /** Default presses get the action the earbuds would have done themselves. Long press stays with noise control. */
    fun applyTo(config: StemActionsConfig): StemActionsConfig {
        if (!musicControl) return config
        fun StemAction.orDefault(action: StemAction) = if (this is StemAction.None) action else this
        return config.copy(
            leftSingle = config.leftSingle.orDefault(StemAction.PlayPause),
            rightSingle = config.rightSingle.orDefault(StemAction.PlayPause),
            leftDouble = config.leftDouble.orDefault(StemAction.NextTrack),
            rightDouble = config.rightDouble.orDefault(StemAction.NextTrack),
            leftTriple = config.leftTriple.orDefault(StemAction.PreviousTrack),
            rightTriple = config.rightTriple.orDefault(StemAction.PreviousTrack),
        )
    }
}

@Singleton
class PressOverridesSource @Inject constructor(
    generalSettings: GeneralSettings,
    musicSessionControl: MusicSessionControl,
    cameraRemote: CameraRemote,
) {
    val overrides: Flow<PressOverrides> = combine(
        generalSettings.isMusicSessionControlEnabled.flow,
        generalSettings.favoriteMediaAppInEffect,
        musicSessionControl.hasAccess,
        generalSettings.isCameraRemoteEnabled.flow,
        cameraRemote.isCameraOpen,
    ) { musicEnabled, favoriteApp, musicAccess, cameraEnabled, cameraOpen ->
        PressOverrides(
            musicControl = (musicEnabled || favoriteApp != null) && musicAccess,
            favoriteApp = favoriteApp.takeIf { musicAccess },
            cameraShutter = cameraEnabled && cameraOpen,
        )
    }.distinctUntilChanged()
}
