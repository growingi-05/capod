package eu.darken.capod.main.ui.quickpanel

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Icon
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
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import eu.darken.capod.R

/** Filled like the bars in Samsung's quick settings. [level] is 0..1. */
@Composable
internal fun VolumeBar(
    level: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    isVertical: Boolean = false,
) {
    val currentOnChange by rememberUpdatedState(onChange)
    // Follows the finger: the phone only has a few volume steps.
    var dragged by remember { mutableStateOf<Float?>(null) }
    val shown = dragged ?: level
    val label = stringResource(R.string.quick_panel_volume_label)

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(PanelButton)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(level, 0f..1f)
                setProgress { currentOnChange(it.coerceIn(0f, 1f)); true }
            }
            .pointerInput(isVertical) {
                fun follow(change: PointerInputChange) {
                    val new = if (isVertical) 1f - change.position.y / size.height else change.position.x / size.width
                    dragged = new.coerceIn(0f, 1f).also { currentOnChange(it) }
                    change.consume()
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    try {
                        // A scroll of the panel that starts on the bar is not a volume change.
                        val start = if (isVertical) down else awaitTouchSlopOrCancellation(down.id) { change, over ->
                            if (kotlin.math.abs(over.x) > kotlin.math.abs(over.y)) change.consume()
                        }
                        if (start != null) {
                            follow(start)
                            drag(start.id) { follow(it) }
                        } else if (currentEvent.changes.none { it.pressed } && currentEvent.changes.none { it.isConsumed }) {
                            follow(down)
                        }
                    } finally {
                        dragged = null
                    }
                }
            },
        contentAlignment = if (isVertical) Alignment.BottomCenter else Alignment.CenterStart,
    ) {
        Box(
            modifier = (if (isVertical) Modifier.fillMaxWidth().fillMaxHeight(shown) else Modifier.fillMaxHeight().fillMaxWidth(shown))
                .background(PanelActive),
        )
        Icon(
            imageVector = if (shown > 0f) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
            contentDescription = null,
            tint = if (shown > ICON_COVERED_AT) PanelOnActive else Color.White,
            modifier = Modifier
                .padding(if (isVertical) 16.dp else 18.dp)
                .size(24.dp),
        )
    }
}

private const val ICON_COVERED_AT = 0.14f
