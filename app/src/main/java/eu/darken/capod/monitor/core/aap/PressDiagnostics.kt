package eu.darken.capod.monitor.core.aap

import eu.darken.capod.common.music.MusicSessionControl
import eu.darken.capod.pods.core.apple.aap.protocol.StemPressEvent
import eu.darken.capod.reaction.core.stem.StemAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** What happened to the most recent press, so a user can report it from the phone. Kept in memory only. */
@Singleton
class PressDiagnostics @Inject constructor() {

    data class Entry(
        val at: Instant,
        val pressType: StemPressEvent.PressType,
        val action: StemAction,
        val outcome: Outcome,
    )

    sealed interface Outcome {
        data object Photo : Outcome
        data object Handled : Outcome
        /** Went to a music app. [isPlaying] is null until the app had time to react. */
        data class MusicApp(
            val label: String,
            val sessions: List<MusicSessionControl.SessionInfo>,
            val isPlaying: Boolean? = null,
        ) : Outcome
        /** Sent as a media key, the system picks the receiver. */
        data class MediaKey(val sessions: List<MusicSessionControl.SessionInfo> = emptyList()) : Outcome
    }

    private val _last = MutableStateFlow<Entry?>(null)
    val last: StateFlow<Entry?> = _last.asStateFlow()

    fun record(entry: Entry) {
        _last.value = entry
    }

    /** Replaces [old], unless another press happened since. */
    fun update(old: Entry, new: Entry) {
        _last.compareAndSet(old, new)
    }
}
