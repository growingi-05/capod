package eu.darken.capod.casefinder.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import dagger.Reusable
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.common.bluetooth.redactedForLogs
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.toHex
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import javax.inject.Inject

/**
 * Connects to a broadcasting accessory, lists what it offers and asks it to play its finding sound
 * through one of the services that are open to anybody nearby. Nothing else is ever written.
 */
@Reusable
class CaseSoundProbe @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatcherProvider: DispatcherProvider,
) {

    enum class Protocol(
        val label: String,
        val serviceUuid: UUID,
        val characteristicUuid: UUID,
        val start: ByteArray,
        /** Null when the accessory ends the sound by itself and drops the link. */
        val stop: ByteArray?,
    ) {
        /** "Detecting Unwanted Location Trackers", the cross-vendor standard. */
        DULT(
            label = "DULT",
            serviceUuid = UUID.fromString("15190001-12F4-C226-88ED-2AC5579F2A85"),
            characteristicUuid = UUID.fromString("8E0C0001-1D68-FB92-BF61-48377421680E"),
            start = byteArrayOf(0x00, 0x03),
            stop = byteArrayOf(0x01, 0x03),
        ),

        /** Non-owner control point of Apple's Find My accessory service. */
        FIND_MY(
            label = "Find My (FD44)",
            serviceUuid = UUID.fromString("0000FD44-0000-1000-8000-00805F9B34FB"),
            characteristicUuid = UUID.fromString("4F860003-943B-49EF-BED4-2F730304427A"),
            start = byteArrayOf(0x01, 0x00, 0x03),
            stop = byteArrayOf(0x01, 0x01, 0x03),
        ),

        /** First generation AirTag. */
        AIRTAG(
            label = "AirTag",
            serviceUuid = UUID.fromString("7DFC9000-7D1C-4951-86AA-8D9728F8D66C"),
            characteristicUuid = UUID.fromString("7DFC9001-7D1C-4951-86AA-8D9728F8D66C"),
            start = byteArrayOf(0xAF.toByte()),
            stop = null,
        ),
        ;

        fun matchesService(uuid: UUID): Boolean = when (this) {
            FIND_MY -> uuid == serviceUuid || uuid.toString().contains("fd44", ignoreCase = true)
            else -> uuid == serviceUuid
        }
    }

    enum class Phase { CONNECTING, DISCOVERING, STARTING, PLAYING }

    enum class Outcome {
        /** The accessory accepted the request. Whether a speaker actually sounded can't be observed. */
        PLAYED,

        /** A sound service exists, but it refused, typically because the accessory is not separated. */
        REJECTED,

        /** Connected, but none of the known sound services is offered. */
        NO_SOUND_SERVICE,
        CONNECT_FAILED,
        FAILED,
    }

    sealed interface Event {
        data class Log(val line: String) : Event
        data class Progress(val phase: Phase) : Event
        data class Finished(val outcome: Outcome) : Event
    }

    @SuppressLint("MissingPermission")
    fun run(
        device: BluetoothDevice,
        order: List<Protocol>,
        isConnectable: Boolean = true,
    ): Flow<Event> = channelFlow {
        val events = Channel<GattEvent>(Channel.UNLIMITED)
        var gatt: BluetoothGatt? = null
        var connected = false
        var playing: Pair<Protocol, BluetoothGattCharacteristic>? = null

        suspend fun note(line: String) {
            log(TAG, INFO) { line }
            send(Event.Log(line))
        }

        // Responses that arrived while a step waited for its acknowledgement.
        val stash = mutableListOf<GattEvent.Notification>()

        /** Logs notifications for [windowMs], or until [until] matches. False if the link dropped. */
        suspend fun listen(windowMs: Long, until: (SoundResponse.Parsed?) -> Boolean): Boolean {
            suspend fun handle(notification: GattEvent.Notification): Boolean {
                val parsed = SoundResponse.parse(notification.value)
                note("Notification ${notification.value.toHex()}${parsed?.let { " (${it.label})" } ?: ""}")
                return until(parsed)
            }

            while (stash.isNotEmpty()) {
                if (handle(stash.removeAt(0))) return true
            }

            var linkAlive = true
            withTimeoutOrNull(windowMs) {
                var done = false
                while (!done) {
                    val event = events.receive()
                    if (event is GattEvent.Notification) {
                        done = handle(event)
                    } else if (event is GattEvent.Connection && event.isDisconnect) {
                        note("Link closed by the accessory (status=${event.status})")
                        linkAlive = false
                        done = true
                    }
                }
            }
            return linkAlive
        }

        try {
            send(Event.Progress(Phase.CONNECTING))
            note("Connecting to ${device.address.redactedForLogs()}")
            if (!isConnectable) note("The broadcast says it can't be connected to, trying anyway")
            val connectTimeout = if (isConnectable) CONNECT_TIMEOUT_MS else CONNECT_TIMEOUT_UNLIKELY_MS
            val link = device.connectLe(Callback(events))
            if (link == null) {
                note("connectGatt() returned null")
                send(Event.Finished(Outcome.CONNECT_FAILED))
                return@channelFlow
            }
            gatt = link

            val connection = events.await<GattEvent.Connection>(connectTimeout)
            if (connection == null) {
                note("No connection within ${connectTimeout / 1000}s")
                send(Event.Finished(Outcome.CONNECT_FAILED))
                return@channelFlow
            }
            val isUp = connection.status == BluetoothGatt.GATT_SUCCESS &&
                connection.newState == BluetoothProfile.STATE_CONNECTED
            if (!isUp) {
                note("Connection failed (status=${connection.status}, state=${connection.newState})")
                send(Event.Finished(Outcome.CONNECT_FAILED))
                return@channelFlow
            }
            connected = true
            note("Connected")

            send(Event.Progress(Phase.DISCOVERING))
            if (!link.discoverServices()) {
                note("discoverServices() was refused")
                send(Event.Finished(Outcome.FAILED))
                return@channelFlow
            }
            val discovery = events.await<GattEvent.ServicesDiscovered>(DISCOVERY_TIMEOUT_MS)
            if (discovery == null || discovery.status != BluetoothGatt.GATT_SUCCESS) {
                note("Service discovery failed (status=${discovery?.status ?: "timeout"})")
                send(Event.Finished(Outcome.FAILED))
                return@channelFlow
            }

            note("Services: ${link.services.size}")
            link.services.forEach { service ->
                note("Service ${service.uuid}")
                service.characteristics.forEach { characteristic ->
                    note("  Characteristic ${characteristic.uuid} [${characteristic.describeProperties()}]")
                }
            }

            val modelName = link.services
                .firstOrNull { it.uuid == ACCESSORY_INFO_SERVICE }
                ?.getCharacteristic(ACCESSORY_INFO_MODEL_NAME)
            if (modelName != null && link.readCharacteristic(modelName)) {
                val read = events.await<GattEvent.CharacteristicRead>(WRITE_TIMEOUT_MS)
                when {
                    read == null -> note("Model name: no answer")
                    read.status != BluetoothGatt.GATT_SUCCESS -> note("Model name: status=${read.status}")
                    else -> note("Model name: ${String(read.value, Charsets.UTF_8).trim()}")
                }
            }

            val candidates = order.mapNotNull { protocol ->
                link.services
                    .filter { protocol.matchesService(it.uuid) }
                    .firstNotNullOfOrNull { it.getCharacteristic(protocol.characteristicUuid) }
                    ?.let { protocol to it }
            }
            if (candidates.isEmpty()) {
                note("None of the known sound services is offered")
                send(Event.Finished(Outcome.NO_SOUND_SERVICE))
                return@channelFlow
            }

            send(Event.Progress(Phase.STARTING))
            for ((protocol, characteristic) in candidates) {
                note("Trying ${protocol.label}")

                if (protocol.stop != null) {
                    link.setCharacteristicNotification(characteristic, true)
                    val cccd = characteristic.getDescriptor(CCCD)
                    if (cccd == null) {
                        note("No client configuration descriptor, continuing without responses")
                    } else {
                        val indicate = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
                        val value = when {
                            indicate -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                            else -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        }
                        if (link.writeConfig(cccd, value)) {
                            val ack = events.await<GattEvent.DescriptorWritten>(WRITE_TIMEOUT_MS, stash)
                            note("Subscribed to responses (status=${ack?.status ?: "timeout"})")
                        } else {
                            note("Subscribing was refused")
                        }
                    }
                }

                if (!link.write(characteristic, protocol.start)) {
                    note("Start request was refused before sending")
                    continue
                }
                val ack = events.await<GattEvent.CharacteristicWritten>(WRITE_TIMEOUT_MS, stash)
                if (ack == null) {
                    note("Start request got no answer")
                    continue
                }
                if (ack.status != BluetoothGatt.GATT_SUCCESS) {
                    note("Start request failed (status=${ack.status})")
                    continue
                }
                note("Start request ${protocol.start.toHex()} written")
                playing = protocol to characteristic

                var refusal: SoundResponse.Parsed.CommandResponse? = null
                val aliveAfterStart = when (protocol.stop) {
                    null -> true
                    else -> listen(RESPONSE_WINDOW_MS) { parsed ->
                        when {
                            parsed !is SoundResponse.Parsed.CommandResponse -> false
                            parsed.isSuccess -> true
                            else -> {
                                refusal = parsed
                                true
                            }
                        }
                    }
                }
                if (refusal != null) {
                    note("Refused by the accessory: ${refusal?.statusLabel}")
                    playing = null
                    continue
                }
                if (!aliveAfterStart) {
                    // Only a first generation AirTag ends a session by dropping the link, and it has no stop request.
                    connected = false
                    playing = null
                    note("Link dropped right after the start request")
                    send(Event.Finished(Outcome.FAILED))
                    return@channelFlow
                }

                send(Event.Progress(Phase.PLAYING))
                if (!listen(SOUND_DURATION_MS) { it is SoundResponse.Parsed.SoundCompleted }) connected = false

                val stop = protocol.stop
                if (stop != null && connected) {
                    if (link.write(characteristic, stop)) {
                        val stopAck = events.await<GattEvent.CharacteristicWritten>(WRITE_TIMEOUT_MS)
                        note("Stop request written (status=${stopAck?.status ?: "timeout"})")
                    }
                }
                playing = null
                send(Event.Finished(Outcome.PLAYED))
                return@channelFlow
            }

            note("Every offered sound service refused")
            send(Event.Finished(Outcome.REJECTED))
        } catch (e: LinkLost) {
            connected = false
            note("Link lost (status=${e.status})")
            send(Event.Finished(if (playing != null) Outcome.PLAYED else Outcome.FAILED))
        } catch (e: SecurityException) {
            note("Bluetooth permission is missing: ${e.message}")
            send(Event.Finished(Outcome.FAILED))
        } finally {
            withContext(NonCancellable) {
                val link = gatt ?: return@withContext
                val active = playing
                val stop = active?.first?.stop
                if (active != null && stop != null && connected) {
                    // Cancelled while the sound plays: ask for silence before leaving.
                    runCatching { link.write(active.second, stop) }
                    delay(STOP_GRACE_MS)
                }
                runCatching { link.disconnect() }
                if (connected) {
                    // Closing right away can keep the link up until its supervision timeout.
                    withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                        var closed = false
                        while (!closed) {
                            val event = events.receive()
                            closed = event is GattEvent.Connection && event.isDisconnect
                        }
                    }
                }
                runCatching { link.close() }
                events.close()
            }
        }
    }.flowOn(dispatcherProvider.IO)

    private class LinkLost(val status: Int) : Exception()

    private sealed interface GattEvent {
        data class Connection(val status: Int, val newState: Int) : GattEvent {
            val isDisconnect: Boolean get() = newState == BluetoothProfile.STATE_DISCONNECTED
        }
        data class ServicesDiscovered(val status: Int) : GattEvent
        data class DescriptorWritten(val status: Int) : GattEvent
        data class CharacteristicWritten(val status: Int) : GattEvent
        class CharacteristicRead(val status: Int, val value: ByteArray) : GattEvent
        class Notification(val value: ByteArray) : GattEvent
    }

    private class Callback(private val events: SendChannel<GattEvent>) : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            events.trySend(GattEvent.Connection(status, newState))
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            events.trySend(GattEvent.ServicesDiscovered(status))
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            events.trySend(GattEvent.DescriptorWritten(status))
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            events.trySend(GattEvent.CharacteristicWritten(status))
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            events.trySend(GattEvent.CharacteristicRead(status, value))
        }

        // Android 12 and older only know the variants that leave the value on the characteristic.
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            events.trySend(GattEvent.CharacteristicRead(status, characteristic.value ?: ByteArray(0)))
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            events.trySend(GattEvent.Notification(value))
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            events.trySend(GattEvent.Notification(characteristic.value ?: ByteArray(0)))
        }
    }

    /**
     * Next event of type [T], null on timeout. Notifications arriving in between go to [stash].
     *
     * @throws LinkLost if the link drops while waiting for anything but a connection event
     */
    private suspend inline fun <reified T : GattEvent> ReceiveChannel<GattEvent>.await(
        timeoutMs: Long,
        stash: MutableList<GattEvent.Notification>? = null,
    ): T? = withTimeoutOrNull(timeoutMs) {
        var match: T? = null
        while (match == null) {
            val event = receive()
            when {
                event is T -> match = event
                event is GattEvent.Connection && event.isDisconnect -> throw LinkLost(event.status)

                event is GattEvent.Notification -> stash?.add(event)
            }
        }
        match
    }

    // The replacement that takes connection settings only exists from Android 17 on.
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.connectLe(callback: BluetoothGattCallback): BluetoothGatt? =
        connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)

    @SuppressLint("MissingPermission")
    private fun BluetoothGatt.write(characteristic: BluetoothGattCharacteristic, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val result = writeCharacteristic(characteristic, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
            result == BluetoothStatusCodes.SUCCESS
        } else {
            writeLegacy(characteristic, value)
        }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun BluetoothGatt.writeLegacy(
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean {
        characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        characteristic.value = value
        return writeCharacteristic(characteristic)
    }

    @SuppressLint("MissingPermission")
    private fun BluetoothGatt.writeConfig(descriptor: BluetoothGattDescriptor, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            writeConfigLegacy(descriptor, value)
        }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun BluetoothGatt.writeConfigLegacy(descriptor: BluetoothGattDescriptor, value: ByteArray): Boolean {
        descriptor.value = value
        return writeDescriptor(descriptor)
    }

    private fun BluetoothGattCharacteristic.describeProperties(): String = buildList {
        if (properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("read")
        if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("write")
        if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("write-no-response")
        if (properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("notify")
        if (properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("indicate")
    }.joinToString(",")

    companion object {
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val CONNECT_TIMEOUT_UNLIKELY_MS = 8_000L
        private const val DISCOVERY_TIMEOUT_MS = 15_000L
        private const val WRITE_TIMEOUT_MS = 5_000L
        private const val RESPONSE_WINDOW_MS = 1_500L
        private const val SOUND_DURATION_MS = 12_000L
        private const val STOP_GRACE_MS = 300L
        private const val DISCONNECT_TIMEOUT_MS = 1_500L

        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
        private val ACCESSORY_INFO_SERVICE = UUID.fromString("87290102-3C51-43B1-A1A9-11B9DC38478B")
        private val ACCESSORY_INFO_MODEL_NAME = UUID.fromString("6AA50003-6352-4D57-A7B4-003A416FBB0B")

        private val TAG = logTag("CaseFinder", "SoundProbe")
    }
}

/**
 * What a sound service answers. DULT sends the bare little-endian opcode, Find My accessories put a
 * one-byte fragment header in front of it.
 */
object SoundResponse {

    sealed interface Parsed {
        val label: String

        data class CommandResponse(val command: Int, val status: Int) : Parsed {
            override val label: String
                get() = "answer to 0x${command.toString(16).uppercase().padStart(4, '0')}: $statusLabel"
            val isSuccess: Boolean get() = status == STATUS_SUCCESS
            val statusLabel: String
                get() = when (status) {
                    STATUS_SUCCESS -> "success"
                    0x0001 -> "invalid state"
                    0x0002 -> "invalid configuration"
                    0x0003 -> "invalid length"
                    0x0004 -> "invalid parameter"
                    0xFFFF -> "invalid command"
                    else -> "status $status"
                }
        }

        data object SoundCompleted : Parsed {
            override val label: String get() = "sound completed"
        }
    }

    fun parse(value: ByteArray): Parsed? {
        for (offset in 0..1) {
            if (value.size < offset + 2) continue
            when (value.le16(offset)) {
                OPCODE_COMMAND_RESPONSE -> if (value.size >= offset + 6) {
                    return Parsed.CommandResponse(command = value.le16(offset + 2), status = value.le16(offset + 4))
                }

                OPCODE_SOUND_COMPLETED -> return Parsed.SoundCompleted
            }
        }
        return null
    }

    private fun ByteArray.le16(offset: Int): Int =
        (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)

    private const val OPCODE_COMMAND_RESPONSE = 0x0302
    private const val OPCODE_SOUND_COMPLETED = 0x0303
    private const val STATUS_SUCCESS = 0x0000
}
