package eu.darken.capod.main.ui.presscontrols

import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.datastore.value
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.music.MediaApps
import eu.darken.capod.common.music.MusicSessionControl
import eu.darken.capod.common.uix.ViewModel4
import eu.darken.capod.main.core.GeneralSettings
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject

@HiltViewModel
class FavoriteMediaAppViewModel @Inject constructor(
    dispatcherProvider: DispatcherProvider,
    private val generalSettings: GeneralSettings,
    private val musicSessionControl: MusicSessionControl,
    private val mediaApps: MediaApps,
) : ViewModel4(dispatcherProvider) {

    private val apps = flow {
        val items = mediaApps.installed().map { app ->
            App(
                packageName = app.packageName,
                label = app.label,
                icon = mediaApps.iconOf(app.packageName)?.toBitmap(ICON_SIZE_PX, ICON_SIZE_PX),
            )
        }
        emit(items)
    }.flowOn(dispatcherProvider.IO)

    val state = combine(
        generalSettings.isFavoriteMediaAppEnabled.flow,
        generalSettings.favoriteMediaApp.flow,
        musicSessionControl.hasAccess,
        apps,
    ) { isEnabled, selected, hasAccess, apps ->
        State(isEnabled = isEnabled, hasAccess = hasAccess, selected = selected, apps = apps)
    }.asLiveState()

    data class App(val packageName: String, val label: String, val icon: Bitmap?)

    data class State(
        val isEnabled: Boolean = false,
        val hasAccess: Boolean = false,
        val selected: String = "",
        val apps: List<App> = emptyList(),
    )

    fun refreshAccess() = musicSessionControl.refreshAccess()

    fun setEnabled(enabled: Boolean) = launch {
        log(TAG, INFO) { "setEnabled($enabled)" }
        generalSettings.isFavoriteMediaAppEnabled.value(enabled)
    }

    fun select(packageName: String) = launch {
        log(TAG, INFO) { "select($packageName)" }
        generalSettings.favoriteMediaApp.value(packageName)
    }

    companion object {
        private val TAG = logTag("FavoriteMediaApp", "VM")
        private const val ICON_SIZE_PX = 144
    }
}
