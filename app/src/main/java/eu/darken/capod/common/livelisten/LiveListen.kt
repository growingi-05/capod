package eu.darken.capod.common.livelisten

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** What [LiveListenService] is doing. */
@Singleton
class LiveListen @Inject constructor() {

    enum class Status {
        OFF,
        RUNNING,
        /** No Bluetooth headphones to play on. The phone's speaker would feed back into its microphone. */
        NO_HEADPHONES,
        FAILED,
    }

    private val _status = MutableStateFlow(Status.OFF)
    val status: StateFlow<Status> = _status.asStateFlow()

    internal fun update(status: Status) {
        _status.value = status
    }

    companion object {
        val GAIN_RANGE = 1f..6f

        /** Amplifies 16-bit samples in place, limiting them to their range. */
        internal fun amplify(samples: ShortArray, count: Int, gain: Float) {
            for (i in 0 until count) {
                samples[i] = (samples[i] * gain).toInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
            }
        }
    }
}
