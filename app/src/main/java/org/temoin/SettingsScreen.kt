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

@Composable
fun SettingsScreen(onBack: () -> Unit, onChangeProfile: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember { Settings(ctx) }
    var url by remember { mutableStateOf(s.webdavUrl) }
    var user by remember { mutableStateOf(s.webdavUser) }
    var pass by remember { mutableStateOf(s.webdavPassword) }
    var s3e by remember { mutableStateOf(s.s3Endpoint) }
    var s3r by remember { mutableStateOf(s.s3Region) }
    var s3b by remember { mutableStateOf(s.s3Bucket) }
    var s3a by remember { mutableStateOf(s.s3AccessKey) }
    var s3s by remember { mutableStateOf(s.s3SecretKey) }
    var seg by remember { mutableFloatStateOf(s.segmentSeconds.toFloat()) }
    var del by remember { mutableStateOf(s.deleteAfterUpload) }
    var front by remember { mutableStateOf(s.useFrontCamera) }
    var dual by remember { mutableStateOf(s.dualCamera) }
    val dualOk = remember { CameraRecorder.dualSupported(ctx) }
    var light by remember { mutableStateOf(s.lightFirst) }
    var fullMobile by remember { mutableStateOf(s.fullOnMobile) }
    var recipients by remember { mutableStateOf(s.ageRecipients) }
    var newRecipient by remember { mutableStateOf("") }
    var stopPin by remember { mutableStateOf(s.stopPin) }
    var duressPin by remember { mutableStateOf(s.duressPin) }
    var numbers by remember { mutableStateOf(s.alertNumbers) }
    var alertMsg by remember { mutableStateOf(s.alertMessage) }
    var tsa by remember { mutableStateOf(s.tsaUrl) }
    var result by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var newKey by remember { mutableStateOf<Age.Identity?>(null) }
    var pin by remember { mutableStateOf(s.webdavPin) }
    var certOffer by remember { mutableStateOf<Triple<String, String, String>?>(null) } // empreinte, sujet, destination
    var pcUrl by remember { mutableStateOf(s.pcUrl) }
    var pcUser by remember { mutableStateOf(s.pcUser) }
    var pcPass by remember { mutableStateOf(s.pcPassword) }
    var pcPin by remember { mutableStateOf(s.pcPin) }
    var pcResult by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun save(): Boolean {
        if (duressPin.isNotEmpty() && duressPin == stopPin) { pinError = "Le code de contrainte doit être différent du code d'arrêt"; return false }
        if (duressPin.isNotEmpty() && stopPin.isEmpty()) { pinError = "Définissez d'abord un code d'arrêt"; return false }
        pinError = null
        if (Tls.hostOf(url.trim()) != Tls.hostOf(s.webdavUrl)) pin = "" // autre serveur : l'ancienne confiance ne vaut plus
        s.webdavUrl = url; s.webdavUser = user; s.webdavPassword = pass; s.webdavPin = pin
        if (Tls.hostOf(pcUrl.trim()) != Tls.hostOf(s.pcUrl)) pcPin = ""
        s.pcUrl = pcUrl; s.pcUser = pcUser; s.pcPassword = pcPass; s.pcPin = pcPin
        s.s3Endpoint = s3e; s.s3Region = s3r; s.s3Bucket = s3b; s.s3AccessKey = s3a; s.s3SecretKey = s3s
        s.segmentSeconds = kotlin.math.round(seg).toInt(); s.deleteAfterUpload = del; s.useFrontCamera = front
        s.lightFirst = light; s.dualCamera = dual; s.fullOnMobile = fullMobile; s.ageRecipients = recipients
        RecorderService.instance?.settingsChanged()
        s.stopPin = stopPin; s.duressPin = duressPin; s.alertNumbers = numbers; s.alertMessage = alertMsg; s.tsaUrl = tsa
        return true
    }
    BackHandler { if (save()) onBack() }

    certOffer?.let { (fp, subject, target) ->
        AlertDialog(onDismissRequest = { certOffer = null },
            title = { Text("Certificat non reconnu") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Le NAS utilise un certificat qu'il a créé lui-même (normal pour un NAS à la maison). Comparez cette empreinte avec celle affichée par le NAS avant de lui faire confiance :")
                    SelectionContainer { Text(fp, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                    Text(subject, color = Mute, fontSize = 12.sp)
                    Text(if (target == "pc") "Comparez avec l'empreinte affichée dans le logiciel Témoin, onglet « Recevoir du téléphone »."
                        else "Synology : Panneau de configuration › Sécurité › Certificat › Détails. TerraMaster et QNAP : Panneau de configuration › Sécurité › Certificat.", color = Mute, fontSize = 13.sp)
                    Text("Si l'empreinte change un jour, l'app refusera la connexion et vous préviendra.", color = Mute, fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = {
                if (target == "pc") pcPin = fp else pin = fp
                certOffer = null; save()
                scope.launch {
                    val r = withContext(Dispatchers.IO) { Destination.configured(s).filter { it.id == target }.joinToString("\n") { it.test() } }
                    if (target == "pc") pcResult = r else result = r
                }
            }) { Text("Faire confiance et réessayer") } },
            dismissButton = { TextButton(onClick = { certOffer = null }) { Text("Annuler") } })
    }

    newKey?.let { id -> RecoveryKeyDialog(id, onCancel = { newKey = null }, onConfirm = {
        recipients = recipients + id.recipient; newKey = null; save()
    }) }

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Réglages", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
        val profile = Profile.of(s.profile)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Profil : ${profile?.title ?: "aucun"}", color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { if (save()) onChangeProfile() }) { Text("Changer de profil") }
        }
        // Liste de ce qu'il reste à faire, recalculée à partir des champs en cours de saisie.
        val todo = buildList {
            if (!(url.startsWith("http") || pcUrl.startsWith("https://") || (s3e.startsWith("http") && s3b.isNotEmpty())))
                add("configurer au moins une destination (NAS, ordinateur ou S3)")
            if (profile == Profile.PROTEGE) {
                if (recipients.isEmpty()) add("créer votre clé de secours (section Chiffrement)")
                if (stopPin.isEmpty()) add("choisir un code d'arrêt (section Protection de l'arrêt)")
                if (numbers.isBlank()) add("indiquer les numéros de vos proches pour l'alerte (facultatif)")
            }
        }
        if (todo.isNotEmpty()) Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF2B1513))) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("À faire pour être bien protégé :", color = Color.White, fontWeight = FontWeight.SemiBold)
                todo.forEach { Text("• $it", color = Color.White, fontSize = 14.sp) }
            }
        }

        Section("Stockage WebDAV", "NAS Synology, QNAP, TrueNAS, Nextcloud…")
        Field(url, { url = it }, "Adresse (https://…)", KeyboardType.Uri)
        Field(user, { user = it }, "Utilisateur")
        Field(pass, { pass = it }, "Mot de passe", KeyboardType.Password, secret = true)
        if (pin.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Certificat du NAS approuvé (${pin.take(11)}…)", color = Mute, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { pin = "" }) { Text("Oublier") }
        }
        Hint("Indiquez le port HTTPS de WebDAV et un dossier partagé, ex. https://192.168.1.10:5006/Videos. Synology : paquet « WebDAV Server », port 5006. TerraMaster TOS : Panneau de configuration › Services de fichiers › WebDAV (port affiché sur cette page). « Tester l'envoi » liste les dossiers disponibles en cas d'erreur.")
        Hint("Créez un compte réservé à l'app, avec un droit d'écriture seul sur un dossier : même saisi, le téléphone ne pourra pas effacer les vidéos déjà envoyées.")

        Section("Ordinateur (pair à pair, facultatif)", "Le logiciel Témoin pour Windows, Mac ou Linux reçoit les vidéos directement. Avec Tailscale (gratuit) sur les deux appareils, cela marche partout, même en 4G. Recopiez l'adresse « Partout (Tailscale) » qu'il affiche.")
        Field(pcUrl, { pcUrl = it }, "Adresse (https://100.…:8443 avec Tailscale)", KeyboardType.Uri)
        Field(pcUser, { pcUser = it }, "Utilisateur")
        Field(pcPass, { pcPass = it }, "Mot de passe", KeyboardType.Password, secret = true)
        if (pcPin.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ordinateur approuvé (${pcPin.take(11)}…)", color = Mute, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { pcPin = "" }) { Text("Oublier") }
        }
        Button(onClick = {
            if (!save()) return@Button
            pcResult = "Test en cours…"
            scope.launch {
                pcResult = withContext(Dispatchers.IO) { Destination.configured(s).filter { it.id == "pc" }.joinToString { it.test() }.ifEmpty { "Adresse manquante (https://…)" } }
                if (Tls.isCertError(pcResult) && s.pcConfigured) withContext(Dispatchers.IO) { Tls.probe(s.pcUrl) }?.let { certOffer = Triple(it.first, it.second, "pc") }
                lanHint(s.pcUrl, ctx)?.let { pcResult += "\n\n" + it }
            }
        }) { Text("Tester l'envoi vers l'ordinateur") }
        if (pcResult.isNotEmpty()) Text(pcResult, color = Color.White, fontSize = 14.sp)

        Section("Stockage compatible S3 (facultatif)", "MinIO ou Garage sur votre NAS, Backblaze B2, Cloudflare R2… Envoi en parallèle du NAS.")
        Field(s3e, { s3e = it }, "Point d'accès (https://…)", KeyboardType.Uri)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { Field(s3b, { s3b = it }, "Compartiment (bucket)") }
            Box(Modifier.weight(1f)) { Field(s3r, { s3r = it }, "Région") }
        }
        Field(s3a, { s3a = it }, "Clé d'accès")
        Field(s3s, { s3s = it }, "Clé secrète", secret = true)
        Button(onClick = {
            if (!save()) return@Button
            result = "Test en cours…"
            scope.launch {
                result = withContext(Dispatchers.IO) {
                    Destination.configured(s).filter { it.id != "pc" }.joinToString("\n") { it.test() }.ifEmpty { "Aucun stockage configuré." }
                }
                if (Tls.isCertError(result) && s.webdavConfigured) {
                    val probe = withContext(Dispatchers.IO) { Tls.probe(s.webdavUrl) }
                    if (probe != null) certOffer = Triple(probe.first, probe.second, "webdav")
                }
                lanHint(s.webdavUrl, ctx)?.let { result += "\n\n" + it }
            }
        }) { Text("Tester l'envoi") }
        if (result.isNotEmpty()) Text(result, color = Color.White, fontSize = 14.sp)

        Section("Chiffrement de bout en bout", if (recipients.isEmpty()) "Désactivé : le NAS et le cloud peuvent lire les vidéos."
            else "Activé (${recipients.size} clé(s)) : ni le NAS, ni le cloud, ni ce téléphone ne peuvent relire les vidéos envoyées.")
        recipients.forEach { Text(it.take(18) + "…" + it.takeLast(6), color = Mute, fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
        Button(onClick = { newKey = Age.generate() }) { Text(if (recipients.isEmpty()) "Créer ma clé de secours et activer" else "Ajouter une autre clé") }
        Field(newRecipient, { newRecipient = it }, "Ou coller une clé publique existante (age1…)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                runCatching { Age.parseRecipient(newRecipient) }
                    .onSuccess { recipients = (recipients + newRecipient.trim()).distinct(); newRecipient = ""; result = "" }
                    .onFailure { result = it.message ?: "Clé invalide" }
            }, enabled = newRecipient.isNotBlank()) { Text("Ajouter") }
            if (recipients.isNotEmpty()) OutlinedButton(onClick = { recipients = emptyList() }) { Text("Désactiver") }
        }
        Hint("Déchiffrer sur un ordinateur : age -d -i ma-cle.txt seg_000001.mp4.age > seg_000001.mp4 (outil gratuit « age »).")

        Section("Envoi", null)
        Toggle("Version légère envoyée en priorité", light) { light = it }
        Toggle("Pleine qualité aussi en données mobiles", fullMobile) { fullMobile = it }
        Text("Durée des morceaux : ${kotlin.math.round(seg).toInt()} s", color = Color.White)
        Slider(seg, { seg = it }, valueRange = 1f..6f, steps = 4)
        Toggle("Retirer les vidéos Témoin du téléphone dès que toutes les destinations les ont reçues", del) { del = it }
        Hint("Seules les vidéos filmées par Témoin sont concernées. Vos photos, votre galerie et vos autres apps ne sont jamais touchées.")
        Toggle("Caméra avant par défaut", front) { front = it }

        Section("Double caméra", if (dualOk) "Ce téléphone annonce la prise en charge : avant et arrière filmées en même temps, dans deux fichiers séparés (1080p maximum chacune)."
            else "Ce téléphone n'annonce pas la prise en charge : une seule caméra, avec le bouton « Changer de caméra » pendant la prise.")
        Toggle("Filmer avec les deux caméras", dual) { dual = it }
        Hint("En double caméra, pas de version légère : en données mobiles, la pleine qualité part directement. Si le téléphone chauffe trop, la caméra avant est coupée en premier.")

        Section("Protection de l'arrêt", "Sans code, l'arrêt se fait par simple appui long.")
        Field(stopPin, { stopPin = it.filter(Char::isDigit).take(8) }, "Code d'arrêt", KeyboardType.NumberPassword, secret = true)
        Field(duressPin, { duressPin = it.filter(Char::isDigit).take(8) }, "Code de contrainte (facultatif)", KeyboardType.NumberPassword, secret = true)
        Hint("Si quelqu'un vous force à arrêter, saisissez le code de contrainte : l'écran affiche « Prêt » mais l'enregistrement et l'envoi continuent. La notification système reste visible : Android l'impose.")
        pinError?.let { Text(it, color = Color(0xFFFFB4AB)) }

        Section("Alerte aux proches", "Le bouton « Alerter » ouvre un SMS prêt à envoyer, avec votre position.")
        Field(numbers, { numbers = it }, "Numéros (séparés par des virgules)", KeyboardType.Phone)
        Field(alertMsg, { alertMsg = it }, "Message")

        Section("Horodatage certifié", "Autorité gratuite qui date le manifeste à la fin de chaque prise.")
        Field(tsa, { tsa = it }, "Adresse de l'autorité (RFC 3161)", KeyboardType.Uri)

        Spacer(Modifier.height(8.dp))
        Button(onClick = { if (save()) onBack() }, modifier = Modifier.fillMaxWidth()) { Text("Enregistrer") }
    }
}

/** Affiche la clé secrète UNE seule fois : elle n'est jamais enregistrée sur le téléphone. */
@Composable
private fun RecoveryKeyDialog(id: Age.Identity, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val ctx = LocalContext.current
    var saved by remember { mutableStateOf(false) }
    val secret = remember(id) { id.toString() }
    val qr = remember(secret) { qrBitmap(secret, 600) }
    AlertDialog(onDismissRequest = {},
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
        if (!Net.vpnActive(ctx)) "\nTailscale ne semble pas connecté sur ce téléphone en ce moment." else ""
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
