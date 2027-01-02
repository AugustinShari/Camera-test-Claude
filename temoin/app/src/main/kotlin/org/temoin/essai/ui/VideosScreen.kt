package org.temoin.essai.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.essai.R
import org.temoin.essai.take.Unfinished
import org.temoin.essai.take.Video
import org.temoin.essai.take.Whereabouts
import java.time.LocalDate

class VideoActions(
    val back: () -> Unit = {},
    val play: (Video) -> Unit = {},
    val share: (Video) -> Unit = {},
    val shareDiagnostic: ((Video) -> Unit)? = {}, // null : le diagnostic est coupé
    val delete: (List<Video>) -> Unit = {},
    /** Null : aucun ordinateur relié. */
    val sendAgain: ((Video) -> Unit)? = null,
    val picture: suspend (Video) -> Bitmap? = { null },
)

/**
 * Retrouver ses vidéos. [videos] null : lecture en cours. [waitsWifi] : la haute qualité attend un Wi-Fi. [refused] :
 * plus rien ne partira sans relier à nouveau l'ordinateur.
 */
@Composable
fun VideosScreen(
    videos: List<Video>?, waitsWifi: Boolean, actions: VideoActions, today: LocalDate = LocalDate.now(),
    refused: Boolean = false,
) {
    var asking by remember(videos) { mutableStateOf<List<Video>?>(null) }
    asking?.let { chosen ->
        BackHandler { asking = null }
        DeleteScreen(chosen, all = chosen === videos, { asking = null }, actions.delete)
        return
    }
    var open by remember(videos?.firstOrNull()?.take) { mutableStateOf(videos?.firstOrNull()?.take) }
    Column(Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding()) {
        ScreenTitle(stringResource(R.string.videos), actions.back)
        if (videos?.isEmpty() == true) {
            Text(stringResource(R.string.videos_none), Modifier.padding(24.dp), fontSize = 18.sp)
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(videos.orEmpty(), key = { it.take }) { v ->
                VideoCard(v, v.take == open, { open = v.take }, { asking = listOf(v) }, today, actions) {
                    Where(v.where, waitsWifi, refused)
                }
            }
            if (!videos.isNullOrEmpty()) item {
                SecondButton(stringResource(R.string.delete_all), Modifier.fillMaxWidth()) { asking = videos }
            }
        }
    }
}

@Composable
private fun VideoCard(
    video: Video, open: Boolean, onOpen: () -> Unit, onDelete: () -> Unit, today: LocalDate,
    actions: VideoActions, state: @Composable () -> Unit,
) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Colors.Panel)
        .clickable(enabled = !open, onClick = onOpen).padding(16.dp),
    Arrangement.spacedBy(14.dp),
) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Picture(video, actions)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text(whenText(video.at, today), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(lengthText(video.durationMs), color = Colors.Mute, fontSize = 16.sp)
            state()
        }
        if (!open) Icon(Icons.Next, null, Modifier.size(22.dp), Colors.Mute)
    }
    if (!open) return@Column
    if (video.unfinished != null) Text(stringResource(whyUnfinished(video.unfinished)), fontSize = 16.sp)
    else MainButton(stringResource(R.string.play), Modifier.fillMaxWidth()) { actions.play(video) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (video.unfinished == null) {
            SecondButton(stringResource(R.string.share_video), Modifier.weight(1f)) { actions.share(video) }
        }
        actions.shareDiagnostic?.let { share ->
            SecondButton(stringResource(R.string.share_diagnostic), Modifier.weight(1f)) { share(video) }
        }
    }
    if (video.where == Whereabouts.PHONE_ONLY && video.unfinished == null) actions.sendAgain?.let { send ->
        SecondButton(stringResource(R.string.send_again), Modifier.fillMaxWidth()) { send(video) }
    }
    SecondButton(stringResource(R.string.delete), Modifier.fillMaxWidth(), onDelete)
}

private fun whyUnfinished(why: Unfinished) = when (why) {
    Unfinished.SOON -> R.string.video_soon
    Unfinished.ROOM -> R.string.video_no_room
    Unfinished.TOO_LONG -> R.string.video_too_long
}

@Composable
private fun Where(
    where: Whereabouts, waitsWifi: Boolean, refused: Boolean,
) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    // Trois signes, les mêmes que dans l'aide : à l'abri, bientôt, ou jamais sans un geste de la personne.
    val (icon, color) = when (where) {
        Whereabouts.SAFE, Whereabouts.LIGHT -> Icons.Shield to Colors.Good
        Whereabouts.WAITING -> if (refused) Icons.Warning to Colors.Record else Icons.Clock to Colors.Wait
        Whereabouts.PHONE_ONLY -> Icons.Warning to Colors.Record
    }
    val text = when (where) {
        Whereabouts.SAFE -> R.string.video_safe
        Whereabouts.LIGHT -> when {
            refused -> R.string.video_light_only
            waitsWifi -> R.string.video_light
            else -> R.string.video_light_next
        }
        Whereabouts.WAITING -> if (refused) R.string.video_refused else R.string.video_waiting
        Whereabouts.PHONE_ONLY -> R.string.video_here
    }
    Icon(icon, null, Modifier.size(20.dp), color)
    Text(stringResource(text), color = color, fontSize = 16.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun Picture(video: Video, actions: VideoActions) {
    val picture by produceState<Bitmap?>(null, video.take) {
        if (video.unfinished == null) value = actions.picture(video)
    }
    Box(Modifier.size(96.dp, 72.dp).clip(RoundedCornerShape(12.dp)).background(Colors.Line), Alignment.Center) {
        picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Icon(Icons.Film, null, Modifier.size(28.dp))
    }
}
