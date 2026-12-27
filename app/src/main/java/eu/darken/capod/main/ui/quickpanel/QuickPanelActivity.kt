package eu.darken.capod.main.ui.quickpanel

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.common.compose.setGlassBackground
import eu.darken.capod.common.theming.CapodTheme
import eu.darken.capod.common.uix.Activity2
import eu.darken.capod.common.upgrade.UpgradeRepo
import eu.darken.capod.main.core.GeneralSettings
import eu.darken.capod.main.core.currentThemeState
import eu.darken.capod.main.core.themeStateInEffect
import eu.darken.capod.main.ui.MainActivity
import javax.inject.Inject
import kotlin.math.roundToInt

/** The panel that opens on holding one of the quick settings tiles. */
@AndroidEntryPoint
class QuickPanelActivity : Activity2() {

    @Inject lateinit var generalSettings: GeneralSettings
    @Inject lateinit var upgradeRepo: UpgradeRepo

    private var isBlurred by mutableStateOf(false)
    private var startLiveListen by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        // First, because creating the decor view resets the size of a floating window.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setGlassBackground(QUICK_PANEL_CORNER.value * density) { isBlurred = it }
        }
        window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        window.attributes = window.attributes.apply { y = (MARGIN_DP * density).roundToInt() }
        window.setLayout(
            minOf(
                resources.displayMetrics.widthPixels - (2 * MARGIN_DP * density).roundToInt(),
                (MAX_WIDTH_DP * density).roundToInt(),
            ),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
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
            }
            val onToggle = { control: QuickControls.Control, isOn: Boolean ->
                val needsPermission = control == QuickControls.Control.LIVE_LISTEN && isOn &&
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                if (needsPermission) {
                    microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    vm.setControl(control, isOn)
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
                    when (event) {
                        QuickPanelViewModel.Event.OpenBluetoothSettings -> open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        QuickPanelViewModel.Event.OpenUpgrade -> open(
                            Intent(this@QuickPanelActivity, MainActivity::class.java)
                                .putExtra(MainActivity.EXTRA_NAVIGATE_TO_UPGRADE, true)
                        )
                    }
                }
            }

            CapodTheme(state = themeState) {
                state?.let {
                    QuickPanel(
                        state = it,
                        isBlurred = isBlurred,
                        onModeSelected = { mode -> vm.setMode(mode) },
                        onVolumeChange = { volume -> vm.setVolume(volume) },
                        onToggle = onToggle,
                        onConnect = { vm.connect() },
                        onOpenApp = { open(Intent(this, MainActivity::class.java)) },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        startLiveListen = intent.getBooleanExtra(EXTRA_START_LIVE_LISTEN, false)
    }

    private fun open(intent: Intent) {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private const val MARGIN_DP = 12
        private const val MAX_WIDTH_DP = 420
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
