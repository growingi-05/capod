package eu.darken.capod.main.ui.devicesettings.cards

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Hearing
import androidx.compose.material.icons.twotone.MonitorHeart
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import eu.darken.capod.R
import eu.darken.capod.common.compose.Preview2
import eu.darken.capod.common.compose.PreviewWrapper
import eu.darken.capod.common.settings.SettingsPreferenceItem
import eu.darken.capod.common.settings.SettingsSection

@Composable
internal fun ToolsCard(
    showHeartRate: Boolean,
    showLiveListen: Boolean,
    onHeartRateClick: () -> Unit = {},
    onLiveListenClick: () -> Unit = {},
) {
    SettingsSection(title = stringResource(R.string.device_settings_category_tools_label)) {
        if (showHeartRate) {
            SettingsPreferenceItem(
                icon = Icons.TwoTone.MonitorHeart,
                title = stringResource(R.string.heart_rate_title),
                subtitle = stringResource(R.string.heart_rate_nav_description),
                onClick = onHeartRateClick,
            )
        }
        if (showLiveListen) {
            SettingsPreferenceItem(
                icon = Icons.TwoTone.Hearing,
                title = stringResource(R.string.live_listen_title),
                subtitle = stringResource(R.string.live_listen_nav_description),
                onClick = onLiveListenClick,
            )
        }
    }
}

@Preview2
@Composable
private fun ToolsCardPreview() = PreviewWrapper {
    ToolsCard(showHeartRate = true, showLiveListen = true)
}
