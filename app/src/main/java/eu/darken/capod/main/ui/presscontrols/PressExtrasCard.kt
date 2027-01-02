package eu.darken.capod.main.ui.presscontrols

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.LibraryMusic
import androidx.compose.material.icons.twotone.MusicNote
import androidx.compose.material.icons.twotone.PhotoCamera
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.darken.capod.R
import eu.darken.capod.common.compose.Preview2
import eu.darken.capod.common.compose.PreviewWrapper
import eu.darken.capod.common.hasApiLevel
import eu.darken.capod.common.music.MusicSessionControl
import eu.darken.capod.common.music.MusicSessionListenerService
import eu.darken.capod.common.navigation.NavigationEventHandler
import eu.darken.capod.common.settings.InfoBoxType
import eu.darken.capod.common.settings.SettingsInfoBox
import eu.darken.capod.common.settings.SettingsPreferenceItem
import eu.darken.capod.common.settings.SettingsSection
import eu.darken.capod.common.settings.SettingsSwitchItem
import eu.darken.capod.monitor.core.aap.PressDiagnostics
import eu.darken.capod.pods.core.apple.aap.protocol.StemPressEvent
import eu.darken.capod.reaction.core.stem.StemAction
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun PressExtrasCardHost(vm: PressExtrasViewModel = hiltViewModel()) {
    val context = LocalContext.current
    NavigationEventHandler(vm)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshAccess() }

    val state by vm.state.collectAsStateWithLifecycle(initialValue = null)
    state?.let {
        PressExtrasCard(
            state = it,
            onMusicChange = { enabled ->
                vm.setMusicEnabled(enabled)
                if (enabled && !it.music.hasAccess) context.openNotificationAccess()
            },
            onCameraChange = { enabled ->
                vm.setCameraEnabled(enabled)
                if (enabled && it.camera?.hasAccess == false) context.openAccessibility()
            },
            onGrantMusicAccess = { context.openNotificationAccess() },
            onGrantCameraAccess = { context.openAccessibility() },
            onOpenFavoriteApp = { vm.openFavoriteApp() },
            onOpenAppInfo = { context.openAppInfo() },
            onCopyCameraButtons = { buttons ->
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("CAPod", buttons))
            },
        )
    }
}

internal fun Context.openNotificationAccess() {
    val component = ComponentName(this, MusicSessionListenerService::class.java)
    val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
    val intent = detail.takeIf { hasApiLevel(30) && it.resolveActivity(packageManager) != null }
        ?: Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    startActivity(intent)
}

internal fun Context.openAppInfo() = startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri())
)

private fun Context.openAccessibility() = startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

@Composable
fun PressExtrasCard(
    state: PressExtrasViewModel.State,
    onMusicChange: (Boolean) -> Unit = {},
    onCameraChange: (Boolean) -> Unit = {},
    onGrantMusicAccess: () -> Unit = {},
    onGrantCameraAccess: () -> Unit = {},
    onOpenFavoriteApp: () -> Unit = {},
    onOpenAppInfo: () -> Unit = {},
    onCopyCameraButtons: (String) -> Unit = {},
) {
    SettingsSection {
        SettingsSwitchItem(
            icon = Icons.TwoTone.MusicNote,
            title = stringResource(R.string.press_extras_music_label),
            subtitle = stringResource(R.string.press_extras_music_description),
            checked = state.music.isEnabled,
            onCheckedChange = onMusicChange,
        )
        if (state.music.isEnabled && !state.music.hasAccess) {
            AccessHint(
                text = stringResource(R.string.press_extras_music_access_hint),
                onGrant = onGrantMusicAccess,
                onOpenAppInfo = onOpenAppInfo,
            )
        }
        SettingsPreferenceItem(
            icon = Icons.TwoTone.LibraryMusic,
            title = stringResource(R.string.press_favorite_app_label),
            subtitle = stringResource(R.string.press_favorite_app_summary),
            value = state.favoriteApp ?: stringResource(R.string.general_state_off_label),
            showValueArrow = false,
            onClick = onOpenFavoriteApp,
        )
        if (state.camera != null) {
            SettingsSwitchItem(
                icon = Icons.TwoTone.PhotoCamera,
                title = stringResource(R.string.press_extras_camera_label),
                subtitle = stringResource(R.string.press_extras_camera_description),
                checked = state.camera.isEnabled,
                onCheckedChange = onCameraChange,
            )
            if (state.camera.isEnabled && !state.camera.hasAccess) {
                AccessHint(
                    text = stringResource(R.string.press_extras_camera_access_hint),
                    onGrant = onGrantCameraAccess,
                    onOpenAppInfo = onOpenAppInfo,
                )
            }
            if (state.missedCameraButtons != null) {
                SettingsInfoBox(
                    text = stringResource(R.string.press_extras_camera_missed_hint),
                    type = InfoBoxType.WARNING,
                    action = {
                        TextButton(onClick = { onCopyCameraButtons(state.missedCameraButtons) }) {
                            Text(stringResource(R.string.press_extras_camera_missed_action))
                        }
                    },
                )
            }
        }
        if (state.lastPress != null) LastPress(state.lastPress)
    }
}

/** Android blocks both kinds of access for apps from outside a store until the user allows it in the app info. */
@Composable
internal fun AccessHint(text: String, onGrant: () -> Unit, onOpenAppInfo: () -> Unit) {
    SettingsInfoBox(
        text = text + "\n\n" + stringResource(R.string.press_extras_restricted_settings_hint),
        type = InfoBoxType.WARNING,
        action = {
            Row {
                TextButton(onClick = onOpenAppInfo) { Text(stringResource(R.string.press_extras_app_info_action)) }
                TextButton(onClick = onGrant) { Text(stringResource(R.string.press_extras_grant_action)) }
            }
        },
    )
}

@Composable
private fun LastPress(entry: PressDiagnostics.Entry) {
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM)
        .withZone(ZoneId.systemDefault())
        .format(entry.at)
    val pressType = stringResource(
        when (entry.pressType) {
            StemPressEvent.PressType.SINGLE -> R.string.press_controls_single_press
            StemPressEvent.PressType.DOUBLE -> R.string.press_controls_double_press
            StemPressEvent.PressType.TRIPLE -> R.string.press_controls_triple_press
            StemPressEvent.PressType.LONG -> R.string.press_controls_long_press
        }
    )
    val result = when (val outcome = entry.outcome) {
        PressDiagnostics.Outcome.Photo -> stringResource(R.string.press_extras_result_photo)
        PressDiagnostics.Outcome.Handled -> entry.action.label()
        is PressDiagnostics.Outcome.MediaKey ->
            stringResource(R.string.press_extras_result_media_key, entry.action.label())

        is PressDiagnostics.Outcome.MusicApp -> {
            val sent = stringResource(R.string.press_extras_result_music_app, entry.action.label(), outcome.label)
            when (outcome.isPlaying) {
                null -> sent
                true -> "$sent (${stringResource(R.string.press_extras_session_playing)})"
                false -> "$sent (${stringResource(R.string.press_extras_session_paused)})"
            }
        }
    }
    val sessions = when (val outcome = entry.outcome) {
        is PressDiagnostics.Outcome.MediaKey -> outcome.sessions
        is PressDiagnostics.Outcome.MusicApp -> outcome.sessions
        else -> emptyList()
    }.map { session ->
        val details = listOfNotNull(
            stringResource(
                if (session.isPlaying) R.string.press_extras_session_playing else R.string.press_extras_session_paused
            ),
            if (session.isGame) stringResource(R.string.press_extras_session_game) else null,
        )
        "${session.label} (${details.joinToString()})"
    }

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            text = stringResource(R.string.press_extras_last_press_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(text = "$time, $pressType", style = MaterialTheme.typography.bodyMedium)
        Text(text = result, style = MaterialTheme.typography.bodyMedium)
        if (sessions.isNotEmpty()) {
            Text(
                text = stringResource(R.string.press_extras_sessions, sessions.joinToString()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Preview2
@Composable
private fun PressExtrasCardPreview() = PreviewWrapper {
    PressExtrasCard(
        state = PressExtrasViewModel.State(
            music = PressExtrasViewModel.Feature(isEnabled = true, hasAccess = true),
            favoriteApp = "Music",
            camera = PressExtrasViewModel.Feature(isEnabled = true, hasAccess = false),
            lastPress = PressDiagnostics.Entry(
                at = Instant.EPOCH,
                pressType = StemPressEvent.PressType.SINGLE,
                action = StemAction.PlayPause,
                outcome = PressDiagnostics.Outcome.MusicApp(
                    label = "Music",
                    sessions = listOf(
                        MusicSessionControl.SessionInfo("Game", isPlaying = true, isGame = true),
                        MusicSessionControl.SessionInfo("Music", isPlaying = false, isGame = false),
                    ),
                    isPlaying = true,
                ),
            ),
        ),
    )
}
