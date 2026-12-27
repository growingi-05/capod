package eu.darken.capod.common.livelisten

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.R
import eu.darken.capod.common.BuildConfigWrap
import eu.darken.capod.common.notifications.PendingIntentCompat
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.asLog
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.hasApiLevel
import eu.darken.capod.main.core.GeneralSettings
import eu.darken.capod.main.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Plays the phone's microphone on Bluetooth headphones until the user stops it or the headphones disconnect. */
@AndroidEntryPoint
class LiveListenService : Service() {

    @Inject lateinit var dispatcherProvider: DispatcherProvider
    @Inject lateinit var audioManager: AudioManager
    @Inject lateinit var notificationManager: NotificationManager
    @Inject lateinit var generalSettings: GeneralSettings
    @Inject lateinit var liveListen: LiveListen

    private val scope by lazy { CoroutineScope(SupervisorJob() + dispatcherProvider.IO) }
    private var isStarted = false

    private val focusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(PLAYBACK_ATTRIBUTES)
            .setOnAudioFocusChangeListener { change ->
                // Includes a temporary loss: during a call the microphone must not keep playing.
                val isLoss = change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                if (isLoss) stop("audio focus lost ($change)")
            }
            .build()
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = stop("output becomes the speaker")
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (findHeadphones() == null) stop("headphones disconnected", LiveListen.Status.NO_HEADPHONES)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stop("requested by user")
            return START_NOT_STICKY
        }
        if (isStarted) return START_NOT_STICKY
        try {
            if (hasApiLevel(30)) {
                startForeground(NOTIFICATION_ID, createNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, createNotification())
            }
        } catch (e: Exception) {
            // Without microphone access or from the background the system refuses with different exceptions.
            log(TAG, WARN) { "Not allowed to start: ${e.asLog()}" }
            stop("not allowed to start", LiveListen.Status.FAILED)
            return START_NOT_STICKY
        }

        val headphones = findHeadphones()
        when {
            headphones == null -> stop("no headphones", LiveListen.Status.NO_HEADPHONES)
            audioManager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED ->
                stop("audio focus denied", LiveListen.Status.FAILED)

            else -> start(headphones)
        }
        return START_NOT_STICKY
    }

    private fun start(headphones: AudioDeviceInfo) {
        log(TAG, INFO) { "Starting on ${headphones.type}" }
        isStarted = true
        ContextCompat.registerReceiver(
            this,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        audioManager.registerAudioDeviceCallback(deviceCallback, null)
        liveListen.update(LiveListen.Status.RUNNING)
        scope.launch {
            try {
                relay(headphones)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log(TAG, WARN) { "Relay failed: ${e.asLog()}" }
                stop("relay failed", LiveListen.Status.FAILED)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun relay(headphones: AudioDeviceInfo) {
        check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val gain = generalSettings.liveListenGain.flow
            .stateIn(scope, SharingStarted.Eagerly, generalSettings.liveListenGain.flow.first())

        val recordFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val playFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val recordBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val playBytes = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        check(recordBytes > 0 && playBytes > 0) { "Unsupported format: $recordBytes, $playBytes" }

        val record = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(recordFormat)
            .setBufferSizeInBytes(recordBytes * 2)
            .build()
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(PLAYBACK_ATTRIBUTES)
                .setAudioFormat(playFormat)
                .setBufferSizeInBytes(playBytes)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            record.release()
            throw e
        }
        try {
            // The headphones' own microphone would switch them to call quality.
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
                ?.let { record.setPreferredDevice(it) }
            track.setPreferredDevice(headphones)
            record.startRecording()
            track.play()

            val samples = ShortArray(FRAME_SAMPLES)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = record.read(samples, 0, samples.size)
                check(count >= 0) { "Recording failed: $count" }
                val output = track.routedDevice
                if (output != null && output.type !in HEADPHONE_TYPES) {
                    stop("playing on device type ${output.type}", LiveListen.Status.NO_HEADPHONES)
                    return
                }
                LiveListen.amplify(samples, count, gain.value)
                val written = track.write(samples, 0, count)
                check(written >= 0) { "Playback failed: $written" }
            }
        } finally {
            record.release()
            track.release()
        }
    }

    private fun findHeadphones(): AudioDeviceInfo? =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in HEADPHONE_TYPES }

    private fun stop(reason: String, status: LiveListen.Status = LiveListen.Status.OFF) {
        log(TAG, INFO) { "Stopping: $reason" }
        liveListen.update(status)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        if (isStarted) {
            unregisterReceiver(noisyReceiver)
            audioManager.unregisterAudioDeviceCallback(deviceCallback)
        }
        audioManager.abandonAudioFocusRequest(focusRequest)
        if (liveListen.status.value == LiveListen.Status.RUNNING) liveListen.update(LiveListen.Status.OFF)
        super.onDestroy()
    }

    private fun createNotification(): Notification {
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.live_listen_title), NotificationManager.IMPORTANCE_LOW)
        )
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntentCompat.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 0, stopIntent(this), PendingIntentCompat.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_baseline_hearing_24)
            .setContentTitle(getString(R.string.live_listen_title))
            .setContentText(getString(R.string.live_listen_status_running))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(0, getString(R.string.live_listen_stop_action), stopIntent)
            .build()
    }

    companion object {
        private val TAG = logTag("LiveListen", "Service")
        private val CHANNEL_ID = "${BuildConfigWrap.APPLICATION_ID}.notification.channel.livelisten"
        private const val NOTIFICATION_ID = 20
        private const val ACTION_STOP = "eu.darken.capod.livelisten.STOP"
        private const val SAMPLE_RATE = 48_000
        private const val FRAME_SAMPLES = SAMPLE_RATE / 100

        private val HEADPHONE_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        private val PLAYBACK_ATTRIBUTES = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        fun startIntent(context: Context) = Intent(context, LiveListenService::class.java)

        fun stopIntent(context: Context) = Intent(context, LiveListenService::class.java).setAction(ACTION_STOP)
    }
}
