package org.temoin.essai.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.temoin.essai.CameraWindow
import org.temoin.essai.R

/** Ce que la fenêtre a à dire, par-dessus tout : un message bref, ou pourquoi elle refuse les touchers (Android 11). */
@Composable
fun Alone(window: CameraWindow, content: @Composable () -> Unit) = Box {
    content()
    val said = window.said
    LaunchedEffect(said) {
        if (said == null) return@LaunchedEffect
        delay(4_000)
        window.heard()
    }
    if (window.covered) Above(stringResource(R.string.covered), Colors.Record)
    else if (said != null) Above(said.text, Colors.Line)
}

@Composable
private fun BoxScope.Above(text: String, color: Color) = Text(
    text,
    Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(16.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }
        .background(color, RoundedCornerShape(16.dp)).padding(16.dp),
    fontSize = 18.sp, fontWeight = FontWeight.Medium,
)

/** Le carré lu est celui d'un autre ordinateur que le sien. */
@Composable
fun StrangerScreen(onAnswer: (Boolean) -> Unit) = Column(
    Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding().padding(24.dp),
    Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
) {
    Text(stringResource(R.string.link_other), fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
    Text(stringResource(R.string.link_other_text), fontSize = 18.sp, lineHeight = 24.sp)
    MainButton(stringResource(R.string.link_other_no), Modifier.fillMaxWidth()) { onAnswer(false) }
    SecondButton(stringResource(R.string.link_other_yes), Modifier.fillMaxWidth()) { onAnswer(true) }
}
