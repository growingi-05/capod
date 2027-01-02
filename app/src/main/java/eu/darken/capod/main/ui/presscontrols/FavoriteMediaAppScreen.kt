package eu.darken.capod.main.ui.presscontrols

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.twotone.ArrowBack
import androidx.compose.material.icons.twotone.LibraryMusic
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.darken.capod.R
import eu.darken.capod.common.compose.Preview2
import eu.darken.capod.common.compose.PreviewWrapper
import eu.darken.capod.common.error.ErrorEventHandler
import eu.darken.capod.common.navigation.NavigationEventHandler
import eu.darken.capod.common.permissions.Permission
import eu.darken.capod.common.settings.InfoBoxType
import eu.darken.capod.common.settings.SettingsInfoBox
import eu.darken.capod.common.settings.SettingsSection
import eu.darken.capod.common.settings.SettingsSwitchItem

@Composable
fun FavoriteMediaAppScreenHost(vm: FavoriteMediaAppViewModel = hiltViewModel()) {
    ErrorEventHandler(vm)
    NavigationEventHandler(vm)

    val context = LocalContext.current
    var canStartApps by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.refreshAccess()
        canStartApps = Permission.IGNORE_BATTERY_OPTIMIZATION.isGranted(context)
    }

    val state by vm.state.collectAsStateWithLifecycle(initialValue = null)
    state?.let {
        FavoriteMediaAppScreen(
            state = it,
            canStartApps = canStartApps,
            onNavigateUp = { vm.navUp() },
            onEnabledChange = { enabled ->
                vm.setEnabled(enabled)
                if (enabled && !it.hasAccess) context.openNotificationAccess()
            },
            onSelect = { app -> vm.select(app.packageName) },
            onGrantAccess = { context.openNotificationAccess() },
            onOpenAppInfo = { context.openAppInfo() },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoriteMediaAppScreen(
    state: FavoriteMediaAppViewModel.State,
    canStartApps: Boolean,
    onNavigateUp: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onSelect: (FavoriteMediaAppViewModel.App) -> Unit,
    onGrantAccess: () -> Unit,
    onOpenAppInfo: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.press_favorite_app_label)) },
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
            item("switch") {
                SettingsSection {
                    SettingsSwitchItem(
                        icon = Icons.TwoTone.LibraryMusic,
                        title = stringResource(R.string.press_favorite_app_switch_label),
                        subtitle = null,
                        checked = state.isEnabled,
                        onCheckedChange = onEnabledChange,
                    )
                    if (state.isEnabled && !state.hasAccess) {
                        AccessHint(
                            text = stringResource(R.string.press_extras_music_access_hint),
                            onGrant = onGrantAccess,
                            onOpenAppInfo = onOpenAppInfo,
                        )
                    }
                    if (state.isEnabled && !canStartApps) {
                        SettingsInfoBox(
                            text = stringResource(R.string.press_favorite_app_battery_hint),
                            type = InfoBoxType.WARNING,
                            action = {
                                TextButton(onClick = onOpenAppInfo) {
                                    Text(stringResource(R.string.press_extras_app_info_action))
                                }
                            },
                        )
                    }
                }
            }
            item("description") {
                Text(
                    text = stringResource(R.string.press_favorite_app_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 12.dp),
                )
            }
            item("apps") {
                if (state.apps.isEmpty()) {
                    SettingsInfoBox(text = stringResource(R.string.press_favorite_app_empty))
                } else {
                    SettingsSection(modifier = Modifier.selectableGroup()) {
                        state.apps.forEach { app ->
                            AppRow(
                                app = app,
                                isSelected = app.packageName == state.selected,
                                isEnabled = state.isEnabled,
                                onClick = { onSelect(app) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppRow(
    app: FavoriteMediaAppViewModel.App,
    isSelected: Boolean,
    isEnabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = isSelected, enabled = isEnabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .alpha(if (isEnabled) 1f else 0.38f),
    ) {
        RadioButton(selected = isSelected, onClick = null)
        val iconModifier = Modifier
            .padding(start = 16.dp)
            .size(36.dp)
        if (app.icon != null) {
            Image(
                bitmap = remember(app.icon) { app.icon.asImageBitmap() },
                contentDescription = null,
                modifier = iconModifier,
            )
        } else {
            Spacer(modifier = iconModifier)
        }
        Text(
            text = app.label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

@Preview2
@Composable
private fun FavoriteMediaAppScreenPreview() = PreviewWrapper {
    FavoriteMediaAppScreen(
        state = FavoriteMediaAppViewModel.State(
            isEnabled = true,
            hasAccess = true,
            selected = "music",
            apps = listOf(
                FavoriteMediaAppViewModel.App("music", "Music", icon = null),
                FavoriteMediaAppViewModel.App("video", "Video", icon = null),
            ),
        ),
        canStartApps = false,
        onNavigateUp = {},
        onEnabledChange = {},
        onSelect = {},
        onGrantAccess = {},
        onOpenAppInfo = {},
    )
}
