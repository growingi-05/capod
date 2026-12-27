package eu.darken.capod.main.ui.quickpanel

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.darken.capod.R
import eu.darken.capod.common.compose.Preview2
import eu.darken.capod.common.compose.PreviewWrapper
import eu.darken.capod.common.compose.preview.MockPodDataProvider
import eu.darken.capod.main.ui.components.iconDrawableRes
import eu.darken.capod.main.ui.components.shortLabelRes
import eu.darken.capod.main.ui.equalizer.EqPreset
import eu.darken.capod.main.ui.equalizer.customEqStateLabel
import eu.darken.capod.main.ui.equalizer.matchingPreset
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import eu.darken.capod.pods.core.apple.ble.formatBatteryPercent
import java.time.Instant

// The look of Samsung's quick settings: white on a blurred, dimmed screen in light and dark mode alike.
private val PanelText = Color.White
private val PanelTextDim = Color.White.copy(alpha = 0.7f)
private val PanelCard = Color(0xFF6E6E6E).copy(alpha = 0.35f)
internal val PanelButton = Color.Black.copy(alpha = 0.22f)
private val PanelEdge = Color.White.copy(alpha = 0.12f)
internal val PanelActive = Color(0xFFFCFCFF)
internal val PanelOnActive = Color(0xFF3A3A3C)

@Composable
internal fun QuickPanel(
    state: QuickPanelController.State,
    isBlurred: Boolean,
    onModeSelected: (AapSetting.AncMode.Value) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onPresetSelected: (EqPreset?) -> Unit,
    onToggle: (QuickControls.Control, Boolean) -> Unit,
    onConnect: () -> Unit,
    onOpenApp: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val device = state.controls.device
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = if (isBlurred) 0.4f else 0.9f))
            .clickable(interactionSource = null, indication = null, onClick = onClose)
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = device?.let { it.label ?: it.getLabel(LocalContext.current) } ?: stringResource(R.string.pods_none_label_short),
            color = PanelText,
            fontSize = 24.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 20.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp))
                .background(PanelCard)
                // Touches between the controls must not close the panel.
                .clickable(interactionSource = null, indication = null, onClick = {}),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                VolumeBar(
                    level = state.volume,
                    onChange = onVolumeChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                )
                Spacer(modifier = Modifier.height(20.dp))
                if (device != null) BatteryRow(device)
                if (state.controls.isConnected) {
                    if (state.controls.modes.isNotEmpty()) {
                        ModeRow(state.controls.modes, state.controls.currentMode, onModeSelected, Modifier.padding(top = 20.dp, bottom = 8.dp))
                    }
                    state.controls.toggles.forEachIndexed { index, toggle ->
                        if (index > 0) HorizontalDivider(color = Color.White.copy(alpha = 0.25f))
                        val eq = device?.customEq
                        if (toggle.control == QuickControls.Control.EQUALIZER && eq != null) {
                            EqualizerRow(eq, onPresetSelected) { onToggle(toggle.control, it) }
                        } else {
                            ToggleRow(toggle) { onToggle(toggle.control, it) }
                        }
                    }
                } else {
                    Text(
                        text = stringResource(R.string.anc_widget_aap_not_connected_label),
                        color = PanelTextDim,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(vertical = 20.dp),
                    )
                    if (device != null) ConnectButton(onConnect)
                }
            }
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FooterButton(R.string.quick_panel_details_action, onOpenApp, Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(width = 1.dp, height = 16.dp)
                        .background(Color.White.copy(alpha = 0.3f)),
                )
                FooterButton(R.string.general_done_action, onClose, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FooterButton(@StringRes labelRes: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(labelRes),
        color = PanelText,
        fontSize = 17.sp,
        textAlign = TextAlign.Center,
        modifier = modifier
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 13.dp),
    )
}

@Composable
private fun ConnectButton(onClick: () -> Unit) {
    Text(
        text = stringResource(R.string.quick_panel_connect_action),
        color = PanelOnActive,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .padding(bottom = 12.dp)
            .clip(CircleShape)
            .background(PanelActive)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 12.dp),
    )
}

@Composable
private fun BatteryRow(device: PodDevice) {
    val items = if (device.hasDualPods) {
        listOfNotNull(
            device.leftPodIcon to device.batteryLeft,
            (device.caseIcon to device.batteryCase).takeIf { device.hasCase },
            device.rightPodIcon to device.batteryRight,
        )
    } else {
        listOf(device.iconRes to device.batteryHeadset)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        items.forEach { (icon, level) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource(icon), contentDescription = null, modifier = Modifier.size(44.dp))
                Text(
                    text = formatBatteryPercent(LocalContext.current, level),
                    color = PanelText,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun ModeRow(
    modes: List<AapSetting.AncMode.Value>,
    current: AapSetting.AncMode.Value?,
    onSelected: (AapSetting.AncMode.Value) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth()) {
        modes.forEach { mode ->
            val isSelected = mode == current
            val circle by animateColorAsState(if (isSelected) PanelActive else PanelButton, label = "modeCircle")
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .selectable(selected = isSelected, role = Role.RadioButton) { onSelected(mode) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .background(circle, CircleShape)
                        .border(1.dp, PanelEdge, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(mode.iconDrawableRes()),
                        contentDescription = null,
                        tint = if (isSelected) PanelOnActive else PanelText,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Text(
                    text = stringResource(mode.shortLabelRes()),
                    color = if (isSelected) PanelText else PanelTextDim,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun RowLabel(title: String, detail: String?, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(text = title, color = PanelText, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail != null) {
            Text(text = detail, color = PanelTextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ToggleRow(toggle: QuickControls.Toggle, onToggle: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = toggle.isOn, role = Role.Switch, onValueChange = onToggle)
            .heightIn(min = 58.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowLabel(
            title = stringResource(toggle.control.labelRes),
            detail = toggle.detail(LocalContext.current),
            modifier = Modifier.weight(1f),
        )
        PanelSwitch(toggle.isOn, onToggle = null)
    }
}

/** The name opens the presets, the switch turns the equalizer on and off. */
@Composable
private fun EqualizerRow(
    eq: AapSetting.CustomEq,
    onPresetSelected: (EqPreset?) -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    var isExpanded by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(R.string.device_settings_equalizer_label)
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowLabel(
                title = label,
                detail = customEqStateLabel(eq),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) { isExpanded = !isExpanded }
                    .padding(vertical = 8.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            PanelSwitch(eq.enabled, onToggle, Modifier.semantics { contentDescription = label })
        }
        AnimatedVisibility(visible = isExpanded) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PresetChip(R.string.device_settings_equalizer_caption_default, !eq.enabled) { onPresetSelected(null) }
                EqPreset.entries.forEach { preset ->
                    PresetChip(preset.labelRes, eq.enabled && eq.matchingPreset() == preset) { onPresetSelected(preset) }
                }
            }
        }
    }
}

@Composable
private fun PresetChip(@StringRes labelRes: Int, isSelected: Boolean, onClick: () -> Unit) {
    Text(
        text = stringResource(labelRes),
        color = if (isSelected) PanelOnActive else PanelText,
        fontSize = 13.sp,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (isSelected) PanelActive else PanelButton)
            .border(1.dp, PanelEdge, CircleShape)
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun PanelSwitch(isOn: Boolean, onToggle: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) {
    Switch(
        checked = isOn,
        onCheckedChange = onToggle,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedTrackColor = PanelActive,
            checkedThumbColor = PanelOnActive,
            uncheckedTrackColor = Color.White.copy(alpha = 0.2f),
            uncheckedThumbColor = PanelActive,
            uncheckedBorderColor = Color.Transparent,
        ),
    )
}

@get:StringRes
internal val QuickControls.Control.labelRes: Int
    get() = when (this) {
        QuickControls.Control.CONVERSATION -> R.string.conversation_awareness_label
        QuickControls.Control.HEART_RATE -> R.string.heart_rate_title
        QuickControls.Control.LIVE_LISTEN -> R.string.live_listen_title
        QuickControls.Control.PERSONALIZED_VOLUME -> R.string.device_settings_personalized_volume_label
        QuickControls.Control.EQUALIZER -> R.string.device_settings_equalizer_label
        QuickControls.Control.SLEEP -> R.string.quick_toggle_sleep_label
    }

@Preview2
@Composable
internal fun QuickPanelPreview() = PreviewWrapper {
    QuickPanel(
        state = QuickPanelController.State(
            controls = QuickControls.State(
                device = MockPodDataProvider.dualPodFullyLoaded(),
                toggles = listOf(
                    QuickControls.Toggle(QuickControls.Control.CONVERSATION, isOn = true),
                    QuickControls.Toggle(
                        QuickControls.Control.HEART_RATE,
                        isOn = true,
                        heartRate = HeartRateMonitor.State.Reading(72, Instant.EPOCH),
                    ),
                    QuickControls.Toggle(QuickControls.Control.LIVE_LISTEN, isOn = false),
                    QuickControls.Toggle(QuickControls.Control.PERSONALIZED_VOLUME, isOn = false),
                    QuickControls.Toggle(QuickControls.Control.EQUALIZER, isOn = true),
                    QuickControls.Toggle(QuickControls.Control.SLEEP, isOn = false),
                ),
            ),
            volume = 0.6f,
        ),
        isBlurred = false,
        onModeSelected = {},
        onVolumeChange = {},
        onPresetSelected = {},
        onToggle = { _, _ -> },
        onConnect = {},
        onOpenApp = {},
        onClose = {},
    )
}

@Preview2
@Composable
private fun QuickPanelDisconnectedPreview() = PreviewWrapper {
    QuickPanel(
        state = QuickPanelController.State(QuickControls.State(MockPodDataProvider.dualPodMonitored(), emptyList())),
        isBlurred = false,
        onModeSelected = {},
        onVolumeChange = {},
        onPresetSelected = {},
        onToggle = { _, _ -> },
        onConnect = {},
        onOpenApp = {},
        onClose = {},
    )
}
