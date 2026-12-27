package eu.darken.capod.main.ui.livelisten

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.twotone.ArrowBack
import androidx.compose.material.icons.automirrored.twotone.VolumeUp
import androidx.compose.material.icons.twotone.Hearing
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.darken.capod.R
import eu.darken.capod.common.compose.Preview2
import eu.darken.capod.common.compose.PreviewWrapper
import eu.darken.capod.common.error.ErrorEventHandler
import eu.darken.capod.common.livelisten.LiveListen
import eu.darken.capod.common.livelisten.LiveListenService
import eu.darken.capod.common.navigation.NavigationEventHandler
import eu.darken.capod.common.settings.InfoBoxType
import eu.darken.capod.common.settings.SettingsInfoBox
import eu.darken.capod.common.settings.SettingsSection
import eu.darken.capod.common.settings.SettingsSliderItem
import eu.darken.capod.common.settings.SettingsSwitchItem

@Composable
fun LiveListenScreenHost(vm: LiveListenViewModel = hiltViewModel()) {
    ErrorEventHandler(vm)
    NavigationEventHandler(vm)

    val context = LocalContext.current
    var isPermissionDenied by rememberSaveable { mutableStateOf(false) }
    // A plain start: the screen is in front, and the service turns itself into a foreground service.
    val start = { context.startService(LiveListenService.startIntent(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        isPermissionDenied = !granted
        if (granted) start()
    }

    val state by vm.state.collectAsStateWithLifecycle(initialValue = null)
    state?.let {
        LiveListenScreen(
            state = it,
            isPermissionDenied = isPermissionDenied,
            onNavigateUp = { vm.navUp() },
            onRunningChange = { isRunning ->
                val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                when {
                    !isRunning -> context.startService(LiveListenService.stopIntent(context))
                    hasPermission -> {
                        isPermissionDenied = false
                        start()
                    }

                    else -> permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onGainChange = { gain -> vm.setGain(gain) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveListenScreen(
    state: LiveListenViewModel.State,
    isPermissionDenied: Boolean,
    onNavigateUp: () -> Unit,
    onRunningChange: (Boolean) -> Unit,
    onGainChange: (Float) -> Unit,
) {
    val warning = when {
        isPermissionDenied -> stringResource(R.string.live_listen_permission_denied)
        state.status == LiveListen.Status.NO_HEADPHONES -> stringResource(R.string.live_listen_status_no_headphones)
        state.status == LiveListen.Status.FAILED -> stringResource(R.string.live_listen_status_failed)
        else -> null
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.live_listen_title)) },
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
            item("description") {
                Text(
                    text = stringResource(R.string.live_listen_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item("controls") {
                SettingsSection {
                    SettingsSwitchItem(
                        icon = Icons.TwoTone.Hearing,
                        title = stringResource(R.string.live_listen_title),
                        subtitle = stringResource(
                            if (state.status == LiveListen.Status.RUNNING) R.string.live_listen_status_running
                            else R.string.live_listen_status_off
                        ),
                        checked = state.status == LiveListen.Status.RUNNING,
                        onCheckedChange = onRunningChange,
                    )
                    var gain by remember(state.gain) { mutableFloatStateOf(state.gain) }
                    SettingsSliderItem(
                        icon = Icons.AutoMirrored.TwoTone.VolumeUp,
                        title = stringResource(R.string.live_listen_gain_label),
                        value = gain,
                        onValueChange = { gain = it },
                        onValueChangeFinished = { onGainChange(gain) },
                        valueRange = LiveListen.GAIN_RANGE,
                        steps = 9,
                        valueLabel = { "×%.1f".format(it) },
                    )
                }
            }
            if (warning != null) {
                item("warning") {
                    SettingsInfoBox(text = warning, type = InfoBoxType.WARNING)
                }
            }
            item("notice") {
                SettingsInfoBox(text = stringResource(R.string.live_listen_delay_notice))
            }
        }
    }
}

@Preview2
@Composable
private fun LiveListenScreenPreview() = PreviewWrapper {
    LiveListenScreen(
        state = LiveListenViewModel.State(status = LiveListen.Status.RUNNING, gain = 2f),
        isPermissionDenied = false,
        onNavigateUp = {},
        onRunningChange = {},
        onGainChange = {},
    )
}
