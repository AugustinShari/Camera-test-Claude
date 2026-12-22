package org.temoin

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Ok = Color(0xFF7BD88F)
private val Warn = Color(0xFFFFC36B)

/** Assistant : chaque sauvegarde et chaque déclencheur configurés sans aucune adresse à taper. */
@Composable
fun SetupScreen(onDone: () -> Unit, onAdvanced: () -> Unit) {
    var step by remember { mutableStateOf("menu") }
    BackHandler { if (step == "menu") onDone() else step = "menu" }
    when (step) {
        "pc" -> PcStep(onBack = { step = "menu" })
        "nas" -> NasStep(onBack = { step = "menu" }, onAdvanced = onAdvanced)
        "triggers" -> TriggersStep(onBack = { step = "menu" })
        "stop" -> StopStep(onBack = { step = "menu" })
        "protect" -> ProtectStep(onBack = { step = "menu" })
        else -> SetupMenu(onOpen = { step = it }, onDone = onDone)
    }
}

@Composable
internal fun StepPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Retour") }
        }
        content()
    }
}

@Composable
private fun SetupMenu(onOpen: (String) -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember { Settings(ctx) }
    val profile = Profile.of(s.profile)
    StepPage("Assistant", onDone) {
        Text("Touchez ce que vous voulez configurer. Aucune adresse à taper : l'app trouve ou scanne tout ce qu'il faut.", color = Mute, fontSize = 15.sp)
        Text("Mettre vos vidéos à l'abri", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Choice("Mon ordinateur", "Scannez le QR code du logiciel Témoin", s.pcConfigured) { onOpen("pc") }
        Choice("Mon NAS", "Trouvé tout seul sur votre Wi-Fi (Synology, TerraMaster, QNAP…)", s.webdavConfigured) { onOpen("nas") }
        Text("Google Drive, Dropbox et OneDrive arrivent bientôt.", color = Mute, fontSize = 13.sp)
        Text("Enregistrer", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp))
        Choice("Lancer l'enregistrement en un geste", "Bouton d'accueil, tuile, bouton physique, voix", null) { onOpen("triggers") }
        Choice("Arrêter en sécurité", "Code d'arrêt protégé par votre empreinte", s.stopPin.isNotEmpty()) { onOpen("stop") }
        Text("Protéger" + if (profile == Profile.PROTEGE) "" else " (facultatif)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp))
        Choice("Chiffrement et alerte aux proches", "Vidéos illisibles sans votre clé, SMS d'alerte en un appui", s.encrypt && s.alertNumbers.isNotBlank()) { onOpen("protect") }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Terminer") }
    }
}

@Composable
private fun Choice(title: String, sub: String, done: Boolean?, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(sub, color = Mute, fontSize = 14.sp)
            }
            Text(when (done) { true -> "✓"; false -> "›"; null -> "›" }, color = if (done == true) Ok else Mute, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ---------------------------------------------------------------- Ordinateur

/**
 * Envoyer aussi hors de chez soi (4G, autre Wi-Fi) : Tailscale relie le téléphone et l'ordinateur où qu'ils soient.
 * Chaque étape se coche toute seule ; seule la prochaine à faire montre un bouton.
 */
@Composable
internal fun OutsideCard(s: Settings, onScan: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(Net.tailscaleInstalled(ctx)) }
    var active by remember { mutableStateOf(Net.tailscaleActive(ctx)) }
    LaunchedEffect(Unit) { while (true) { installed = Net.tailscaleInstalled(ctx); active = Net.tailscaleActive(ctx); kotlinx.coroutines.delay(2000) } } // au retour du Play Store
    val far = remember { (listOf(s.pcUrl) + s.pcAltUrls).filter { Net.isTailscaleHost(Tls.hostOf(it)) } }
    var test by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf(false) }
    fun open(i: Intent) = runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    Card { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Envoyer aussi quand je suis dehors (4G, autre Wi-Fi)", color = Color.White, fontWeight = FontWeight.Bold)
        if (active && far.isNotEmpty()) {
            Text("✓ Tailscale est connecté et votre ordinateur est relié : l'envoi marche de partout.", color = Ok, fontSize = 15.sp)
            OutlinedButton(onClick = {
                test = "Test par Tailscale…"; testOk = false
                scope.launch {
                    // Uniquement par les adresses Tailscale : on vérifie bien le chemin utilisé dehors, même depuis la maison.
                    val r = withContext(Dispatchers.IO) { WebDavClient(far, s.pcUser, s.pcPassword, s.pcPin, id = "pc", label = "Ordinateur").test() }
                    testOk = !r.startsWith("Échec")
                    test = if (testOk) "✓ Votre ordinateur répond par Tailscale." else "$r. Vérifiez que l'ordinateur est allumé, avec le logiciel Témoin ouvert et Tailscale connecté."
                }
            }) { Text("Tester maintenant") }
            test?.let { Text(it, color = if (testOk) Ok else Warn, fontSize = 14.sp) }
            Text("Conseil : dans les réglages VPN d'Android, activez « VPN permanent » pour Tailscale. Il se reconnectera tout seul, même après un redémarrage.", color = Mute, fontSize = 13.sp)
            TextButton(onClick = { open(Intent(android.provider.Settings.ACTION_VPN_SETTINGS)) }) { Text("Ouvrir les réglages VPN") }
        } else {
            Text("Tailscale (gratuit) relie vos deux appareils partout, sans rien ouvrir sur votre box. Même compte sur le téléphone et sur l'ordinateur.", color = Mute, fontSize = 14.sp)
            Step(1, "Installer Tailscale sur ce téléphone", installed) {
                if (!open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=${Net.TAILSCALE_APP}")))) open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://tailscale.com/download/android")))
            }
            Step(2, "Ouvrir Tailscale et se connecter", installed && active, enabled = installed) { ctx.packageManager.getLaunchIntentForPackage(Net.TAILSCALE_APP)?.let { open(it) } }
            Step(3, "Sur l'ordinateur, suivre l'encadré « Dehors aussi », puis scanner le nouveau QR code", far.isNotEmpty(), enabled = installed && active) { onScan() }
        }
    } }
}

@Composable
private fun Step(n: Int, text: String, done: Boolean, enabled: Boolean = true, action: () -> Unit) {
    if (done) Text("✓  $text", color = Ok, fontSize = 15.sp)
    else if (enabled) Button(onClick = action, modifier = Modifier.fillMaxWidth()) { Text("$n. $text") }
    else Text("$n.  $text", color = Mute, fontSize = 15.sp)
}

@Composable
private fun PcStep(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember { Settings(ctx) }
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var paste by remember { mutableStateOf(false) }
    var paired by remember { mutableIntStateOf(0) }

    fun save(code: PairingCode) {
        s.pcUser = code.user; s.pcPassword = code.password; s.pcPin = code.fingerprint
        s.pcUrl = code.urls.first(); s.pcAltUrls = code.urls.drop(1)
        RecorderService.settingsChanged(ctx)
        status = "Code reconnu, test de l'envoi…"; ok = false
        scope.launch {
            val r = withContext(Dispatchers.IO) { Destination.configured(s).filter { it.id == "pc" }.joinToString { it.test() } }
            ok = !r.startsWith("Échec")
            paired++
            status = if (ok) "Ordinateur relié ✓ Chaque enregistrement y deviendra une seule vidéo, automatiquement."
                else "Ordinateur enregistré, mais il ne répond pas pour l'instant ($r). Vérifiez que le logiciel est ouvert et que le pare-feu l'autorise. L'envoi démarrera tout seul dès qu'il sera joignable."
        }
    }

    val gate = rememberGate { status = it; ok = false }
    var check by remember { mutableStateOf<PairingCode?>(null) }
    fun link(code: PairingCode) = gate.runIf(s.sensitive, "Relier un ordinateur") { save(code) }
    fun pair(text: String, typed: Boolean = false) {
        val code = try { PairingCode.parse(text) } catch (e: IllegalArgumentException) { status = e.message; ok = false; return }
        if (code == null) { status = "Ce QR code ne vient pas du logiciel Témoin pour ordinateur."; ok = false; return }
        // Relier un appareil, c'est décider où partent les vidéos : empreinte demandée dès que l'app est configurée.
        if (typed) check = code else link(code)
    }
    check?.let { code ->
        AlertDialog(onDismissRequest = { check = null }, title = { Text("Est-ce bien votre ordinateur ?") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Sous le code à copier, l'ordinateur affiche un numéro de contrôle. Est-ce celui-ci ?")
                Text(code.control, fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                Text("S'il est différent, une autre app a remplacé le code copié : ne continuez pas, et scannez plutôt le QR code.", color = Mute, fontSize = 13.sp)
            } },
            confirmButton = { TextButton(onClick = { check = null; link(code) }) { Text("Oui, c'est le même") } },
            dismissButton = { TextButton(onClick = { check = null; status = "Ordinateur non relié."; ok = false }) { Text("Non") } })
    }
    if (scanning) {
        BackHandler { scanning = false }
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Visez le QR code affiché par l'ordinateur", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
                QrScanner(Modifier.fillMaxSize()) { text -> scanning = false; pair(text) }
            }
            OutlinedButton(onClick = { scanning = false }, modifier = Modifier.fillMaxWidth()) { Text("Annuler") }
        }
        return
    }

    StepPage("Mon ordinateur", onBack) {
        Numbered(1, "Sur l'ordinateur, installez le logiciel gratuit Témoin (Windows, Mac ou Linux). Envoyez-vous le lien, puis ouvrez-le sur l'ordinateur :")
        OutlinedButton(onClick = {
            val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://github.com/AugustinShari/Camera-test-Claude/releases/tag/derniere-version")
            runCatching { ctx.startActivity(Intent.createChooser(i, "Envoyer le lien vers votre ordinateur")) }
        }) { Text("M'envoyer le lien (e-mail, message…)") }
        SelectionContainer { Text("Ou cherchez « AugustinShari Camera-test-Claude » sur github.com, rubrique « Releases ».", color = Mute, fontSize = 13.sp) }
        Numbered(2, "Ouvrez le logiciel : un QR code s'affiche tout de suite.")
        Numbered(3, "Scannez-le avec ce téléphone.")
        Button(onClick = { status = null; scanning = true }, modifier = Modifier.fillMaxWidth()) { Text("Scanner le QR code") }
        if (!paste) status?.let { Text(it, color = if (ok) Ok else Warn, fontSize = 15.sp) }
        if (s.pcConfigured) key(paired) { OutsideCard(s) { status = null; scanning = true } }
        TextButton(onClick = { paste = !paste }) { Text("Pas de caméra ? Coller le code") }
        if (paste) {
            // Ni correction ni suggestion : le clavier abîmerait le code. Il se referme ensuite, et la réponse s'affiche juste sous le bouton.
            val focus = androidx.compose.ui.platform.LocalFocusManager.current
            fun go() { focus.clearFocus(); pair(pasted, typed = true) }
            OutlinedTextField(pasted, { pasted = it; status = null }, label = { Text("Code temoin://…") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (pasted.isNotBlank()) go() }))
            Button(onClick = { go() }, enabled = pasted.isNotBlank()) { Text("Relier") }
            status?.let { Text(it, color = if (ok) Ok else Warn, fontSize = 15.sp) }
        }
        Text("Rien n'est à recopier : l'adresse, le mot de passe et l'identité de l'ordinateur sont dans le QR code. Un ordinateur qui se ferait passer pour le vôtre serait refusé.", color = Mute, fontSize = 13.sp)
    }
}

@Composable
private fun Numbered(n: Int, text: String) = Row { Text("$n. ", color = Rec, fontWeight = FontWeight.Bold); Text(text, color = Color.White) }

// ---------------------------------------------------------------- NAS

private class NasGuide(val brand: String, val steps: String)
private val NAS_GUIDES = listOf(
    NasGuide("TerraMaster", "Sur le NAS (TOS) : Panneau de configuration › Services de fichiers › WebDAV, cochez « Activer » et le HTTPS. Vérifiez que votre compte a le droit d'écrire dans un dossier partagé."),
    NasGuide("Synology", "Sur le NAS (DSM) : Centre de paquets › installez « WebDAV Server », ouvrez-le et activez HTTPS (port 5006)."),
    NasGuide("QNAP", "Sur le NAS (QTS) : Panneau de configuration › Applications › Serveur Web › WebDAV, activez WebDAV et HTTPS."),
    NasGuide("Nextcloud / autre", "Activez l'accès WebDAV en HTTPS dans les réglages de votre serveur."),
)

@Composable
private fun NasStep(onBack: () -> Unit, onAdvanced: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember { Settings(ctx) }
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var result by remember { mutableStateOf<NasFinder.Result?>(null) }
    var confirm by remember { mutableStateOf<NasFinder.Found?>(null) }
    var chosen by remember { mutableStateOf<NasFinder.Found?>(null) }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var folders by remember { mutableStateOf<List<String>?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun scan() {
        if (NasFinder.localAddress(ctx) == null) { status = "Connectez d'abord le téléphone au Wi-Fi de la maison, là où se trouve le NAS."; return }
        scanning = true; progress = 0f; result = null; status = null
        scope.launch {
            val r = runCatching { NasFinder.scan(ctx) { d, t -> progress = d.toFloat() / t } }.getOrNull()
            result = r; scanning = false
        }
    }
    LaunchedEffect(Unit) { scan() }
    val gate = rememberGate { status = it; ok = false }

    confirm?.let { f ->
        var details by remember { mutableStateOf(false) }
        val other = s.webdavPin.isNotEmpty() && !s.webdavPin.equals(f.fingerprint, true)
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(if (other) "Ce n'est pas le NAS déjà relié" else "Est-ce bien votre NAS ?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${f.name}\n${f.ip}", fontWeight = FontWeight.SemiBold)
                    if (other) Text("Son identité est différente. Continuez seulement si vous avez changé de NAS ou renouvelé vous-même son certificat : un appareil qui se ferait passer pour lui recevrait votre mot de passe et vos vidéos.", color = Warn)
                    else Text("Au premier contact, Témoin retient l'identité de ce NAS. Si un autre appareil se fait passer pour lui un jour, l'envoi s'arrête et vous êtes prévenu.")
                    TextButton(onClick = { details = !details }) { Text(if (details) "Masquer l'empreinte" else "Voir l'empreinte (pour vérifier sur le NAS)") }
                    if (details) SelectionContainer { Text(f.fingerprint, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                }
            },
            confirmButton = { TextButton(onClick = { chosen = f; confirm = null; folders = null; status = null }) { Text(if (other) "J'ai changé de NAS ou de certificat" else "Oui, c'est mon NAS") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Non") } })
    }

    StepPage("Mon NAS", onBack) {
        val f = chosen
        if (f == null) {
            Text("Témoin cherche votre NAS sur le Wi-Fi de la maison.", color = Mute, fontSize = 15.sp)
            if (scanning) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Text("Recherche en cours…", color = Mute)
            }
            result?.let { r ->
                if (r.devices.isNotEmpty()) Text("Touchez votre NAS :", color = Color.White, fontWeight = FontWeight.SemiBold)
                r.devices.forEach { d ->
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth().clickable { confirm = d }) {
                        Column(Modifier.padding(16.dp)) {
                            Text(d.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text("${d.ip} · port ${d.port} · connexion chiffrée", color = Mute, fontSize = 13.sp)
                        }
                    }
                }
                if (r.computer) Text("Un ordinateur avec le logiciel Témoin a aussi été trouvé : reliez-le plutôt avec « Mon ordinateur » et son QR code.", color = Mute, fontSize = 13.sp)
                if (r.insecure.isNotEmpty()) Text("WebDAV non chiffré trouvé sur ${r.insecure.joinToString()} : activez le HTTPS dans les réglages du NAS (voir ci-dessous), puis relancez.", color = Warn, fontSize = 14.sp)
                if (r.devices.isEmpty()) {
                    Text("Aucun NAS trouvé. Le WebDAV sécurisé (HTTPS) n'est sans doute pas activé. Suivez les étapes de votre marque, puis relancez la recherche :", color = Warn, fontSize = 14.sp)
                    var open by remember { mutableStateOf<String?>(null) }
                    NAS_GUIDES.forEach { g ->
                        Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth().clickable { open = if (open == g.brand) null else g.brand }) {
                            Column(Modifier.padding(14.dp)) {
                                Text(g.brand, color = Color.White, fontWeight = FontWeight.SemiBold)
                                if (open == g.brand) Text(g.steps, color = Mute, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                    }
                }
                if (!scanning) OutlinedButton(onClick = { scan() }, modifier = Modifier.fillMaxWidth()) { Text("Chercher à nouveau") }
            }
            status?.let { Text(it, color = Warn) }
            TextButton(onClick = onAdvanced) { Text("Je connais l'adresse : réglage manuel") }
        } else {
            Text("${f.name} (${f.ip})", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            if (folders == null) {
                Text("Identifiants du NAS (les mêmes que pour s'y connecter). Conseil : un compte réservé à Témoin, qui ne peut qu'écrire dans un dossier.", color = Mute, fontSize = 14.sp)
                OutlinedTextField(user, { user = it }, label = { Text("Identifiant") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pass, { pass = it }, label = { Text("Mot de passe") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Button(enabled = user.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                    busy = true; status = "Connexion…"
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { WebDavClient(f.url, user, pass, f.fingerprint).listFolders() } }
                        busy = false
                        r.onSuccess { l -> folders = l; status = if (l.isEmpty()) "Connecté, mais aucun dossier partagé n'est visible avec ce compte. Donnez-lui accès à un dossier sur le NAS." else null }
                            .onFailure { status = it.message }
                    }
                }) { Text("Se connecter") }
                TextButton(onClick = { chosen = null; status = null }) { Text("Ce n'est pas le bon appareil") }
            } else {
                Text("Dans quel dossier ranger les vidéos ? Témoin y créera un dossier « Temoin ».", color = Color.White)
                folders!!.forEach { name ->
                    OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                        busy = true; status = "Test de l'écriture dans « $name »…"; ok = false
                        val url = f.url + "/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
                        scope.launch {
                            val msg = withContext(Dispatchers.IO) { WebDavClient(url, user, pass, f.fingerprint).test() }
                            busy = false
                            if (!msg.startsWith("Échec")) gate.runIf(s.sensitive, "Relier un NAS") {
                                s.webdavUrl = url; s.webdavUser = user; s.webdavPassword = pass; s.webdavPin = f.fingerprint
                                RecorderService.settingsChanged(ctx)
                                ok = true; status = "NAS relié : les vidéos iront dans « $name/Temoin ». Le NAS n'est joignable que sur ce Wi-Fi ; dehors, les vidéos attendent votre retour (ou partent vers votre ordinateur s'il est relié avec Tailscale)."
                            } else status = msg
                        }
                    }) { Text(name) }
                }
                TextButton(onClick = { folders = null; status = null; ok = false }) { Text("Changer de compte") }
            }
            status?.let { Text(it, color = if (ok) Ok else Warn, fontSize = 15.sp) }
            if (ok) Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Continuer") }
        }
    }
}

// ---------------------------------------------------------------- Déclencheurs

@Composable
private fun TriggersStep(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var msg by remember { mutableStateOf<String?>(null) }
    StepPage("Lancer l'enregistrement", onBack) {
        Text("Choisissez un ou plusieurs moyens. Chacun filme tout de suite, sans rien toucher d'autre. Pour arrêter : maintenez le bouton rouge.", color = Mute, fontSize = 15.sp)
        Button(onClick = { if (!Triggers.pinWidget(ctx)) msg = "Votre écran d'accueil ne permet pas l'ajout automatique : appui long sur l'écran d'accueil › Widgets › Témoin." },
            modifier = Modifier.fillMaxWidth()) { Text("Ajouter le bouton Filmer sur l'écran d'accueil") }
        if (Triggers.canAddTile) Button(onClick = { Triggers.addTile(ctx) { msg = it } }, modifier = Modifier.fillMaxWidth()) { Text("Ajouter « Filmer » aux réglages rapides") }
        else Text("Tuile « Filmer » : tirez le volet du haut deux fois, touchez le crayon, puis glissez « Filmer » vers le haut.", color = Color.White, fontSize = 14.sp)
        OutlinedButton(onClick = { if (!Triggers.pinShortcut(ctx)) msg = "Raccourci non pris en charge par cet écran d'accueil." }, modifier = Modifier.fillMaxWidth()) { Text("Ajouter un raccourci (icône)") }
        msg?.let { Text(it, color = Ok) }
        Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Bouton physique", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(Triggers.hardwareTip(), color = Mute, fontSize = 14.sp)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("À la voix", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Dites « Ok Google, ouvre Témoin », puis touchez le bouton rouge. La commande « filme » arrive dans une prochaine version.", color = Mute, fontSize = 14.sp)
            }
        }
        Text("Téléphone verrouillé : la tuile « Filmer » démarre l'enregistrement sans déverrouiller (sur certains téléphones sous Android 14, Android demande d'abord le code) ; les réglages et l'historique restent protégés.", color = Mute, fontSize = 13.sp)
    }
}

// ---------------------------------------------------------------- Arrêt

@Composable
private fun StopStep(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember { Settings(ctx) }
    StepPage("Arrêter en sécurité", onBack) {
        Text("Pour arrêter : maintenez le bouton rouge 1 seconde. Un simple appui ne l'arrête jamais, pour éviter les erreurs.", color = Color.White)
        Text("Avec un code d'arrêt, personne ne peut arrêter l'enregistrement à votre place. Pour créer ou changer ce code, votre téléphone vérifiera votre empreinte digitale : quelqu'un qui prend votre téléphone déverrouillé ne pourra pas le modifier.", color = Mute, fontSize = 15.sp)
        CodesSection(s)
    }
}

/** Codes d'arrêt et de contrainte : chaque création, modification ou suppression passe par l'empreinte du téléphone. */
@Composable
internal fun CodesSection(s: Settings) {
    var version by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<String?>(null) } // "stop" ou "duress"
    var msg by remember { mutableStateOf<String?>(null) }
    // Le code de contrainte n'apparaît qu'après l'empreinte, et disparaît dès qu'on quitte l'écran : avant, rien ne dit s'il existe.
    var options by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { options = false }
    val gate = rememberGate { msg = it }
    val stop = remember(version) { s.stopPin }
    val duress = remember(version) { s.duressPin }

    editing?.let { which ->
        NewCodeDialog(
            title = if (which == "stop") "Nouveau code d'arrêt" else "Nouveau code de contrainte",
            other = if (which == "stop") duress else stop,
            onDismiss = { editing = null },
            onSave = { code -> if (which == "stop") s.stopPin = code else s.duressPin = code; version++; editing = null; options = true; msg = "Code enregistré ✓" })
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Code d'arrêt : " + if (stop.isEmpty()) "aucun" else "actif ✓", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { gate.run(if (stop.isEmpty()) "Créer le code d'arrêt" else "Changer le code d'arrêt") { editing = "stop" } }) { Text(if (stop.isEmpty()) "Créer mon code d'arrêt" else "Changer le code") }
            if (stop.isNotEmpty()) OutlinedButton(onClick = { gate.run("Supprimer le code d'arrêt") { s.stopPin = ""; s.duressPin = ""; version++; options = false; msg = "Code supprimé" } }) { Text("Supprimer") }
        }
        if (stop.isNotEmpty() && !options) TextButton(onClick = { gate.run("Options du code d'arrêt") { options = true } }) { Text("Options du code") }
        if (stop.isNotEmpty() && options) {
            Text("Code de contrainte (facultatif) : " + if (duress.isEmpty()) "aucun" else "actif ✓", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text("Si on vous force à arrêter, saisissez ce code : l'écran se comporte comme après un arrêt, mais l'enregistrement et l'envoi continuent. Pour arrêter vraiment : appui long sur le bouton rouge, puis votre code d'arrêt. Dans l'historique, ce code fait aussi semblant de retirer une vidéo du téléphone, sans rien effacer.", color = Mute, fontSize = 13.sp)
            Text("Limite à connaître : Android affiche toujours un point vert en haut de l'écran quand la caméra ou le micro servent. Aucune app ne peut le cacher.", color = Warn, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { editing = "duress" }) { Text(if (duress.isEmpty()) "Créer" else "Changer") }
                if (duress.isNotEmpty()) OutlinedButton(onClick = { s.duressPin = ""; version++; msg = "Code supprimé" }) { Text("Supprimer") }
            }
        }
        msg?.let { Text(it, color = Warn, fontSize = 14.sp) }
    }
}

@Composable
private fun NewCodeDialog(title: String, other: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val err = when {
        a.length < 4 -> "Au moins 4 chiffres"
        a.toSet().size == 1 -> "Trop simple : évitez un seul chiffre répété"
        other.isNotEmpty() && a == other -> "Ce code doit être différent de l'autre"
        b.isNotEmpty() && b != a -> "Les deux codes sont différents"
        else -> null
    }
    AlertDialog(onDismissRequest = onDismiss, properties = SecureDialog, title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Triple("Code (4 à 8 chiffres)", a) { v: String -> a = v }, Triple("Confirmez le code", b) { v: String -> b = v }).forEach { (label, v, set) ->
                    OutlinedTextField(v, { set(it.filter(Char::isDigit).take(8)) }, label = { Text(label) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                }
                if (a.isNotEmpty()) err?.let { Text(it, color = Color(0xFFFFB4AB), fontSize = 13.sp) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(a) }, enabled = err == null && a == b) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } })
}

// ---------------------------------------------------------------- Protection

@Composable
private fun ProtectStep(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember { Settings(ctx) }
    StepPage("Protéger vos vidéos", onBack) {
        EncryptionSection(s)
        HorizontalDivider()
        AlertSection(s)
    }
}

@Composable
internal fun EncryptionSection(s: Settings) {
    val ctx = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    var newKey by remember { mutableStateOf<Age.Identity?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    val gate = rememberGate { msg = it }
    val recipients = remember(version) { s.ageRecipients }
    newKey?.let { id -> RecoveryKeyDialog(id, onCancel = { newKey = null }, onConfirm = {
        s.ageRecipients = (s.ageRecipients + id.recipient).distinct(); newKey = null; version++; RecorderService.settingsChanged(ctx)
    }) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Chiffrement de bout en bout : " + if (recipients.isEmpty()) "désactivé" else "actif ✓ (${recipients.size} clé${if (recipients.size > 1) "s" else ""})", color = Color.White, fontWeight = FontWeight.SemiBold)
        // Chaque clé est montrée : une clé ajoutée par quelqu'un d'autre se voit tout de suite.
        recipients.forEach { Text("• clé " + it.take(12) + "…" + it.takeLast(6), color = Mute, fontSize = 13.sp, fontFamily = FontFamily.Monospace) }
        Text(if (recipients.isEmpty()) "Vos vidéos deviennent illisibles pour tout le monde, sauf avec votre clé de secours : ni le NAS, ni un voleur de téléphone ne peuvent les voir."
            else "Seule votre clé de secours permet de relire les vidéos (dans le logiciel Témoin sur ordinateur).", color = Mute, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { gate.runIf(s.sensitive, "Activer le chiffrement avec une nouvelle clé") { newKey = Age.generate() } }) { Text(if (recipients.isEmpty()) "Créer ma clé et activer" else "Ajouter une clé") }
            if (recipients.isNotEmpty()) OutlinedButton(onClick = { gate.run("Désactiver le chiffrement") { s.ageRecipients = emptyList(); version++; RecorderService.settingsChanged(ctx) } }) { Text("Désactiver") }
        }
        msg?.let { Text(it, color = Warn, fontSize = 14.sp) }
    }
}

/** Proches choisis dans les contacts : aucun numéro à taper (l'app ne lit que le contact choisi). */
@Composable
internal fun AlertSection(s: Settings) {
    val ctx = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val numbers = remember(version) { s.alertNumbers.split(',').map { it.trim() }.filter { it.isNotEmpty() } }
    val names = remember(version) { s.alertNames }
    var msg by remember { mutableStateOf<String?>(null) }
    val gate = rememberGate { msg = it }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri: Uri = r.data?.data ?: return@rememberLauncherForActivityResult
        if (r.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0) ?: "Contact"; val num = c.getString(1).orEmpty().replace(Regex("[^+0-9]"), "")
                    // Ces personnes reçoivent votre position : modification protégée elle aussi.
                    if (num.isNotEmpty() && num !in numbers) gate.runIf(s.sensitive, "Alerter aussi $name") { s.alertNumbers = (numbers + num).joinToString(","); s.alertNames = names + name; version++ }
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Alerter mes proches", color = Color.White, fontWeight = FontWeight.SemiBold)
        Text("Pendant l'enregistrement, le bouton « Alerter » prépare un SMS avec votre position pour ces personnes.", color = Mute, fontSize = 14.sp)
        numbers.forEachIndexed { i, n ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(names.getOrNull(i)?.let { "$it ($n)" } ?: n, color = Color.White, modifier = Modifier.weight(1f))
                TextButton(onClick = { gate.runIf(s.sensitive, "Ne plus alerter ${names.getOrNull(i) ?: n}") {
                    s.alertNumbers = numbers.filterIndexed { k, _ -> k != i }.joinToString(","); s.alertNames = names.filterIndexed { k, _ -> k != i }; version++
                } }) { Text("Retirer") }
            }
        }
        OutlinedButton(onClick = { runCatching { pick.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) } }) { Text("Choisir un proche") }
        msg?.let { Text(it, color = Warn, fontSize = 14.sp) }
    }
}
