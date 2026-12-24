package org.temoin.essai.ui

import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.temoin.essai.R
import org.temoin.essai.take.Video

/** Lecture dans l'application, avec le lecteur d'Android : aucune autre application ne voit la vidéo. */
@Composable
fun PlayerScreen(video: Video, onBack: () -> Unit, onFailed: (String) -> Unit) = Box(
    Modifier.fillMaxSize().background(Color.Black), Alignment.Center,
) {
    AndroidView(factory = { context ->
        // Le cadre centre la vidéo, qui prend toute la place possible en gardant ses proportions.
        val player = VideoView(context).apply {
            setMediaController(MediaController(context).also { it.setAnchorView(this) })
            setOnErrorListener { _, what, extra ->
                onFailed("code $what, $extra")
                true
            }
            setVideoPath(video.file.path)
            start()
        }
        FrameLayout(context).apply {
            addView(player, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        }
    }, Modifier.fillMaxSize(), onRelease = { (it.getChildAt(0) as VideoView).stopPlayback() })
    IconButton(onBack, Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(8.dp).size(48.dp)) {
        Icon(Icons.Back, stringResource(R.string.back), Modifier.size(28.dp), Color.White)
    }
}
