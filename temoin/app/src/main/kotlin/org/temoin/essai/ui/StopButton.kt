package org.temoin.essai.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private const val HOLD_NS = 800_000_000L

/**
 * S'arrête en gardant le doigt appuyé : l'anneau se remplit. Un appui trop court n'arrête rien et le dit.
 * [tick] : l'arrêt se sent.
 */
@Composable
fun StopButton(
    description: String, onShort: () -> Unit, onStop: () -> Unit, tick: Boolean, modifier: Modifier = Modifier,
) {
    val short by rememberUpdatedState(onShort)
    val stop by rememberUpdatedState(onStop)
    val vibrate by rememberUpdatedState(tick)
    val haptic = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    var filled by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(pressed) {
        filled = 0f
        if (!pressed) return@LaunchedEffect
        // Compté en vrai temps : chez qui a coupé les animations, elle serait instantanée et un appui court arrêterait.
        val began = withFrameNanos { it }
        while (filled < 1f) filled = withFrameNanos { ((it - began).toFloat() / HOLD_NS).coerceAtMost(1f) }
        if (vibrate) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        stop()
    }
    Canvas(
        modifier.size(84.dp).semantics {
            role = Role.Button
            contentDescription = description
            onClick { short(); true }
            onLongClick { stop(); true }
        }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                pressed = true
                waitForUpOrCancellation()
                if (filled < 1f) short()
                pressed = false
            }
        },
    ) {
        val ring = 5.dp.toPx()
        val inner = Size(size.width - ring, size.height - ring)
        drawCircle(Colors.Text, (size.width - ring) / 2, style = Stroke(ring))
        drawArc(Colors.Record, -90f, 360 * filled, false, Offset(ring / 2, ring / 2), inner,
            style = Stroke(ring, cap = StrokeCap.Round))
        val side = 34.dp.toPx()
        drawRoundRect(Colors.Record, center - Offset(side / 2, side / 2), Size(side, side), CornerRadius(8.dp.toPx()))
    }
}
