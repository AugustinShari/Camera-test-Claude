package org.temoin.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun count(n: Int) = if (n == 1) "1 enregistrement" else "$n enregistrements"

/** Choisir des enregistrements, puis les supprimer ([Trash]) : une case à cocher, et un avertissement si c'est la seule copie connue. */
@Composable
internal fun DeleteBar(app: AppState, free: List<Assembler.Recording>, picked: List<Assembler.Recording>, trash: Trash = remember { Trash({ app.receiver.folder }) }, asked: Boolean = false, onPick: (Set<String>) -> Unit) {
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(asked) }; var sure by remember(picked.map { it.name }) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }; var note by remember { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val all = free.isNotEmpty() && picked.size == free.size
        Checkbox(all, { onPick(if (it) free.map { r -> r.name }.toSet() else emptySet()) }, enabled = free.isNotEmpty())
        Text("Tout sélectionner", Modifier.weight(1f))
        OutlinedButton(enabled = picked.isNotEmpty() && !asking, onClick = { asking = true; note = null }) { Text(if (picked.isEmpty()) "Supprimer" else "Supprimer ${count(picked.size)}") }
    }
    note?.let { Text(it) }
    if (!asking || picked.isEmpty()) return
    // Regardé avant de demander : la personne sait où iront ses vidéos.
    val bin by produceState<Boolean?>(null, picked.map { it.name }) { value = withContext(Dispatchers.IO) { trash.binKeeps(picked.flatMap { it.videos + it.dir }) } }
    val last = picked.count { app.assembler.lastCopy(it) }
    Card { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Supprimer ${count(picked.size)} de cet ordinateur ?", fontWeight = FontWeight.Bold)
        Text((if (bin == false) "Direction le dossier « ${Trash.FOLDER} », à côté de vos vidéos : la corbeille effacerait peut-être pour de bon. Videz-le vous-même pour faire de la place."
            else "Direction la corbeille : récupérable tant qu'elle n'est pas vidée.") + " Le téléphone n'efface rien ; il sera prévenu.")
        if (last > 0) Text(if (picked.size == 1) "C'est la seule copie connue : le téléphone ne l'a plus." else "Pour $last d'entre eux, c'est la seule copie connue : le téléphone ne les a plus.", color = Color(0xFFFF6B61), fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(sure, { sure = it }); Text("Oui, je veux supprimer ${count(picked.size)} de cet ordinateur") }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = !busy, onClick = { asking = false }) { Text("Garder") }
            OutlinedButton(enabled = sure && !busy && bin != null, onClick = {
                busy = true; val toBin = bin == true // la liste raccourcit en route : la réponse changerait au milieu
                scope.launch {
                    val refused = withContext(Dispatchers.IO) { picked.mapNotNull { r -> app.assembler.delete(r.name) { trash.take(it, toBin) }?.let { "${niceName(r.name)} : $it" } } }
                    val done = picked.size - refused.size
                    note = (listOf("${count(done)} " + if (toBin) "mis à la corbeille." else "rangé(s) dans « ${Trash.FOLDER} ».") + refused).joinToString("\n"); busy = false; asking = false; onPick(emptySet())
                }
            }) { Text(if (bin == false) "Supprimer" else "Mettre à la corbeille") }
        }
    } }
}
