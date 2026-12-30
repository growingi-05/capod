package eu.darken.capod.main.ui.heartrate

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.common.compose.setGlassBackground
import eu.darken.capod.common.datastore.valueBlocking
import eu.darken.capod.common.theming.CapodTheme
import eu.darken.capod.common.uix.Activity2
import eu.darken.capod.common.upgrade.UpgradeRepo
import eu.darken.capod.main.core.GeneralSettings
import eu.darken.capod.main.core.currentThemeState
import eu.darken.capod.main.core.themeStateInEffect
import eu.darken.capod.reaction.ui.popup.POPUP_CORNER
import eu.darken.capod.reaction.ui.popup.PopUpBackground
import javax.inject.Inject

/**
 * The heart rate in a card like the one for an opened case. Unlike the panel in the quick settings it can change while
 * it is open. An activity, because the quick settings close for one and would cover an overlay.
 */
@AndroidEntryPoint
class HeartRatePopUpActivity : Activity2() {

    @Inject lateinit var generalSettings: GeneralSettings
    @Inject lateinit var upgradeRepo: UpgradeRepo

    private var background by mutableStateOf(PopUpBackground.SOLID)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        // Creates the decor view, which resets the size, so the layout comes after it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && generalSettings.isPopUpGlassEnabled.valueBlocking) {
            window.setGlassBackground(POPUP_CORNER.value * density) { isBlurred ->
                background = if (isBlurred) PopUpBackground.GLASS else PopUpBackground.GLASS_WITHOUT_BLUR
            }
        }

        setContent {
            val themeFlow = remember { generalSettings.themeStateInEffect(upgradeRepo) }
            val initialTheme = remember { generalSettings.currentThemeState }
            val themeState by themeFlow.collectAsStateWithLifecycle(initialValue = initialTheme)
            val vm: HeartRatePopUpViewModel = hiltViewModel()
            val state by vm.state.collectAsStateWithLifecycle(initialValue = HeartRateViewModel.State())
            CapodTheme(state = themeState) {
                HeartRatePopUp(
                    state = state,
                    background = background,
                    onMeasuringChange = { vm.setMeasuring(it) },
                    onClose = { finish() },
                )
            }
        }

        window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        window.setLayout(
            minOf(resources.displayMetrics.widthPixels - (2 * MARGIN_DP * density).toInt(), (MAX_WIDTH_DP * density).toInt()),
            WindowManager.LayoutParams.WRAP_CONTENT,
        )
        window.attributes = window.attributes.apply { y = (BOTTOM_MARGIN_DP * density).toInt() }
        setFinishOnTouchOutside(true)
    }

    companion object {
        private const val MARGIN_DP = 36
        private const val MAX_WIDTH_DP = 376
        private const val BOTTOM_MARGIN_DP = 32

        fun intent(context: Context): Intent = Intent(context, HeartRatePopUpActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
