package eu.darken.capod.main.ui.quickpanel

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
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
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import eu.darken.capod.pods.core.apple.ble.formatBatteryPercent
import eu.darken.capod.reaction.ui.popup.glassEdge
import java.time.Instant

internal val QUICK_PANEL_CORNER = 40.dp
private val Accent = Color(0xFF007AFF)
private val HeartRed = Color(0xFFFF3B30)

@Composable
internal fun QuickPanel(
    state: QuickPanelViewModel.State,
    isBlurred: Boolean,
    onModeSelected: (AapSetting.AncMode.Value) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggle: (QuickControls.Control, Boolean) -> Unit,
    onConnect: () -> Unit,
    onOpenApp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = isSystemInDarkTheme()
    val content = if (isDark) Color.White else Color.Black
    val background = (if (isDark) Color(0xFF1C1C1E) else Color.White).copy(
        alpha = when {
            !isBlurred -> 0.97f
            isDark -> 0.6f
            else -> 0.72f
        },
    )
    val shape = RoundedCornerShape(QUICK_PANEL_CORNER)
    val device = state.controls.device

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(background)
            .border(glassEdge(isDark), shape)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(
            text = device?.let { it.label ?: it.getLabel(LocalContext.current) } ?: stringResource(R.string.pods_none_label_short),
            color = content,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (device != null) BatteryRow(device, content)

        if (state.isConnected) {
            if (state.modes.isNotEmpty()) ModeRow(state.modes, state.currentMode, content, onModeSelected)
            VolumeBar(state.volume, content, onVolumeChange)
            state.controls.toggles.chunked(2).let { rows ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    rows.forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { ToggleTile(it, content, onToggle, Modifier.weight(1f)) }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            Text(
                text = stringResource(R.string.anc_widget_aap_not_connected_label),
                color = content.copy(alpha = 0.6f),
                fontSize = 15.sp,
            )
            if (device != null) PillButton(R.string.quick_panel_connect_action, Accent, Color.White, onConnect)
        }
        PillButton(R.string.quick_panel_open_app_action, Color.Transparent, content.copy(alpha = 0.7f), onOpenApp)
    }
}

@Composable
private fun PillButton(@StringRes labelRes: Int, background: Color, textColor: Color, onClick: () -> Unit) {
    Text(
        text = stringResource(labelRes),
        color = textColor,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(CircleShape)
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    )
}

@Composable
private fun BatteryRow(device: PodDevice, content: Color) {
    val items = if (device.hasDualPods) {
        listOfNotNull(
            device.leftPodIcon to device.batteryLeft,
            (device.caseIcon to device.batteryCase).takeIf { device.hasCase },
            device.rightPodIcon to device.batteryRight,
        )
    } else {
        listOf(device.iconRes to device.batteryHeadset)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        items.forEach { (icon, level) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource(icon), contentDescription = null, modifier = Modifier.size(44.dp))
                Text(
                    text = formatBatteryPercent(LocalContext.current, level),
                    color = content,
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
    content: Color,
    onSelected: (AapSetting.AncMode.Value) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        modes.forEach { mode ->
            val isSelected = mode == current
            val circle by animateColorAsState(if (isSelected) Accent else content.copy(alpha = 0.1f), label = "modeCircle")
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
                        .size(56.dp)
                        .background(circle, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(mode.iconDrawableRes()),
                        contentDescription = null,
                        tint = if (isSelected) Color.White else content,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Text(
                    text = stringResource(mode.shortLabelRes()),
                    color = if (isSelected) content else content.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun VolumeBar(volume: Float, content: Color, onChange: (Float) -> Unit) {
    val currentOnChange by rememberUpdatedState(onChange)
    // Follows the finger: the phone only has a few volume steps.
    var dragged by remember { mutableStateOf<Float?>(null) }
    val shown = dragged ?: volume
    val label = stringResource(R.string.quick_panel_volume_label)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(CircleShape)
            .background(content.copy(alpha = 0.1f))
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(volume, 0f..1f)
                setProgress { currentOnChange(it.coerceIn(0f, 1f)); true }
            }
            .pointerInput(Unit) {
                detectTapGestures { currentOnChange((it.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragged = (it.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { dragged = null },
                    onDragCancel = { dragged = null },
                ) { change, _ ->
                    change.consume()
                    val new = (change.position.x / size.width).coerceIn(0f, 1f)
                    dragged = new
                    currentOnChange(new)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(shown)
                .fillMaxHeight()
                .background(Color.White.copy(alpha = 0.9f)),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
            contentDescription = null,
            tint = if (shown > 0.12f) Color(0xFF3A3A3C) else content,
            modifier = Modifier
                .padding(start = 18.dp)
                .size(24.dp),
        )
    }
}

@Composable
private fun ToggleTile(
    toggle: QuickControls.Toggle,
    content: Color,
    onToggle: (QuickControls.Control, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = toggle.control.style()
    val circle by animateColorAsState(if (toggle.isOn) style.color else content.copy(alpha = 0.12f), label = "toggleCircle")
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(26.dp))
            .background(content.copy(alpha = 0.07f))
            .toggleable(value = toggle.isOn, role = Role.Switch) { onToggle(toggle.control, it) }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(circle, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(style.icon),
                contentDescription = null,
                tint = if (toggle.isOn) Color.White else content,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(
                text = stringResource(style.label),
                color = content,
                fontSize = 14.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = toggle.detail(LocalContext.current)
                    ?: stringResource(if (toggle.isOn) R.string.quick_toggle_on else R.string.quick_toggle_off),
                color = content.copy(alpha = 0.6f),
                fontSize = 12.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private class ToggleStyle(@StringRes val label: Int, @DrawableRes val icon: Int, val color: Color = Accent)

private fun QuickControls.Control.style(): ToggleStyle = when (this) {
    QuickControls.Control.CONVERSATION -> ToggleStyle(R.string.conversation_awareness_label, R.drawable.ic_tile_conversation)
    QuickControls.Control.HEART_RATE -> ToggleStyle(R.string.heart_rate_title, R.drawable.ic_tile_heart_rate, HeartRed)
    QuickControls.Control.LIVE_LISTEN -> ToggleStyle(R.string.live_listen_title, R.drawable.ic_tile_live_listen)
    QuickControls.Control.PERSONALIZED_VOLUME ->
        ToggleStyle(R.string.device_settings_personalized_volume_label, R.drawable.ic_quick_volume)
    QuickControls.Control.EQUALIZER -> ToggleStyle(R.string.device_settings_equalizer_label, R.drawable.ic_quick_equalizer)
    QuickControls.Control.SLEEP -> ToggleStyle(R.string.quick_toggle_sleep_label, R.drawable.ic_quick_sleep)
}

@Preview2
@Composable
internal fun QuickPanelPreview() = PreviewWrapper {
    QuickPanel(
        state = QuickPanelViewModel.State(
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
            modes = AapSetting.AncMode.Value.entries,
            currentMode = AapSetting.AncMode.Value.ON,
            volume = 0.6f,
        ),
        isBlurred = false,
        onModeSelected = {},
        onVolumeChange = {},
        onToggle = { _, _ -> },
        onConnect = {},
        onOpenApp = {},
    )
}

@Preview2
@Composable
private fun QuickPanelDisconnectedPreview() = PreviewWrapper {
    QuickPanel(
        state = QuickPanelViewModel.State(QuickControls.State(MockPodDataProvider.dualPodMonitored(), emptyList())),
        isBlurred = false,
        onModeSelected = {},
        onVolumeChange = {},
        onToggle = { _, _ -> },
        onConnect = {},
        onOpenApp = {},
    )
}
