package eu.darken.capod.main.ui.heartrate

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.twotone.ArrowBack
import androidx.compose.material.icons.twotone.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.darken.capod.R
import eu.darken.capod.common.compose.Preview2
import eu.darken.capod.common.compose.PreviewWrapper
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.error.ErrorEventHandler
import eu.darken.capod.common.navigation.NavigationEventHandler
import eu.darken.capod.common.settings.SettingsInfoBox
import eu.darken.capod.common.settings.SettingsSection
import eu.darken.capod.common.settings.SettingsSwitchItem
import eu.darken.capod.monitor.core.heartrate.HealthConnectRecorder
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor
import java.time.Duration
import java.time.Instant

@Composable
fun HeartRateScreenHost(
    profileId: String,
    vm: HeartRateViewModel = hiltViewModel(),
) {
    ErrorEventHandler(vm)
    NavigationEventHandler(vm)

    LaunchedEffect(profileId) { vm.initialize(profileId) }

    val context = LocalContext.current
    // Also after the user changed the access in the system settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshHealthConnectAccess() }
    val healthPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        vm.setHealthConnect(isGranted)
        // After refusing twice the system doesn't ask anymore.
        if (!isGranted) context.openHealthConnectAccess()
    }

    val state by vm.state.collectAsStateWithLifecycle(initialValue = null)
    state?.let {
        HeartRateScreen(
            state = it,
            onNavigateUp = { vm.navUp() },
            onToggle = { vm.toggle() },
            onHealthConnectChange = { isOn ->
                if (isOn && !vm.hasHealthConnectAccess) healthPermission.launch(HealthConnectRecorder.PERMISSION)
                else vm.setHealthConnect(isOn)
            },
        )
    }
}

private fun Context.openHealthConnectAccess() = try {
    startActivity(
        Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS").putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
    )
} catch (e: ActivityNotFoundException) {
    log(logTag("HeartRate", "Screen"), WARN) { "No Health Connect settings: ${e.message}" }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HeartRateScreen(
    state: HeartRateViewModel.State,
    onNavigateUp: () -> Unit,
    onToggle: () -> Unit,
    onHealthConnectChange: (Boolean) -> Unit = {},
) {
    val measurement = state.measurement
    val history = state.history

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.heart_rate_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(Icons.AutoMirrored.TwoTone.ArrowBack, contentDescription = null)
                    }
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = paddingValues,
        ) {
            item("current") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = (measurement as? HeartRateMonitor.State.Reading)?.bpm?.toString() ?: NO_VALUE,
                        style = MaterialTheme.typography.displayLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.heart_rate_unit_bpm),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = measurement.label(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onToggle) {
                        Text(
                            stringResource(
                                if (measurement == null) R.string.heart_rate_start_action
                                else R.string.heart_rate_stop_action
                            )
                        )
                    }
                }
            }
            item("history") {
                SettingsSection(title = stringResource(R.string.heart_rate_history_label)) {
                    HeartRateChart(
                        points = history.recent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .padding(16.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    ) {
                        Stat(R.string.heart_rate_min_label, history.min, Modifier.weight(1f))
                        Stat(R.string.heart_rate_average_label, history.average, Modifier.weight(1f))
                        Stat(R.string.heart_rate_max_label, history.max, Modifier.weight(1f))
                    }
                }
            }
            if (state.isHealthConnectOn != null) item("health_connect") {
                SettingsSection {
                    SettingsSwitchItem(
                        icon = Icons.TwoTone.FavoriteBorder,
                        title = stringResource(R.string.heart_rate_health_connect_label),
                        subtitle = stringResource(R.string.heart_rate_health_connect_description),
                        checked = state.isHealthConnectOn,
                        onCheckedChange = onHealthConnectChange,
                    )
                }
            }
            item("notice") {
                SettingsInfoBox(text = stringResource(R.string.heart_rate_not_medical_notice))
            }
        }
    }
}

@Composable
internal fun HeartRateMonitor.State?.label(): String = when (this) {
    null -> stringResource(R.string.heart_rate_status_paused)
    HeartRateMonitor.State.NotConnected -> stringResource(R.string.heart_rate_status_not_connected)
    HeartRateMonitor.State.NotWorn -> stringResource(R.string.heart_rate_status_not_worn)
    HeartRateMonitor.State.NoSensor -> stringResource(R.string.heart_rate_status_no_sensor)
    HeartRateMonitor.State.Measuring -> stringResource(R.string.heart_rate_status_measuring)
    is HeartRateMonitor.State.Reading -> stringResource(R.string.heart_rate_status_live)
}

@Composable
private fun Stat(label: Int, value: Int?, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value?.toString() ?: NO_VALUE, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun HeartRateChart(
    points: List<HeartRateHistory.Point>,
    modifier: Modifier = Modifier,
    lineColor: Color = MaterialTheme.colorScheme.primary,
    gridColor: Color = MaterialTheme.colorScheme.outlineVariant,
) {
    Canvas(modifier) {
        val strokeWidth = 2.dp.toPx()
        listOf(0f, size.height / 2, size.height).forEach { y ->
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
        }
        val last = points.lastOrNull() ?: return@Canvas
        // At least 20 bpm tall, so a calm pulse doesn't look like it jumps.
        val middle = (points.minOf { it.bpm } + points.maxOf { it.bpm }) / 2f
        val range = maxOf(points.maxOf { it.bpm } - points.minOf { it.bpm }, 20) * 1.2f
        val windowMs = HeartRateHistory.WINDOW.toMillis().toFloat()

        fun position(point: HeartRateHistory.Point) = Offset(
            x = size.width * (1f - Duration.between(point.at, last.at).toMillis() / windowMs),
            y = size.height * (0.5f - (point.bpm - middle) / range),
        )

        val path = Path()
        points.forEachIndexed { index, point ->
            val offset = position(point)
            val gapMs = points.getOrNull(index - 1)?.let { Duration.between(it.at, point.at).toMillis() }
            if (gapMs == null || gapMs > MAX_GAP_MS) path.moveTo(offset.x, offset.y) else path.lineTo(offset.x, offset.y)
        }
        drawPath(path, lineColor, style = Stroke(strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(lineColor, radius = strokeWidth * 2, center = position(last))
    }
}

private const val NO_VALUE = "--"
private const val MAX_GAP_MS = HeartRateMonitor.STALE_MS

@Preview2
@Composable
private fun HeartRateScreenPreview() = PreviewWrapper {
    val start = Instant.EPOCH
    val history = (0L until 100L).fold(HeartRateHistory()) { acc, i ->
        acc.plus(HeartRateHistory.Point(bpm = 72 + (i % 9).toInt(), at = start.plusSeconds(i)))
    }
    HeartRateScreen(
        state = HeartRateViewModel.State(
            measurement = HeartRateMonitor.State.Reading(bpm = 74, at = start),
            history = history,
        ),
        onNavigateUp = {},
        onToggle = {},
    )
}

@Preview2
@Composable
private fun HeartRateScreenWaitingPreview() = PreviewWrapper {
    HeartRateScreen(
        state = HeartRateViewModel.State(measurement = HeartRateMonitor.State.NoSensor),
        onNavigateUp = {},
        onToggle = {},
    )
}
