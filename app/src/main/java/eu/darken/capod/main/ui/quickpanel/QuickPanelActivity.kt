package eu.darken.capod.main.ui.quickpanel

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.common.compose.setGlassBackground
import eu.darken.capod.common.theming.CapodTheme
import eu.darken.capod.common.uix.Activity2
import eu.darken.capod.common.upgrade.UpgradeRepo
import eu.darken.capod.main.core.GeneralSettings
import eu.darken.capod.main.core.currentThemeState
import eu.darken.capod.main.core.themeStateInEffect
import eu.darken.capod.main.ui.MainActivity
import eu.darken.capod.main.ui.tile.AncTileService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The panel for phones whose quick settings can't show it themselves, see [QuickPanelDetail]. Also starts Live Listen
 * for the tiles, without showing anything: the microphone can only be opened by something on screen.
 */
@AndroidEntryPoint
class QuickPanelActivity : Activity2() {

    @Inject lateinit var generalSettings: GeneralSettings
    @Inject lateinit var upgradeRepo: UpgradeRepo

    private var isBlurred by mutableStateOf(false)
    private var startLiveListen by mutableStateOf(false)

    /** Only here for Live Listen. */
    private var isInvisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (openAppInfoForAncTile(intent)) return
        isInvisible = intent.getBooleanExtra(EXTRA_START_LIVE_LISTEN, false)
        // The panel is dark in light mode too, like the quick settings.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (!isInvisible && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setGlassBackground(cornerPx = 0f, blurRadiusDp = PANEL_BLUR_RADIUS_DP) { isBlurred = it }
        }
        if (savedInstanceState == null) startLiveListen = intent.getBooleanExtra(EXTRA_START_LIVE_LISTEN, false)

        setContent {
            val themeFlow = remember { generalSettings.themeStateInEffect(upgradeRepo) }
            val initialTheme = remember { generalSettings.currentThemeState }
            val themeState by themeFlow.collectAsStateWithLifecycle(initialValue = initialTheme)
            val vm: QuickPanelViewModel = hiltViewModel()
            val state by vm.state.collectAsStateWithLifecycle(initialValue = null)

            val microphonePermission = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) vm.setControl(QuickControls.Control.LIVE_LISTEN, true)
                finishIfInvisible()
            }
            val onToggle = { control: QuickControls.Control, isOn: Boolean ->
                val needsPermission = control == QuickControls.Control.LIVE_LISTEN && isOn &&
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                if (needsPermission) {
                    microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    vm.setControl(control, isOn)
                    finishIfInvisible()
                }
            }

            LaunchedEffect(startLiveListen) {
                if (startLiveListen) {
                    startLiveListen = false
                    onToggle(QuickControls.Control.LIVE_LISTEN, true)
                }
            }
            LaunchedEffect(vm) {
                vm.events.collect { event ->
                    open(event.toIntent(this@QuickPanelActivity))
                }
            }

            CapodTheme(state = themeState) {
                state?.takeUnless { isInvisible }?.let {
                    QuickPanel(
                        state = it,
                        isBlurred = isBlurred,
                        onModeSelected = { mode -> vm.setMode(mode) },
                        onVolumeChange = { volume -> vm.setVolume(volume) },
                        onPresetSelected = { preset -> vm.setPreset(preset) },
                        onToggle = onToggle,
                        onConnect = { vm.connect() },
                        onClose = { finish() },
                        onOpenApp = { open(Intent(this, MainActivity::class.java)) },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (openAppInfoForAncTile(intent)) return
        startLiveListen = intent.getBooleanExtra(EXTRA_START_LIVE_LISTEN, false)
    }

    /** Leaves the service the moment it needs to open the microphone while the app is still on screen. */
    private fun finishIfInvisible() {
        if (!isInvisible) return
        lifecycleScope.launch {
            delay(LIVE_LISTEN_START_MS)
            finish()
        }
    }

    /** Holding the original noise control tile opens the app info, as if this activity did not exist. */
    private fun openAppInfoForAncTile(intent: Intent): Boolean {
        val tile = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        if (tile?.className != AncTileService::class.java.name) return false
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        return true
    }

    private fun open(intent: Intent) {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private const val LIVE_LISTEN_START_MS = 700L
        private const val EXTRA_START_LIVE_LISTEN = "start_live_listen"
        private const val ACTION_START_LIVE_LISTEN = "eu.darken.capod.action.START_LIVE_LISTEN"

        fun intent(context: Context, startLiveListen: Boolean = false): Intent =
            Intent(context, QuickPanelActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (startLiveListen) {
                    // Extras alone don't tell pending intents apart.
                    action = ACTION_START_LIVE_LISTEN
                    putExtra(EXTRA_START_LIVE_LISTEN, true)
                }
            }
    }
}

internal const val PANEL_BLUR_RADIUS_DP = 60

internal fun QuickPanelController.Event.toIntent(context: Context): Intent = when (this) {
    QuickPanelController.Event.OpenBluetoothSettings -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
    QuickPanelController.Event.OpenUpgrade -> Intent(context, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_NAVIGATE_TO_UPGRADE, true)
}
