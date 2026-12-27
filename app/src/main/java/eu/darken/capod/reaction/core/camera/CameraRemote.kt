package eu.darken.capod.reaction.core.camera

import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Connects presses with [CameraRemoteService], which only runs while the user grants accessibility access. */
@Singleton
class CameraRemote @Inject constructor() {

    fun interface Shutter {
        /** Returns whether the shutter was found and tapped. */
        suspend fun press(): Boolean
    }

    private var shutter: Shutter? = null

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    private val _isCameraOpen = MutableStateFlow(false)
    val isCameraOpen: StateFlow<Boolean> = _isCameraOpen.asStateFlow()

    /** Buttons of the camera app at the last press that found no shutter, for error reports. */
    private val _missedButtons = MutableStateFlow<String?>(null)
    val missedButtons: StateFlow<String?> = _missedButtons.asStateFlow()

    fun attach(shutter: Shutter) {
        this.shutter = shutter
        _isServiceRunning.value = true
    }

    fun detach() {
        shutter = null
        _isServiceRunning.value = false
        _isCameraOpen.value = false
    }

    fun onCameraOpen(isOpen: Boolean) {
        if (_isCameraOpen.value != isOpen) log(TAG) { "Camera open: $isOpen" }
        _isCameraOpen.value = isOpen
    }

    fun onShutterMissed(buttons: String) {
        _missedButtons.value = buttons
    }

    suspend fun shoot(): Boolean {
        val pressed = shutter?.press() == true
        if (pressed) _missedButtons.value = null
        log(TAG) { "shoot(): $pressed" }
        return pressed
    }

    companion object {
        private val TAG = logTag("Camera", "Remote")
    }
}
