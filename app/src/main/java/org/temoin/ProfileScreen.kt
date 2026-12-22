package org.temoin

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Choix du profil : au premier lancement, puis depuis les réglages. */
@Composable
fun ProfileScreen(onLater: () -> Unit = {}, onDone: (Profile) -> Unit) {
    val ctx = LocalContext.current
    val s = remember { Settings(ctx) }
    var chosen by remember { mutableStateOf(Profile.of(s.profile) ?: Profile.SIMPLE) }
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Comment allez-vous utiliser Témoin ?", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("Ce choix règle l'app pour vous. Vous pourrez le changer à tout moment dans les réglages.", color = Mute, fontSize = 15.sp)
        Profile.entries.forEach { p ->
            val sel = p == chosen
            OutlinedCard(
                modifier = Modifier.fillMaxWidth().selectable(selected = sel, role = Role.RadioButton) { chosen = p },
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(if (sel) 2.dp else 1.dp, if (sel) Rec else Color(0xFF2C313A)),
                colors = CardDefaults.outlinedCardColors(containerColor = if (sel) Color(0xFF2B1513) else Panel),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row { RadioButton(selected = sel, onClick = null); Spacer(Modifier.width(8.dp)); Text(p.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White) }
                    Text(p.summary, color = Color.White, fontSize = 15.sp)
                    p.details.forEach { Text("• $it", color = Mute, fontSize = 14.sp) }
                }
            }
        }
        Text("Changer de profil ne modifie ni vos destinations ni vos mots de passe, et ne retire jamais une protection déjà activée.", color = Mute, fontSize = 13.sp)
        var msg by remember { mutableStateOf<String?>(null) }
        val gate = rememberGate { msg = it }
        msg?.let { Text(it, color = Color(0xFFFFC36B), fontSize = 14.sp) }
        // Un autre profil peut affaiblir la protection (version légère, durée des morceaux…) : empreinte dès que l'app est configurée.
        // Le même profil ne change rien : le réappliquer effacerait sans prévenir ce que la personne a réglé depuis.
        Button(onClick = { if (chosen.key == s.profile) onDone(chosen) else gate.runIf(s.sensitive, "Passer au profil ${chosen.title}") { chosen.apply(s, CameraRecorder.dualSupported(ctx)); onDone(chosen) } }, modifier = Modifier.fillMaxWidth()) {
            Text("Continuer avec le profil ${chosen.title}")
        }
        // App déjà configurée (relancée par un raccourci, mise à jour) : ce choix ne doit jamais se mettre entre la personne et le bouton rouge.
        if (s.sensitive && s.profile.isEmpty()) TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth()) { Text("Plus tard : aller filmer") }
    }
}
