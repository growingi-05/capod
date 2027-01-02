package eu.darken.capod.main.ui.presscontrols

import dagger.hilt.android.lifecycle.HiltViewModel
import eu.darken.capod.BuildConfig
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.datastore.value
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.music.MediaApps
import eu.darken.capod.common.music.MusicSessionControl
import eu.darken.capod.common.navigation.Nav
import eu.darken.capod.common.uix.ViewModel4
import eu.darken.capod.main.core.GeneralSettings
import eu.darken.capod.monitor.core.aap.PressDiagnostics
import eu.darken.capod.reaction.core.camera.CameraRemote
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** The app-wide part of the press controls screen: controlling music during games and the camera shutter. */
@HiltViewModel
class PressExtrasViewModel @Inject constructor(
    dispatcherProvider: DispatcherProvider,
    private val generalSettings: GeneralSettings,
    private val musicSessionControl: MusicSessionControl,
    private val mediaApps: MediaApps,
    cameraRemote: CameraRemote,
    diagnostics: PressDiagnostics,
) : ViewModel4(dispatcherProvider) {

    private val favoriteApp = generalSettings.favoriteMediaAppInEffect
        .map { packageName -> packageName?.takeIf { mediaApps.isInstalled(it) }?.let { mediaApps.labelOf(it) } }

    val state = combine(
        combine(generalSettings.isMusicSessionControlEnabled.flow, musicSessionControl.hasAccess, ::Feature),
        favoriteApp,
        combine(generalSettings.isCameraRemoteEnabled.flow, cameraRemote.isServiceRunning, ::Feature),
        cameraRemote.missedButtons,
        diagnostics.last,
    ) { music, favoriteApp, camera, missedButtons, lastPress ->
        State(
            music = music,
            favoriteApp = favoriteApp,
            camera = camera.takeIf { BuildConfig.WITH_EXTRAS },
            missedCameraButtons = missedButtons,
            lastPress = lastPress,
        )
    }.asLiveState()

    data class Feature(val isEnabled: Boolean, val hasAccess: Boolean)

    data class State(
        val music: Feature = Feature(isEnabled = false, hasAccess = false),
        /** Name of the app, null while there is none in effect. */
        val favoriteApp: String? = null,
        /** Null when this build comes without it. */
        val camera: Feature? = null,
        val missedCameraButtons: String? = null,
        val lastPress: PressDiagnostics.Entry? = null,
    )

    fun refreshAccess() = musicSessionControl.refreshAccess()

    fun openFavoriteApp() = navTo(Nav.Main.FavoriteMediaApp)

    fun setMusicEnabled(enabled: Boolean) = launch {
        log(TAG, INFO) { "setMusicEnabled($enabled)" }
        generalSettings.isMusicSessionControlEnabled.value(enabled)
    }

    fun setCameraEnabled(enabled: Boolean) = launch {
        log(TAG, INFO) { "setCameraEnabled($enabled)" }
        generalSettings.isCameraRemoteEnabled.value(enabled)
    }

    companion object {
        private val TAG = logTag("PressExtras", "VM")
    }
}
