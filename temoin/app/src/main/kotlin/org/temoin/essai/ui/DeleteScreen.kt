package org.temoin.essai.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.essai.R
import org.temoin.essai.take.Video
import org.temoin.essai.take.Whereabouts

/** Dit ce qui sera perdu et ce qui ne le sera pas, avant de demander l'empreinte. [all] : « Tout supprimer ». */
@Composable
fun DeleteScreen(videos: List<Video>, all: Boolean, onKeep: () -> Unit, onDelete: (List<Video>) -> Unit) = Column(
    Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding().verticalScroll(rememberScrollState())
        .padding(24.dp),
    Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
) {
    val (safe, risky) = videos.partition { it.where == Whereabouts.SAFE }
    val (light, only) = risky.partition { it.where == Whereabouts.LIGHT }
    val title = stringResource(if (all) R.string.delete_all_title else R.string.delete_one_title)
    Text(title, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
    if (safe.isNotEmpty()) {
        Copy(true, if (all) pluralStringResource(R.plurals.count_safe, safe.size, safe.size)
            else stringResource(R.string.delete_safe))
    }
    if (light.isNotEmpty()) {
        Copy(false, if (all) pluralStringResource(R.plurals.count_light, light.size, light.size)
            else stringResource(R.string.delete_light))
    }
    if (only.isNotEmpty()) {
        Copy(false, if (all) pluralStringResource(R.plurals.count_only, only.size, only.size)
            else stringResource(R.string.delete_only))
    }
    MainButton(stringResource(R.string.delete_no), Modifier.fillMaxWidth(), onKeep)
    if (safe.isNotEmpty() && risky.isNotEmpty()) {
        SecondButton(stringResource(R.string.delete_yes_safe), Modifier.fillMaxWidth()) { onDelete(safe) }
        SecondButton(stringResource(R.string.delete_yes_all), Modifier.fillMaxWidth()) { onDelete(videos) }
    } else {
        SecondButton(stringResource(R.string.delete_yes), Modifier.fillMaxWidth()) { onDelete(videos) }
    }
}

@Composable
private fun Copy(safe: Boolean, text: String) =
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = if (safe) Colors.Good else Colors.Record
        Icon(if (safe) Icons.Shield else Icons.Warning, null, Modifier.size(26.dp), color)
        Text(text, color = color, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
    }
