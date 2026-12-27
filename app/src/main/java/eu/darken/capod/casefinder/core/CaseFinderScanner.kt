package eu.darken.capod.casefinder.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import dagger.Reusable
import eu.darken.capod.common.TimeSource
import eu.darken.capod.common.bluetooth.BluetoothAddress
import eu.darken.capod.common.bluetooth.BluetoothManager2
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.pods.core.apple.ble.protocol.ContinuityProtocol
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject

/**
 * Looks for the broadcasts a charging case sends by itself. Separate from
 * [eu.darken.capod.common.bluetooth.BleScanner] because that one only keeps the pods' status frames
 * and drops whether a broadcast is connectable.
 */
@Reusable
class CaseFinderScanner @Inject constructor(
    private val bluetoothManager: BluetoothManager2,
    private val timeSource: TimeSource,
) {

    data class Sighting(
        val device: BluetoothDevice,
        val rssi: Int,
        val isConnectable: Boolean,
        val seenAtElapsed: Long,
        val advertisedServices: List<String>,
        val target: Target,
    ) {
        val address: BluetoothAddress get() = device.address
    }

    sealed interface Target {
        /** A case broadcast one of the profile keys decrypts. */
        data class OwnCase(val beacon: CaseBeacon) : Target

        /** A case broadcast no profile key decrypts: somebody else's case, or a missing key. */
        data object ForeignCase : Target

        data class FindMy(val beacon: FindMyBeacon) : Target
    }

    @SuppressLint("MissingPermission")
    fun scan(
        keys: Collection<CaseKey>,
        census: BroadcastCensus,
        useFilter: Boolean = true,
    ): Flow<Sighting> = callbackFlow {
        val scanner = bluetoothManager.scanner ?: throw IllegalStateException("Bluetooth is off or unavailable")

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                result.toSighting(keys, census)?.let { trySend(it) }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { result -> result.toSighting(keys, census)?.let { trySend(it) } }
            }

            override fun onScanFailed(errorCode: Int) {
                log(TAG, WARN) { "onScanFailed(errorCode=$errorCode)" }
                close(IllegalStateException("Bluetooth scan failed (error $errorCode)"))
            }
        }

        // Company id plus a one byte pattern that matches anything: the frame type must stay open,
        // and a filter with data and mask is the shape the pods' scan is known to work with.
        val filters = when {
            useFilter -> listOf(
                ScanFilter.Builder()
                    .setManufacturerData(ContinuityProtocol.APPLE_COMPANY_IDENTIFIER, byteArrayOf(0), byteArrayOf(0))
                    .build()
            )

            else -> emptyList()
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setReportDelay(0L)
            .build()

        log(TAG, INFO) { "Starting case scan (keys=${keys.size}, filtered=$useFilter)" }
        scanner.startScan(filters, settings, callback)

        awaitClose {
            try {
                scanner.stopScan(callback)
            } catch (e: Exception) {
                log(TAG, WARN) { "stopScan() failed: ${e.message}" }
            }
            log(TAG, INFO) { "Case scan stopped" }
        }
    }.buffer(capacity = SIGHTING_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private fun ScanResult.toSighting(keys: Collection<CaseKey>, census: BroadcastCensus): Sighting? {
        val record = scanRecord ?: return null
        val data = record.getManufacturerSpecificData(ContinuityProtocol.APPLE_COMPANY_IDENTIFIER) ?: return null
        census.record(data, rssi, isConnectable)

        val target: Target = AppleBeaconParser.case(data, keys)?.let { Target.OwnCase(it) }
            ?: Target.ForeignCase.takeIf { AppleBeaconParser.hasCaseFrame(data) }
            ?: AppleBeaconParser.findMy(data)
                ?.takeIf { it.deviceType in FIND_MY_TYPES }
                ?.let { Target.FindMy(it) }
            ?: return null

        return Sighting(
            device = device,
            rssi = rssi,
            isConnectable = isConnectable,
            seenAtElapsed = timeSource.elapsedRealtime(),
            advertisedServices = record.serviceUuids?.map { it.uuid.toString() } ?: emptyList(),
            target = target,
        )
    }

    companion object {
        private const val SIGHTING_BUFFER = 256

        // AirGuard finds AirPods under both types, see its DeviceSubTypeDetector.
        private val FIND_MY_TYPES = setOf(FindMyBeacon.DeviceType.AIRPODS, FindMyBeacon.DeviceType.ACCESSORY)
        private val TAG = logTag("CaseFinder", "Scanner")
    }
}
