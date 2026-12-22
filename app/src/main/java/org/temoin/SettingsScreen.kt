package org.temoin

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Réglages simples : ce que l'assistant a configuré, le comportement de l'enregistrement et les protections.
 * Les codes, le retrait d'une destination et la désactivation du chiffrement exigent l'empreinte du téléphone.
 * Adresses, S3 et réglages techniques sont dans « Avancé », replié par défaut.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onChangeProfile: () -> Unit, onSetup: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember { Settings(ctx) }
    var version by remember { mutableIntStateOf(0) } // relit les réglages après une modification
    var tests by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var msg by remember { mutableStateOf<String?>(null) }
    val gate = rememberGate { msg = it }
    val scope = rememberCoroutineScope()
    val dualOk = remember { CameraRecorder.dualSupported(ctx) }
    BackHandler { onBack() }
    fun changed() { version++; RecorderService.settingsChanged(ctx) }

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Réglages", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Terminé") }
        }
        val profile = Profile.of(s.profile)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Profil : ${profile?.title ?: "aucun"}", color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onChangeProfile) { Text("Changer") }
        }
        val todo = remember(version) { profile?.missing(s).orEmpty() }
        if (todo.isNotEmpty()) Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF2B1513))) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("À faire :", color = Color.White, fontWeight = FontWeight.SemiBold)
                todo.forEach { Text("• $it", color = Color.White, fontSize = 14.sp) }
            }
        }
        Button(onClick = onSetup, modifier = Modifier.fillMaxWidth()) { Text("Assistant : relier un appareil, choisir les raccourcis…") }

        Section("Où vont vos vidéos", null)
        val dests = remember(version) { Destination.configured(s) }
        if (dests.isEmpty()) Hint("Aucune destination : les vidéos restent sur ce téléphone. Ouvrez l'assistant pour relier votre ordinateur ou votre NAS.")
        dests.forEach { d ->
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(d.label, color = Color.White, fontWeight = FontWeight.SemiBold)
                    d.host?.let { Text(if (Net.isTailscaleHost(it)) "via Tailscale, joignable de partout" else it, color = Mute, fontSize = 13.sp) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            tests = tests + (d.id to "Test en cours…")
                            scope.launch { val r = withContext(Dispatchers.IO) { d.test() }; tests = tests + (d.id to r) }
                        }) { Text("Tester") }
                        OutlinedButton(onClick = { gate.run("Retirer : ${d.label}") { s.removeDestination(d.id); tests = tests - d.id; changed() } }) { Text("Retirer") }
                    }
                    tests[d.id]?.let { Text(it, color = Color.White, fontSize = 13.sp) }
                }
            }
        }
        msg?.let { Text(it, color = Color(0xFFFFC36B), fontSize = 14.sp) }

        Section("Enregistrement", null)
        val cam = remember(version) { if (s.dualCamera && dualOk) "deux" else if (s.useFrontCamera) "avant" else "arriere" }
        CameraChoice(cam, dualOk) { c -> s.dualCamera = c == "deux"; s.useFrontCamera = c == "avant"; version++ }
        val light = remember(version) { s.lightFirst }; val mobile = remember(version) { s.fullOnMobile }; val del = remember(version) { s.deleteAfterUpload }
        // Empreinte seulement pour ce qui affaiblirait la mise à l'abri : quelqu'un qui tient le téléphone ouvert ne doit pas pouvoir la saboter.
        Toggle("Envoyer d'abord une version légère (plus rapide en 4G)", light) { on -> gate.runIf(s.sensitive && !on, "Ne plus envoyer la version légère") { s.lightFirst = on; changed() } }
        Toggle("Envoyer aussi la pleine qualité en données mobiles", mobile) { on -> gate.runIf(s.sensitive, if (on) "Pleine qualité en données mobiles" else "Ne plus envoyer la pleine qualité en 4G") { s.fullOnMobile = on; changed() } }
        Toggle("Retirer les vidéos Témoin du téléphone une fois reçues partout", del) { on -> gate.runIf(s.sensitive, if (on) "Retirer les vidéos du téléphone" else "Garder les vidéos sur le téléphone") { s.deleteAfterUpload = on; changed() } }
        Hint("Seules les vidéos filmées par Témoin sont concernées, jamais vos photos ni vos autres apps.")

        Section("Arrêt de l'enregistrement", "Protégé par l'empreinte de votre téléphone.")
        CodesSection(s)

        Section("Protection des vidéos", null)
        EncryptionSection(s)

        Section("Alerte aux proches", null)
        AlertSection(s)
        var alertMsg by remember { mutableStateOf(s.alertMessage) }
        OutlinedTextField(alertMsg, { alertMsg = it }, label = { Text("Message du SMS (la position est ajoutée)") }, modifier = Modifier.fillMaxWidth())
        val alertSaved = remember(version) { s.alertMessage }
        if (alertMsg != alertSaved) Button(onClick = { gate.runIf(s.sensitive, "Modifier le SMS d'alerte") { s.alertMessage = alertMsg; version++ } }) { Text("Enregistrer le message") }

        var advanced by remember { mutableStateOf(false) }
        HorizontalDivider(Modifier.padding(top = 8.dp))
        TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Masquer les réglages avancés" else "Réglages avancés (adresses manuelles, S3…)") }
        if (advanced) AdvancedSettings(s, onChanged = { changed() })
        Spacer(Modifier.height(16.dp))
    }
}

/** Caméra utilisée au prochain enregistrement (aussi proposée sur l'écran d'accueil). */
@Composable
internal fun CameraChoice(selected: String, dualOk: Boolean, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOfNotNull("arriere" to "Arrière", "avant" to "Avant", if (dualOk) "deux" to "Les deux" else null).forEach { (k, label) ->
            FilterChip(selected = k == selected, onClick = { onSelect(k) }, label = { Text(label) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Rec, selectedLabelColor = Color.White))
        }
    }
}

@Composable
private fun AdvancedSettings(s: Settings, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(s.webdavUrl) }
    var user by remember { mutableStateOf(s.webdavUser) }
    var pass by remember { mutableStateOf("") } // jamais prérempli : le mot de passe enregistré ne doit pas partir vers une autre adresse
    var result by remember { mutableStateOf("") }
    val gate = rememberGate { result = it }
    var certOffer by remember { mutableStateOf<Pair<String, String>?>(null) }
    var s3e by remember { mutableStateOf(s.s3Endpoint) }
    var s3r by remember { mutableStateOf(s.s3Region) }
    var s3b by remember { mutableStateOf(s.s3Bucket) }
    var s3a by remember { mutableStateOf(s.s3AccessKey) }
    var s3s by remember { mutableStateOf("") }
    var s3result by remember { mutableStateOf("") }
    var recipient by remember { mutableStateOf("") }
    var keyMsg by remember { mutableStateOf("") }
    var seg by remember { mutableFloatStateOf(s.segmentSeconds.toFloat()) }
    var tsa by remember { mutableStateOf(s.tsaUrl) }

    /** Adresse changée → mot de passe à ressaisir. Toute modification demande l'empreinte une fois l'app configurée. */
    fun saveWebdav(then: () -> Unit) {
        val u = url.trim()
        val newHost = Tls.hostOf(u) != Tls.hostOf(s.webdavUrl) || !s.webdavConfigured
        if (newHost && pass.isEmpty()) { result = "Nouvelle adresse : saisissez le mot de passe de ce serveur."; return }
        gate.runIf(s.sensitive, "Modifier l'adresse du NAS") {
            result = "Vérification du serveur…"
            val name = user; val secret = pass
            scope.launch(kotlinx.coroutines.NonCancellable) { // l'empreinte est donnée : quitter l'écran ne doit pas annuler l'enregistrement
                // Même certificat à la nouvelle adresse : c'est le même NAS (autre adresse de la box, ou Tailscale). Il garde la confiance donnée, et
                // l'app se souvient de ce qu'il a déjà reçu. Sinon, autre serveur : l'ancienne confiance ne vaut plus.
                val known = s.webdavPin
                if (newHost && known.isNotEmpty() && withContext(Dispatchers.IO) { Tls.probe(u) }?.first?.equals(known, true) != true) s.webdavPin = ""
                s.webdavUrl = u; s.webdavUser = name; if (secret.isNotEmpty()) s.webdavPassword = secret
                pass = ""; onChanged(); then()
            }
        }
    }
    fun testWebdav() {
        result = "Test en cours…"
        scope.launch {
            result = withContext(Dispatchers.IO) { Destination.configured(s).filter { it.id == "webdav" }.joinToString { it.test() }.ifEmpty { "Adresse manquante (https://…)" } }
            if (Tls.isCertError(result)) withContext(Dispatchers.IO) { Tls.probe(s.webdavUrl) }?.let { certOffer = it }
            lanHint(s.webdavUrl, ctx)?.let { result += "\n\n" + it }
        }
    }
    // Identité déjà approuvée, et une autre se présente : c'est exactement ce que ferait un voleur d'adresse. Pas de bouton pour l'accepter d'un geste.
    certOffer?.takeIf { s.webdavPin.isNotEmpty() && !it.first.equals(s.webdavPin, true) }?.let { (fp, _) ->
        AlertDialog(onDismissRequest = { certOffer = null },
            title = { Text("L'identité du NAS a changé") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Un autre appareil se fait peut-être passer pour votre NAS. Rien ne lui a été envoyé : les vidéos attendent sur ce téléphone.", color = Color(0xFFFFC36B))
                    Text("Si vous n'avez rien changé sur le NAS, ne faites rien et réessayez sur un autre réseau.")
                    Text("Si vous avez vous-même renouvelé son certificat, reliez-le à nouveau : Assistant › Mon NAS, depuis le Wi-Fi de la maison. S'il n'est pas chez vous : « Retirer » dans « Où vont vos vidéos », puis saisissez à nouveau son adresse.")
                    SelectionContainer { Text("Empreinte approuvée :\n${s.webdavPin}\n\nEmpreinte présentée :\n$fp", fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                }
            },
            confirmButton = { TextButton(onClick = { certOffer = null }) { Text("Compris") } })
    } ?: certOffer?.let { (fp, subject) ->
        AlertDialog(onDismissRequest = { certOffer = null },
            title = { Text("Certificat non reconnu") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Le serveur utilise un certificat qu'il a créé lui-même (normal pour un NAS). Comparez cette empreinte avec celle affichée par le serveur :")
                    SelectionContainer { Text(fp, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                    Text(subject, color = Mute, fontSize = 12.sp)
                    Text("Si l'empreinte change un jour, l'app refusera la connexion et vous préviendra.", color = Mute, fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = { certOffer = null; gate.runIf(s.sensitive, "Faire confiance à ce serveur") { s.webdavPin = fp; onChanged(); testWebdav() } }) { Text("Faire confiance et réessayer") } },
            dismissButton = { TextButton(onClick = { certOffer = null }) { Text("Annuler") } })
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Section("Adresse WebDAV manuelle", "NAS, Nextcloud ou serveur : https://adresse:port/dossier")
        Field(url, { url = it }, "Adresse (https://…)", KeyboardType.Uri)
        Field(user, { user = it }, "Identifiant")
        Field(pass, { pass = it }, if (s.webdavConfigured) "Mot de passe (inchangé si vide)" else "Mot de passe", KeyboardType.Password, secret = true)
        Button(onClick = { saveWebdav { testWebdav() } }) { Text("Enregistrer et tester") }
        if (result.isNotEmpty()) Text(result, color = Color.White, fontSize = 14.sp)

        Section("Stockage compatible S3", "MinIO, Garage, Backblaze B2, Cloudflare R2…")
        Field(s3e, { s3e = it }, "Point d'accès (https://…)", KeyboardType.Uri)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { Field(s3b, { s3b = it }, "Compartiment (bucket)") }
            Box(Modifier.weight(1f)) { Field(s3r, { s3r = it }, "Région") }
        }
        Field(s3a, { s3a = it }, "Clé d'accès")
        Field(s3s, { s3s = it }, if (s.s3Configured) "Clé secrète (inchangée si vide)" else "Clé secrète", secret = true)
        Button(onClick = {
            if (s3s.isEmpty() && (Tls.hostOf(s3e.trim()) != Tls.hostOf(s.s3Endpoint) || !s.s3Configured)) { s3result = "Saisissez la clé secrète de ce stockage."; return@Button }
            gate.runIf(s.sensitive, "Modifier le stockage S3") {
            s.s3Endpoint = s3e; s.s3Region = s3r; s.s3Bucket = s3b; s.s3AccessKey = s3a; if (s3s.isNotEmpty()) s.s3SecretKey = s3s; s3s = ""; onChanged()
            s3result = "Test en cours…"
            scope.launch { s3result = withContext(Dispatchers.IO) { Destination.configured(s).filter { it.id == "s3" }.joinToString { it.test() }.ifEmpty { "Adresse, bucket et clé d'accès nécessaires" } } }
            }
        }) { Text("Enregistrer et tester") }
        if (s3result.isNotEmpty()) Text(s3result, color = Color.White, fontSize = 14.sp)

        Section("Clé publique de chiffrement existante", "Pour chiffrer aussi vers une clé age créée ailleurs (age1…).")
        Field(recipient, { recipient = it }, "Clé publique (age1…)")
        Button(enabled = recipient.isNotBlank(), onClick = {
            runCatching { Age.parseRecipient(recipient) }
                .onSuccess { gate.runIf(s.sensitive, "Ajouter une clé de chiffrement") { val key = recipient.trim().lowercase(); s.ageRecipients = (s.ageRecipients + key).distinct(); recipient = ""; keyMsg = if (key in s.ageRecipients) "Clé ajoutée ✓" else "Clé non enregistrée"; onChanged() } }
                .onFailure { keyMsg = it.message ?: "Clé invalide" }
        }) { Text("Ajouter") }
        if (keyMsg.isNotEmpty()) Text(keyMsg, color = Color.White, fontSize = 14.sp)

        Section("Découpage", "Des morceaux courts limitent la perte si le téléphone est arraché.")
        Text("Durée des morceaux : ${kotlin.math.round(seg).toInt()} s", color = Color.White)
        Slider(seg, { seg = it }, onValueChangeFinished = {
            val wanted = kotlin.math.round(seg).toInt(); seg = s.segmentSeconds.toFloat() // reprend l'ancienne valeur tant que ce n'est pas confirmé
            gate.runIf(s.sensitive && wanted > s.segmentSeconds, "Allonger les morceaux") { s.segmentSeconds = wanted; seg = wanted.toFloat() }
        }, valueRange = 1f..6f, steps = 4)

        Section("Horodatage certifié", "Autorité gratuite qui date les preuves à la fin de chaque prise.")
        Field(tsa, { tsa = it }, "Adresse de l'autorité (RFC 3161)", KeyboardType.Uri)
        var tsaSaved by remember { mutableStateOf(s.tsaUrl) }
        if (tsa.trim() != tsaSaved) Button(enabled = tsa.trim().startsWith("http"), onClick = { gate.runIf(s.sensitive, "Modifier l'autorité d'horodatage") { s.tsaUrl = tsa.trim(); tsaSaved = s.tsaUrl; tsa = tsaSaved } }) { Text("Enregistrer l'adresse") }
    }
}

/** Affiche la clé secrète UNE seule fois : elle n'est jamais enregistrée sur le téléphone. */
@Composable
internal fun RecoveryKeyDialog(id: Age.Identity, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val ctx = LocalContext.current
    var saved by remember { mutableStateOf(false) }
    val secret = remember(id) { id.toString() }
    val qr = remember(secret) { qrBitmap(secret, 600) }
    AlertDialog(onDismissRequest = {}, properties = SecureDialog,
        title = { Text("Votre clé de secours") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Sans cette clé, personne, vous compris, ne pourra relire vos vidéos. Imprimez-la ou photographiez le QR code avec un AUTRE appareil, et gardez-la hors de ce téléphone. Elle ne sera plus jamais affichée.")
                Box(Modifier.fillMaxWidth().background(Color.White).padding(8.dp), contentAlignment = Alignment.Center) {
                    Image(qr.asImageBitmap(), contentDescription = "QR code de la clé de secours", modifier = Modifier.size(220.dp))
                }
                SelectionContainer { Text(secret, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                TextButton(onClick = {
                    val clip = ClipData.newPlainText("Clé de secours", secret).apply {
                        description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                    }
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                }) { Text("Copier (pour la coller dans un gestionnaire de mots de passe)") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(saved, { saved = it }); Text("J'ai sauvegardé ma clé hors de ce téléphone")
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = saved) { Text("Activer le chiffrement") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Annuler") } })
}

/** Conseils quand l'adresse vise le réseau local. */
private fun lanHint(url: String, ctx: android.content.Context): String? {
    val u = runCatching { java.net.URI(url) }.getOrNull() ?: return null
    val host = u.host ?: return null
    if (Net.isTailscaleHost(host)) return "Adresse Tailscale : l'envoi fonctionne partout (4G, autre Wi-Fi) tant que l'app Tailscale est connectée sur le téléphone ET sur l'ordinateur, avec le même compte." +
        if (!Net.tailscaleActive(ctx)) "\nTailscale ne semble pas connecté sur ce téléphone en ce moment." else ""
    val lan = host.startsWith("192.168.") || host.startsWith("10.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host) || host.endsWith(".local")
    if (!lan) return null
    val tips = mutableListOf<String>()
    if (u.port == -1) tips += "Aucun port indiqué : sur Synology, WebDAV en HTTPS écoute sur le port 5006 (https://$host:5006/dossier)."
    if (u.path.isNullOrBlank() || u.path == "/") tips += "Indiquez un dossier partagé après l'adresse (ex. /Videos)."
    tips += "Attention : $host n'est joignable que sur le Wi-Fi de la maison. Dehors, les vidéos attendront votre retour (voir l'accès à distance ou un stockage cloud)."
    return tips.joinToString("\n")
}

private fun qrBitmap(text: String, size: Int): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val px = IntArray(size * size) { i -> if (m[i % size, i / size]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
}

@Composable private fun Section(title: String, sub: String?) {
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    sub?.let { Text(it, color = Mute, fontSize = 14.sp) }
}

@Composable private fun Hint(t: String) = Text(t, color = Mute, fontSize = 13.sp)

@Composable private fun Field(v: String, on: (String) -> Unit, label: String, type: KeyboardType = KeyboardType.Text, secret: Boolean = false) =
    OutlinedTextField(v, on, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = type),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)

@Composable private fun Toggle(label: String, v: Boolean, on: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) { Text(label, color = Color.White, modifier = Modifier.weight(1f)); Switch(v, on) }
