package eu.darken.capod.main.ui.heartrate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.darken.capod.R
import eu.darken.capod.common.compose.Preview2
import eu.darken.capod.common.compose.PreviewWrapper
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor
import eu.darken.capod.reaction.ui.popup.PopUpBackground
import eu.darken.capod.reaction.ui.popup.PopUpCard
import java.time.Instant

private val HeartColor = Color(0xFFFF3B30)

@Composable
fun HeartRatePopUp(
    state: HeartRateViewModel.State,
    background: PopUpBackground,
    onMeasuringChange: (Boolean) -> Unit,
    onClose: () -> Unit,
) = PopUpCard(title = stringResource(R.string.heart_rate_title), onClose = onClose, background = background) { textColor ->
    val measurement = state.measurement
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(R.drawable.ic_tile_heart_rate), contentDescription = null, Modifier.size(34.dp), tint = HeartColor)
            Text(
                text = (measurement as? HeartRateMonitor.State.Reading)?.bpm?.toString() ?: "--",
                color = textColor,
                fontSize = 60.sp,
                fontWeight = FontWeight.Light,
            )
            Text(
                text = stringResource(R.string.heart_rate_unit_bpm),
                color = textColor.copy(alpha = 0.6f),
                fontSize = 18.sp,
                modifier = Modifier.align(Alignment.Bottom).padding(bottom = 14.dp),
            )
        }
        Text(
            text = measurement.label(),
            color = textColor.copy(alpha = 0.6f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            // Two lines, so that the card keeps its size while it starts.
            modifier = Modifier.heightIn(min = 40.dp),
        )
        HeartRateChart(
            points = state.history.recent,
            modifier = Modifier.fillMaxWidth().height(84.dp).padding(horizontal = 4.dp, vertical = 8.dp),
            lineColor = HeartColor,
            gridColor = textColor.copy(alpha = 0.1f),
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = { onMeasuringChange(measurement == null) },
            colors = ButtonDefaults.buttonColors(containerColor = textColor.copy(alpha = 0.1f), contentColor = textColor),
        ) {
            Text(stringResource(if (measurement == null) R.string.heart_rate_start_action else R.string.heart_rate_stop_action))
        }
    }
}

@Preview2
@Composable
private fun HeartRatePopUpPreview() = PreviewWrapper {
    val history = (0L until 100L).fold(HeartRateHistory()) { acc, i ->
        acc.plus(HeartRateHistory.Point(bpm = 72 + (i % 9).toInt(), at = Instant.EPOCH.plusSeconds(i)))
    }
    HeartRatePopUp(
        state = HeartRateViewModel.State(HeartRateMonitor.State.Reading(bpm = 74, at = Instant.EPOCH), history),
        background = PopUpBackground.SOLID,
        onMeasuringChange = {},
        onClose = {},
    )
}
