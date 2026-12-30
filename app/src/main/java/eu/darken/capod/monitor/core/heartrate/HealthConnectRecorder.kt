package eu.darken.capod.monitor.core.heartrate

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.InsertRecordsResponse
import android.health.connect.datatypes.Device
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.Metadata
import android.os.Build
import android.os.OutcomeReceiver
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.common.coroutine.AppScope
import eu.darken.capod.common.datastore.value
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.main.core.GeneralSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/** Saves heart rates to Health Connect, where Samsung Health and others can read them. Off until the user wants it. */
@Singleton
class HealthConnectRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val appScope: CoroutineScope,
    private val generalSettings: GeneralSettings,
) {

    private val pending = sortedMapOf<Instant, Int>()

    /** Part of the system since Android 14, before that it would need a separate app and library. */
    @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                context.getSystemService(HealthConnectManager::class.java) != null

    val hasPermission: Boolean
        get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** The same reading can come from more than one measurement. */
    fun add(bpm: Int, at: Instant) {
        if (!isSupported) return
        val isFirst = synchronized(pending) {
            pending[at] = bpm
            pending.size == 1
        }
        // One record a minute instead of one a second, and the rest once measuring ends.
        if (isFirst) appScope.launch {
            delay(BATCH_MS)
            save(synchronized(pending) { pending.toList().also { pending.clear() } })
        }
    }

    private suspend fun save(readings: List<Pair<Instant, Int>>) {
        if (!isSupported || readings.isEmpty() || !generalSettings.isHealthConnectEnabled.value()) return
        if (!hasPermission) {
            log(TAG, WARN) { "Not allowed to save ${readings.size} heart rates" }
            return
        }
        try {
            val error = insert(readings)
            log(TAG, if (error == null) INFO else WARN) { "Saved ${readings.size} heart rates, error=$error" }
        } catch (e: RuntimeException) {
            log(TAG, WARN) { "Can't save heart rates: ${e.message}" }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun insert(readings: List<Pair<Instant, Int>>): HealthConnectException? {
        val metadata = Metadata.Builder()
            .setRecordingMethod(Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED)
            .setDevice(Device.Builder().setManufacturer("Apple").setModel("AirPods").build())
            .build()
        val record = HeartRateRecord.Builder(
            metadata,
            readings.first().first,
            // Has to end after it starts, even with a single reading.
            readings.last().first.plusMillis(1),
            readings.map { (at, bpm) -> HeartRateRecord.HeartRateSample(bpm.toLong(), at) },
        ).build()
        return suspendCancellableCoroutine { cont ->
            context.getSystemService(HealthConnectManager::class.java).insertRecords(
                listOf(record),
                Dispatchers.Default.asExecutor(),
                object : OutcomeReceiver<InsertRecordsResponse, HealthConnectException> {
                    override fun onResult(result: InsertRecordsResponse) = cont.resume(null)
                    override fun onError(error: HealthConnectException) = cont.resume(error)
                },
            )
        }
    }

    companion object {
        private val TAG = logTag("Monitor", "HeartRate", "HealthConnect")
        const val PERMISSION = "android.permission.health.WRITE_HEART_RATE"
        internal const val BATCH_MS = 60_000L
    }
}
