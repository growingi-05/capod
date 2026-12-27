package eu.darken.capod.monitor.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.R
import eu.darken.capod.common.BuildConfigWrap
import eu.darken.capod.common.debug.logging.Logging.Priority.VERBOSE
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.notifications.PendingIntentCompat
import eu.darken.capod.main.ui.MainActivity
import eu.darken.capod.main.ui.quickpanel.QuickPanelActivity
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.monitor.core.battery.BatteryEstimate
import eu.darken.capod.monitor.core.battery.displayMinutes
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor
import eu.darken.capod.pods.core.apple.PodModel
import eu.darken.capod.pods.core.apple.ble.formatBatteryDurationShort
import eu.darken.capod.pods.core.apple.ble.formatBatteryPercent
import eu.darken.capod.pods.core.apple.ble.isKnownBattery
import javax.inject.Inject
import kotlin.math.roundToInt


class MonitorNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
    notificationManager: NotificationManager,
    private val notificationViewFactory: MonitorNotificationViewFactory
) {

    private val openPi: PendingIntent

    private val panelPi: PendingIntent by lazy {
        PendingIntent.getActivity(
            context,
            PANEL_PENDING_INTENT_REQUEST_CODE,
            QuickPanelActivity.intent(context),
            PendingIntentCompat.FLAG_IMMUTABLE,
        )
    }

    private var cachedBatteryIcon: Pair<Int, IconCompat>? = null

    init {
        ensureChannel(context)
        NotificationChannel(
            NOTIFICATION_CHANNEL_ID_CONNECTED,
            context.getString(R.string.notification_channel_device_status_connected_label),
            NotificationManager.IMPORTANCE_LOW
        ).run { notificationManager.createNotificationChannel(this) }

        openPi = PendingIntent.getActivity(
            context,
            PENDING_INTENT_REQUEST_CODE,
            Intent(context, MainActivity::class.java),
            PendingIntentCompat.FLAG_IMMUTABLE
        )
    }

    private fun baseBuilder(channelId: String): NotificationCompat.Builder =
        NotificationCompat.Builder(context, channelId).apply {
            setContentIntent(openPi)
            priority = NotificationCompat.PRIORITY_LOW
            setSmallIcon(R.drawable.device_earbuds_generic_both)
            setOngoing(true)
        }

    private fun getBuilder(
        device: PodDevice?,
        channelId: String,
        estimate: BatteryEstimate? = null,
        showHint: Boolean = false,
        showBatteryInStatusBar: Boolean = false,
    ): NotificationCompat.Builder {
        if (device == null) {
            return baseBuilder(channelId).apply {
                if (showHint) {
                    setStyle(
                        NotificationCompat.BigTextStyle()
                            .bigText(context.getString(R.string.monitor_notification_extra_enabled_hint))
                    )
                } else {
                    setStyle(NotificationCompat.BigTextStyle())
                }
                setContentTitle(context.getString(R.string.pods_none_label_short))
                setSubText(context.getString(R.string.app_name))
            }
        }

        return baseBuilder(channelId).apply {

            val stateText = stateText(device)

            val batteryText = when {
                device.hasDualPods -> {
                    val left = formatBatteryPercent(context, device.batteryLeft)
                    val right = formatBatteryPercent(context, device.batteryRight)
                    if (device.hasCase) {
                        val case = formatBatteryPercent(context, device.batteryCase)
                        "$left $case $right"
                    } else {
                        "$left $right"
                    }
                }

                device.model != PodModel.UNKNOWN -> {
                    val headset = formatBatteryPercent(context, device.batteryHeadset)
                    if (device.hasCase) {
                        val case = formatBatteryPercent(context, device.batteryCase)
                        "$headset $case"
                    } else {
                        headset
                    }
                }

                else -> "?"
            }

            setStyle(NotificationCompat.DecoratedCustomViewStyle())
            setCustomContentView(notificationViewFactory.createContentView(device))
            setCustomBigContentView(notificationViewFactory.createBigContentView(device, estimate))
            setContentTitle("$batteryText ~ $stateText")
            setSubText(device.notificationHeaderName(context))
            val batteryIcon = if (showBatteryInStatusBar) {
                device.statusBarBatteryPercent()?.let { batteryIcon(it) }
            } else {
                null
            }
            batteryIcon?.let { setSmallIcon(it) }
            // Shown by lock screens that hide notification content, instead of only the app name.
            // Plain text only: app containers don't rewrite custom views nested in the
            // public version, and the system then crashes the app when it can't inflate them.
            setPublicVersion(
                baseBuilder(channelId).apply {
                    setContentTitle("$batteryText ~ $stateText")
                    batteryIcon?.let { setSmallIcon(it) }
                }.build()
            )
            log(TAG, VERBOSE) { "updatingNotification(): $device" }
        }
    }

    private fun stateText(device: PodDevice): String = when {
        device.isHeadsetBeingCharged == true -> {
            context.getString(R.string.pods_charging_label)
        }

        device.hasEarDetection -> {
            if (device.isBeingWorn == true) context.getString(R.string.headset_being_worn_label)
            else context.getString(R.string.headset_not_being_worn_label)
        }

        device.hasCase && device.isCaseCharging == true -> {
            context.getString(R.string.pods_charging_label)
        }

        else -> context.getString(R.string.pods_case_unknown_state)
    }

    /**
     * Shows the battery and heart rate in the status bar, on the lock screen and in Samsung's Now Bar. The system
     * only promotes its own templates there, so this can't use the custom views of the regular notification.
     */
    @RequiresApi(37)
    private fun createLiveUpdate(
        device: PodDevice,
        estimate: BatteryEstimate?,
        heartRate: HeartRateMonitor.State?,
    ): Notification? {
        val metrics = device.liveMetrics((heartRate as? HeartRateMonitor.State.Reading)?.bpm)
        val critical = metrics.criticalMetric() ?: return null
        val minutesLeft = listOfNotNull(
            estimate?.left?.displayMinutes(device.isLeftPodCharging == true),
            estimate?.right?.displayMinutes(device.isRightPodCharging == true),
            estimate?.headset?.displayMinutes(device.isHeadsetBeingCharged == true),
        ).minOrNull()
        val title = listOfNotNull(
            stateText(device),
            minutesLeft?.let { formatBatteryDurationShort(context, it) },
            context.getString(R.string.heart_rate_measuring_short).takeIf { heartRate == HeartRateMonitor.State.Measuring },
        ).joinToString(" · ")
        val percentUnit = "%"

        fun builder() = Notification.Builder(context, NOTIFICATION_CHANNEL_ID).apply {
            setContentIntent(openPi)
            setSmallIcon(
                if (critical.kind == LiveMetric.Kind.HEART_RATE) R.drawable.ic_tile_heart_rate
                else R.drawable.device_earbuds_generic_both
            )
            setOngoing(true)
            setOnlyAlertOnce(true)
            setContentTitle(title)
            setStyle(
                Notification.MetricStyle().apply {
                    metrics.forEach { metric ->
                        val unit = if (metric.kind == LiveMetric.Kind.HEART_RATE) {
                            context.getString(R.string.heart_rate_unit_bpm)
                        } else {
                            percentUnit
                        }
                        addMetric(
                            Notification.Metric(
                                Notification.Metric.FixedInt(metric.value, unit),
                                context.getString(metric.kind.labelRes),
                            )
                        )
                    }
                    setCriticalMetric(metrics.indexOf(critical))
                }
            )
            setShortCriticalText(
                if (critical.kind == LiveMetric.Kind.HEART_RATE) critical.value.toString()
                else "${critical.value}$percentUnit"
            )
            addExtras(Bundle().apply { putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        }

        return builder().apply {
            setSubText(device.notificationHeaderName(context))
            addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_anc_on),
                    context.getString(R.string.quick_panel_open_action),
                    panelPi,
                ).build()
            )
            setPublicVersion(builder().build())
        }.build()
    }

    private fun batteryIcon(percent: Int): IconCompat {
        cachedBatteryIcon?.let { (cachedPercent, icon) -> if (cachedPercent == percent) return icon }

        val size = (STATUS_BAR_ICON_DP * context.resources.displayMetrics.density).roundToInt()
        val text = percent.toString()
        // The status bar only uses the alpha channel, the system tints the icon itself.
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = size.toFloat()
        }
        val textWidth = paint.measureText(text)
        if (textWidth > size) paint.textSize = size * (size / textWidth)

        val bounds = Rect().also { paint.getTextBounds(text, 0, text.length, it) }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawText(text, size / 2f, size / 2f - bounds.exactCenterY(), paint)

        return IconCompat.createWithBitmap(bitmap).also { cachedBatteryIcon = percent to it }
    }

    fun getNotification(
        podDevice: PodDevice?,
        estimate: BatteryEstimate? = null,
        showHint: Boolean = false,
        showBatteryInStatusBar: Boolean = false,
        heartRate: HeartRateMonitor.State? = null,
    ): Notification {
        if (Build.VERSION.SDK_INT >= 37 && podDevice != null && (podDevice.isSystemConnected || podDevice.isAapConnected)) {
            createLiveUpdate(podDevice, estimate, heartRate)?.let { return it }
        }
        return getBuilder(podDevice, NOTIFICATION_CHANNEL_ID, estimate, showHint, showBatteryInStatusBar).build()
    }

    fun getNotificationConnected(
        podDevice: PodDevice?,
        estimate: BatteryEstimate? = null,
        showBatteryInStatusBar: Boolean = false,
    ): Notification = getBuilder(
        podDevice,
        NOTIFICATION_CHANNEL_ID_CONNECTED,
        estimate,
        showBatteryInStatusBar = showBatteryInStatusBar,
    ).build()

    fun getStartupNotification(): Notification =
        getBuilder(null, NOTIFICATION_CHANNEL_ID).build()

    companion object {
        val TAG = logTag("Monitor", "Notifications")
        internal val NOTIFICATION_CHANNEL_ID = "${BuildConfigWrap.APPLICATION_ID}.notification.channel.device.status"
        private val NOTIFICATION_CHANNEL_ID_CONNECTED =
            "${BuildConfigWrap.APPLICATION_ID}.notification.channel.device.status.connected"
        internal const val NOTIFICATION_ID = 1
        internal const val NOTIFICATION_ID_CONNECTED = 2
        private const val PENDING_INTENT_REQUEST_CODE = 0
        private const val PANEL_PENDING_INTENT_REQUEST_CODE = 1
        private const val STATUS_BAR_ICON_DP = 24

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    context.getString(R.string.notification_channel_device_status_label),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }

        fun createEarlyNotification(context: Context): Notification {
            val openPi = PendingIntent.getActivity(
                context, PENDING_INTENT_REQUEST_CODE,
                Intent(context, MainActivity::class.java),
                PendingIntentCompat.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID).apply {
                setContentIntent(openPi)
                setSmallIcon(R.drawable.device_earbuds_generic_both)
                setContentTitle(context.getString(R.string.app_name))
                setContentText(context.getString(R.string.monitor_notification_starting))
                setPriority(NotificationCompat.PRIORITY_LOW)
                setOngoing(true)
            }.build()
        }
    }
}

internal fun PodDevice.notificationHeaderName(context: Context): String = label ?: getLabel(context)

/**
 * The icon only has room for one figure, so for earbuds the lower pod wins: it runs out first.
 * A pod charging in the case while the other is in use would hide the one that is draining, so
 * it is skipped.
 */
internal fun PodDevice.statusBarBatteryPercent(): Int? {
    if (!hasDualPods) return lowestKnownPercent(batteryHeadset)

    val leftCharging = isLeftPodCharging == true
    val rightCharging = isRightPodCharging == true
    val inUse = when {
        leftCharging && !rightCharging -> lowestKnownPercent(batteryRight)
        rightCharging && !leftCharging -> lowestKnownPercent(batteryLeft)
        else -> null
    }
    return inUse ?: lowestKnownPercent(batteryLeft, batteryRight)
}

internal fun lowestKnownPercent(vararg levels: Float): Int? = levels
    .filter { isKnownBattery(it) }
    .minOrNull()
    ?.let { (it * 100).roundToInt().coerceIn(0, 100) }

/** One of the values in the live update, which has room for three. */
internal data class LiveMetric(val kind: Kind, val value: Int, val isCharging: Boolean = false) {
    enum class Kind(@StringRes val labelRes: Int) {
        HEART_RATE(R.string.heart_rate_title),
        LEFT(R.string.press_controls_left),
        RIGHT(R.string.press_controls_right),
        CASE(R.string.live_metric_case_label),
        HEADSET(R.string.live_metric_battery_label),
    }
}

internal fun PodDevice.liveMetrics(bpm: Int?): List<LiveMetric> {
    fun battery(kind: LiveMetric.Kind, level: Float, charging: Boolean?) =
        lowestKnownPercent(level)?.let { LiveMetric(kind, it, charging == true) }

    return buildList {
        bpm?.let { add(LiveMetric(LiveMetric.Kind.HEART_RATE, it)) }
        if (hasDualPods) {
            battery(LiveMetric.Kind.LEFT, batteryLeft, isLeftPodCharging)?.let { add(it) }
            battery(LiveMetric.Kind.RIGHT, batteryRight, isRightPodCharging)?.let { add(it) }
        } else {
            battery(LiveMetric.Kind.HEADSET, batteryHeadset, isHeadsetBeingCharged)?.let { add(it) }
        }
        if (hasCase) battery(LiveMetric.Kind.CASE, batteryCase, isCaseCharging)?.let { add(it) }
    }.take(MAX_LIVE_METRICS)
}

/** What the status bar shows: the heart rate, else the earbud that runs out first. */
internal fun List<LiveMetric>.criticalMetric(): LiveMetric? =
    firstOrNull { it.kind == LiveMetric.Kind.HEART_RATE }
        ?: filter { it.kind != LiveMetric.Kind.CASE }
            .let { pods -> pods.filterNot { it.isCharging }.ifEmpty { pods } }
            .minByOrNull { it.value }
        ?: firstOrNull()

private const val MAX_LIVE_METRICS = 3
