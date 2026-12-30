package eu.darken.capod.monitor.core.heartrate

import eu.darken.capod.common.TimeSource
import eu.darken.capod.common.bluetooth.BluetoothAddress
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.monitor.core.DeviceMonitor
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.pods.core.apple.aap.AapConnectionManager
import eu.darken.capod.pods.core.apple.aap.AapPodState
import eu.darken.capod.pods.core.apple.aap.protocol.AapCommand
import eu.darken.capod.profiles.core.ProfileId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** Runs the heart rate stream of the earbuds for as long as [measure] is collected. */
@Singleton
class HeartRateMonitor @Inject constructor(
    private val deviceMonitor: DeviceMonitor,
    private val aapManager: AapConnectionManager,
    private val timeSource: TimeSource,
    private val recorder: HealthConnectRecorder,
) {

    sealed interface State {
        data object NotConnected : State
        data object NotWorn : State
        /** The earbuds announce the sensor when they leave the case, which this session missed. */
        data object NoSensor : State
        data object Measuring : State
        data class Reading(val bpm: Int, val at: Instant) : State
    }

    private sealed interface Condition {
        data class Blocked(val state: State) : Condition
        data class Ready(val address: BluetoothAddress, val sessionId: Long, val serviceId: Int) : Condition
    }

    private val sequence = AtomicInteger(0)

    /** The screen and [HeartRateTracker] can measure at the same time, the sensor stops with the last of them. */
    private val activeStreams = ConcurrentHashMap<BluetoothAddress, Int>()

    fun measure(profileId: ProfileId): Flow<State> = deviceMonitor.devices
        .map { devices -> devices.firstOrNull { it.profileId == profileId }.toCondition() }
        .distinctUntilChanged()
        .flatMapLatest { condition ->
            when (condition) {
                is Condition.Blocked -> flowOf(condition.state)
                is Condition.Ready -> stream(condition)
            }
        }
        .distinctUntilChanged()
        .onEach { if (it is State.Reading) recorder.add(it.bpm, it.at) }

    private fun PodDevice?.toCondition(): Condition {
        val address = this?.address
        val sessionId = this?.aapSessionId
        val serviceId = this?.heartRateServiceId
        return when {
            this == null || !isAapReady || address == null || sessionId == null -> Condition.Blocked(State.NotConnected)
            isEitherPodInEar != true -> Condition.Blocked(State.NotWorn)
            serviceId == null -> Condition.Blocked(State.NoSensor)
            else -> Condition.Ready(address, sessionId, serviceId)
        }
    }

    private fun stream(target: Condition.Ready): Flow<State> = flow {
        emit(State.Measuring)
        val startedAt = timeSource.now()
        activeStreams.merge(target.address, 1, Int::plus)
        try {
            send(target, start = true)
            emitAll(readings(target, startedAt))
        } finally {
            val remaining = activeStreams.merge(target.address, -1, Int::plus) ?: 0
            if (remaining <= 0) {
                withContext(NonCancellable) {
                    withTimeoutOrNull(STOP_TIMEOUT_MS) { send(target, start = false) }
                }
            }
        }
    }

    /** Asks again while no values arrive, and drops a value that isn't followed by a newer one. */
    private fun readings(target: Condition.Ready, startedAt: Instant): Flow<State> = flow {
        val settling = HeartRateSettling()
        val readings = aapManager.allStates
            .map { it[target.address]?.takeIf { state -> state.sessionId == target.sessionId }?.heartRate }
            .distinctUntilChanged()
            .map<AapPodState.HeartRateReading?, State> { reading ->
                // A reading from an earlier measurement of this session stays in the state.
                if (reading == null || reading.receivedAt < startedAt) State.Measuring
                else if (!settling.isSettled(reading.bpm, reading.receivedAt)) State.Measuring
                else State.Reading(reading.bpm, reading.receivedAt)
            }
            .transformLatest { state ->
                emit(state)
                if (state is State.Reading) {
                    delay(STALE_MS)
                    emit(State.Measuring)
                }
                while (true) {
                    delay(RETRY_MS)
                    log(TAG, WARN) { "No heart rate from ${target.address}, asking again" }
                    enableSensor(target)
                    send(target, start = true)
                }
            }
        emitAll(readings)
    }

    private suspend fun enableSensor(target: Condition.Ready) =
        send(target, AapCommand.SetHeartRateMonitor(enabled = true))

    private suspend fun send(target: Condition.Ready, start: Boolean) {
        log(TAG, INFO) { "Heart rate stream on ${target.address}: start=$start" }
        send(target, AapCommand.HeartRateStream(target.serviceId, nextSequence(), start))
    }

    private suspend fun send(target: Condition.Ready, command: AapCommand) {
        try {
            aapManager.sendCommand(target.address, command, expectedSessionId = target.sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log(TAG, WARN) { "$command failed: $e" }
        }
    }

    private fun nextSequence(): Int = sequence.updateAndGet { if (it >= MAX_SEQUENCE) 1 else it + 1 }

    companion object {
        private val TAG = logTag("Monitor", "HeartRate")
        internal const val STALE_MS = 5_000L
        internal const val RETRY_MS = 10_000L
        private const val STOP_TIMEOUT_MS = 2_000L
        private const val MAX_SEQUENCE = 1_000_000
    }
}
