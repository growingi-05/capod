package eu.darken.capod.casefinder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.twotone.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.darken.capod.R
import eu.darken.capod.casefinder.core.BatteryReading
import eu.darken.capod.casefinder.core.CaseSoundProbe
import eu.darken.capod.common.compose.Preview2
import eu.darken.capod.common.compose.PreviewWrapper
import eu.darken.capod.common.error.ErrorEventHandler
import eu.darken.capod.common.navigation.NavigationEventHandler
import eu.darken.capod.common.settings.InfoBoxType
import eu.darken.capod.common.settings.SettingsCategoryHeader
import eu.darken.capod.common.settings.SettingsInfoBox

@Composable
fun CaseFinderScreenHost(vm: CaseFinderViewModel = hiltViewModel()) {
    ErrorEventHandler(vm)
    NavigationEventHandler(vm)

    val snackbarHostState = remember { SnackbarHostState() }
    val copiedMessage = stringResource(R.string.case_finder_log_copied)

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                CaseFinderViewModel.Event.LogCopied -> snackbarHostState.showSnackbar(copiedMessage)
            }
        }
    }

    val state by vm.state.collectAsStateWithLifecycle(initialValue = null)
    state?.let {
        CaseFinderScreen(
            state = it,
            onNavigateUp = { vm.navUp() },
            onRing = { itemId -> vm.ring(itemId) },
            onStop = { vm.stopRinging() },
            onRescan = { vm.rescan() },
            onCopyLog = { vm.copyLog() },
            onClearLog = { vm.clearLog() },
            snackbarHostState = snackbarHostState,
        )
    }
}

@Composable
fun CaseFinderScreen(
    state: CaseFinderViewModel.State,
    onNavigateUp: () -> Unit,
    onRing: (String) -> Unit,
    onStop: () -> Unit,
    onRescan: () -> Unit,
    onCopyLog: () -> Unit,
    onClearLog: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.case_finder_label)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(
                            imageVector = Icons.AutoMirrored.TwoTone.ArrowBack,
                            contentDescription = null,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding,
        ) {
            item("intro") {
                SettingsInfoBox(
                    title = stringResource(R.string.case_finder_intro_title),
                    text = stringResource(R.string.case_finder_intro_body),
                    type = InfoBoxType.WARNING,
                )
            }

            when (val problem = state.scanProblem) {
                CaseFinderViewModel.ScanProblem.MissingPermission -> item("permission_missing") {
                    SettingsInfoBox(
                        text = stringResource(R.string.case_finder_permission_missing),
                        type = InfoBoxType.WARNING,
                    )
                }

                is CaseFinderViewModel.ScanProblem.Failed -> item("scan_failed") {
                    SettingsInfoBox(
                        text = stringResource(R.string.case_finder_scan_failed, problem.message ?: ""),
                        type = InfoBoxType.WARNING,
                        action = {
                            TextButton(onClick = onRescan) {
                                Text(text = stringResource(R.string.case_finder_retry_action))
                            }
                        },
                    )
                }

                null -> Unit
            }

            if (!state.hasProfileKey) {
                item("no_key") {
                    SettingsInfoBox(text = stringResource(R.string.case_finder_no_key))
                }
            }

            item("signals_header") {
                SettingsCategoryHeader(text = stringResource(R.string.case_finder_signals_label))
            }

            if (state.items.isEmpty()) {
                item("searching") { SearchingRow() }
            }

            items(items = state.items, key = { it.id }) { item ->
                SignalCard(
                    item = item,
                    probe = state.probe,
                    onRing = { onRing(item.id) },
                    onStop = onStop,
                )
            }

            if (state.foreignCaseCount > 0) {
                item("foreign_cases") {
                    Text(
                        text = stringResource(R.string.case_finder_foreign_cases, state.foreignCaseCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            item("log_header") {
                SettingsCategoryHeader(text = stringResource(R.string.case_finder_log_label))
            }

            item("log") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = when {
                            state.log.isEmpty() -> stringResource(R.string.case_finder_log_empty)
                            else -> state.log.joinToString("\n")
                        },
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            item("log_actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onClearLog, enabled = state.log.isNotEmpty()) {
                        Text(text = stringResource(R.string.case_finder_log_clear_action))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(onClick = onCopyLog) {
                        Text(text = stringResource(R.string.case_finder_log_copy_action))
                    }
                }
            }

            item("bottom_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun SearchingRow() {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.case_finder_searching),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.case_finder_searching_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SignalCard(
    item: CaseFinderViewModel.Item,
    probe: CaseFinderViewModel.Probe,
    onRing: () -> Unit,
    onStop: () -> Unit,
) {
    val isRunningHere = probe is CaseFinderViewModel.Probe.Running && probe.targetId == item.id
    val isAnyRunning = probe is CaseFinderViewModel.Probe.Running

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(
                    when (item.kind) {
                        CaseFinderViewModel.Item.Kind.OWN_CASE -> R.string.case_finder_kind_own_case
                        CaseFinderViewModel.Item.Kind.NEARBY_CASE -> R.string.case_finder_kind_nearby_case
                        CaseFinderViewModel.Item.Kind.FIND_MY_AIRPODS -> R.string.case_finder_kind_find_my_airpods
                        CaseFinderViewModel.Item.Kind.FIND_MY_ACCESSORY -> R.string.case_finder_kind_find_my_accessory
                    },
                    item.label,
                ),
                style = MaterialTheme.typography.titleMedium,
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = listOfNotNull(
                    stringResource(R.string.case_finder_signal_dbm, item.rssi),
                    stringResource(R.string.case_finder_signal_age, item.ageSeconds.toInt()),
                    stringResource(
                        when {
                            item.isConnectable -> R.string.case_finder_signal_connectable
                            else -> R.string.case_finder_signal_not_connectable
                        }
                    ),
                    item.caseBattery?.let { stringResource(R.string.case_finder_signal_battery, it.percent) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(12.dp))

            LinearProgressIndicator(
                progress = { signalStrength(item.rssi) },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = stringResource(
                    when {
                        item.rssi >= RSSI_HERE -> R.string.case_finder_proximity_here
                        item.rssi >= RSSI_NEAR -> R.string.case_finder_proximity_near
                        item.rssi >= RSSI_RANGE -> R.string.case_finder_proximity_range
                        else -> R.string.case_finder_proximity_far
                    }
                ),
                style = MaterialTheme.typography.labelMedium,
            )

            val statusText = when {
                probe is CaseFinderViewModel.Probe.Running && probe.targetId == item.id -> stringResource(
                    when (probe.phase) {
                        CaseSoundProbe.Phase.CONNECTING -> R.string.case_finder_phase_connecting
                        CaseSoundProbe.Phase.DISCOVERING -> R.string.case_finder_phase_discovering
                        CaseSoundProbe.Phase.STARTING -> R.string.case_finder_phase_starting
                        CaseSoundProbe.Phase.PLAYING -> R.string.case_finder_phase_playing
                    }
                )

                probe is CaseFinderViewModel.Probe.Done && probe.targetId == item.id -> stringResource(
                    when (probe.outcome) {
                        CaseSoundProbe.Outcome.PLAYED -> R.string.case_finder_outcome_played
                        CaseSoundProbe.Outcome.REJECTED -> R.string.case_finder_outcome_rejected
                        CaseSoundProbe.Outcome.NO_SOUND_SERVICE -> R.string.case_finder_outcome_no_service
                        CaseSoundProbe.Outcome.CONNECT_FAILED -> R.string.case_finder_outcome_connect_failed
                        CaseSoundProbe.Outcome.FAILED -> R.string.case_finder_outcome_failed
                    }
                )

                !item.canRing -> stringResource(R.string.case_finder_ring_unavailable_near_owner)
                else -> null
            }
            if (statusText != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (isRunningHere) {
                OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) {
                    Text(text = stringResource(R.string.case_finder_stop_action))
                }
            } else {
                Button(
                    onClick = onRing,
                    enabled = item.canRing && !isAnyRunning,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = stringResource(R.string.case_finder_ring_action))
                }
            }
        }
    }
}

private fun signalStrength(rssi: Int): Float =
    ((rssi - RSSI_FLOOR) / (RSSI_CEILING - RSSI_FLOOR).toFloat()).coerceIn(0f, 1f)

private const val RSSI_FLOOR = -100
private const val RSSI_CEILING = -40
private const val RSSI_HERE = -55
private const val RSSI_NEAR = -70
private const val RSSI_RANGE = -85

@Preview2
@Composable
private fun CaseFinderScreenPreview() = PreviewWrapper {
    CaseFinderScreen(
        state = CaseFinderViewModel.State(
            hasProfileKey = true,
            items = listOf(
                CaseFinderViewModel.Item(
                    id = "case:preview",
                    kind = CaseFinderViewModel.Item.Kind.OWN_CASE,
                    label = "My AirPods Pro",
                    rssi = -58,
                    ageSeconds = 2,
                    isConnectable = true,
                    caseBattery = BatteryReading(percent = 80, isCharging = false),
                    canRing = true,
                ),
            ),
            foreignCaseCount = 1,
            probe = CaseFinderViewModel.Probe.Done("case:preview", CaseSoundProbe.Outcome.NO_SOUND_SERVICE),
            log = listOf("12:00:01 Connecting to XX:XX:XX:XX:12:34", "12:00:02 Connected"),
        ),
        onNavigateUp = {},
        onRing = {},
        onStop = {},
        onRescan = {},
        onCopyLog = {},
        onClearLog = {},
    )
}

@Preview2
@Composable
private fun CaseFinderScreenSearchingPreview() = PreviewWrapper {
    CaseFinderScreen(
        state = CaseFinderViewModel.State(),
        onNavigateUp = {},
        onRing = {},
        onStop = {},
        onRescan = {},
        onCopyLog = {},
        onClearLog = {},
    )
}
