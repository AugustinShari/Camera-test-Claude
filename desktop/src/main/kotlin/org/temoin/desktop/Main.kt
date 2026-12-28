package org.temoin.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.temoin.Age
import java.awt.Desktop
import java.io.File
import javax.swing.JFileChooser

private val Rec = Color(0xFFFF453A)

private val Ok = Color(0xFF7BD88F)
private val Warn = Color(0xFFFFB454)

fun main(args: Array<String>) {
    if ("--sans-fenetre" in args) return Headless.run(args.toList())
    val only = OnlyOne(CONFIG)
    if (!only.first()) {
        if (!only.callFirst()) javax.swing.JOptionPane.showMessageDialog(null, "Témoin est déjà ouvert sur cet ordinateur : cherchez le point rouge près de l'horloge.", "Témoin", javax.swing.JOptionPane.INFORMATION_MESSAGE)
        return
    }
    application {
        // Récepteur et assembleur vivent au niveau du programme : fermer la fenêtre n'interrompt pas la réception.
        val app = remember { AppState() }
        var visible by remember { mutableStateOf(true) }
        val tray = androidx.compose.ui.window.rememberTrayState()
        LaunchedEffect(Unit) { app.start() }
        val place = rememberWindowState(width = 940.dp, height = 760.dp); var shown by remember { mutableIntStateOf(0) }
        /** Fermée, réduite ou cachée derrière une autre : la fenêtre revient devant. */
        val show: () -> Unit = { visible = true; place.isMinimized = false; shown++ }
        LaunchedEffect(Unit) { while (true) { if (withContext(Dispatchers.IO) { only.called() }) show(); kotlinx.coroutines.delay(1000) } }
        val quit = { app.stop(); exitApplication() }
        val canHide = androidx.compose.ui.window.isTraySupported
        if (canHide) Tray(icon = Dot, state = tray, tooltip = "Témoin", onAction = show, menu = {
            Item("Ouvrir Témoin", onClick = show); Item("Quitter (arrête la réception)", onClick = quit)
        })
        Window(onCloseRequest = {
            if (canHide && app.receiver.running) {
                visible = false
                tray.sendNotification(androidx.compose.ui.window.Notification("Témoin continue de recevoir", "Les vidéos arrivent en arrière-plan. Pour arrêter : clic droit sur le point rouge, puis Quitter."))
            } else quit()
        }, visible = visible, title = "Témoin – ordinateur", icon = Dot, state = place) {
            LaunchedEffect(shown) { if (shown > 0) window.toFront() }
            MaterialTheme(colorScheme = darkColorScheme(primary = Rec, onPrimary = Color.White)) {
                Surface(Modifier.fillMaxSize()) { App(app) }
            }
        }
    }
}

/** Point rouge : icône de la fenêtre et de la zone de notification. */
private object Dot : androidx.compose.ui.graphics.painter.Painter() {
    override val intrinsicSize = androidx.compose.ui.geometry.Size(64f, 64f)
    override fun androidx.compose.ui.graphics.drawscope.DrawScope.onDraw() { drawCircle(Color.White, size.minDimension / 2); drawCircle(Rec, size.minDimension * 0.38f) }
}

private val CONFIG = File(System.getProperty("user.home"), ".temoin")

internal class AppState(config: File = CONFIG, private val retryMs: Long = 15_000) {
    val logs = mutableStateListOf<String>()
    fun log(m: String) = synchronized(logs) { logs.add(0, "${java.time.LocalTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)}  $m"); if (logs.size > 300) logs.removeRange(300, logs.size) }
    val receiver: Receiver = Receiver(config, { assembler.onReceived(it) }, ::log)
    private val notices = Notices(config, ::log, { receiver.takesHere() }).also { receiver.notices = it }
    val assembler: Assembler = Assembler({ receiver.folder }, ::log, onGone = { notices.gone(it) })

    /** Pourquoi rien n'arrive, tant que c'est vrai. */
    var trouble by mutableStateOf<String?>(null)
        private set
    fun startReceiver() = runCatching { receiver.start() }.onSuccess { trouble = null }.onFailure {
        val why = if (it is java.net.BindException) "Rien ne peut arriver : un ancien Témoin est sans doute encore ouvert. Quittez-le : clic droit sur l'autre point rouge près de l'horloge, puis Quitter. La réception démarrera toute seule."
            else "Impossible de démarrer : ${it.message}"
        if (why != trouble) log(why); trouble = why
    }
    @Volatile private var closed = false
    // Ouvrir le logiciel suffit pour recevoir : la réception démarre toute seule (désactivable).
    fun start() {
        // Certificat bloqué au démarrage de l'ordinateur (antivirus), ou ancien Témoin encore ouvert pendant une mise à jour : réessayer tout seul,
        // sinon plus rien n'arriverait jusqu'à ce que quelqu'un regarde l'écran.
        if (receiver.autoStart && startReceiver().isFailure) kotlin.concurrent.thread(name = "demarrage", isDaemon = true) {
            while (!closed) { Thread.sleep(retryMs); if (closed || receiver.running || startReceiver().isSuccess) break }
        }
        assembler.start()
    }
    fun stop() { closed = true; receiver.stop(); assembler.stop(); notices.close() }
}

/** QR code noir sur blanc, lisible par la caméra du téléphone. */
private fun qrImage(text: String): androidx.compose.ui.graphics.ImageBitmap {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 600, 600)
    val img = java.awt.image.BufferedImage(m.width, m.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
    for (y in 0 until m.height) for (x in 0 until m.width) img.setRGB(x, y, if (m[x, y]) 0x000000 else 0xFFFFFF)
    return img.toComposeImageBitmap()
}

private fun chooseFolder(start: File?): File? {
    val c = JFileChooser(start).apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
    return if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile else null
}

@Composable
internal fun App(app: AppState) {
    var recordings by remember { mutableStateOf(app.assembler.recordings) }
    LaunchedEffect(Unit) { while (true) { recordings = app.assembler.recordings; kotlinx.coroutines.delay(1000) } }
    var tab by remember { mutableIntStateOf(-1) }
    // Au premier lancement : relier un téléphone. Ensuite : les vidéos.
    val current = if (tab >= 0) tab else if (recordings.isEmpty()) 1 else 0
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Témoin", fontSize = 30.sp, fontWeight = FontWeight.Bold)
        TabRow(selectedTabIndex = current, modifier = Modifier.padding(vertical = 12.dp)) {
            listOf("Mes enregistrements", "Relier un téléphone", "Vérifier et déchiffrer").forEachIndexed { i, t -> Tab(current == i, { tab = i }, text = { Text(t) }) }
        }
        app.trouble?.let { Text(it, Modifier.padding(bottom = 12.dp), color = Rec, fontWeight = FontWeight.SemiBold) }
        when (current) { 0 -> RecordingsTab(app, recordings); 1 -> ReceiveTab(app); else -> VerifyTab() }
    }
}

private fun open(f: File) = runCatching { Desktop.getDesktop().open(f) }.isSuccess
private fun browse(url: String) = runCatching { Desktop.getDesktop().browse(java.net.URI(url)) }.isSuccess

/** « 2026-12-21_22-10-05 » → « 21 décembre 2026 à 22:10 ». */
internal fun niceName(name: String): String = runCatching {
    java.time.LocalDateTime.parse(name.take(19), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"))
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy 'à' HH:mm", java.util.Locale.FRANCE))
}.getOrDefault(name)

@Composable
internal fun RecordingsTab(app: AppState, recordings: List<Assembler.Recording>) {
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var keyError by remember { mutableStateOf<String?>(null) }
    var keyForReport by remember { mutableStateOf(false) } // clé oubliée à la fermeture : la redemander pour contrôler une prise déjà assemblée
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (app.receiver.running) "Chaque enregistrement du téléphone devient ici une seule vidéo, automatiquement." else "La réception est arrêtée (onglet « Relier un téléphone »).", Modifier.weight(1f))
            OutlinedButton(onClick = { app.assembler.videosDir.let { it.mkdirs(); open(it) } }) { Text("Ouvrir le dossier des vidéos") }
        }
        val locked = recordings.count { it.needsKey }
        if (locked > 0 || keyForReport) Card { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (locked == 0) "Cet enregistrement est chiffré : entrez votre clé de secours, puis refaites le rapport" else if (locked == 1) "Un enregistrement chiffré attend votre clé de secours" else "$locked enregistrements chiffrés attendent votre clé de secours", fontWeight = FontWeight.Bold)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(key, { key = it; keyError = null }, label = { Text("AGE-SECRET-KEY-…") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.weight(1f))
                Button(enabled = key.isNotBlank(), onClick = {
                    runCatching { Age.parseIdentity(key) }.onSuccess { app.assembler.identities += it; key = ""; keyForReport = false }.onFailure { keyError = "Ce n'est pas une clé de secours Témoin (elle commence par AGE-SECRET-KEY-)." }
                }) { Text("Déverrouiller") }
            }
            Text(keyError ?: "La clé reste en mémoire jusqu'à la fermeture du logiciel ; elle n'est jamais enregistrée sur cet ordinateur.", fontSize = 13.sp, color = if (keyError != null) Rec else Color.Unspecified)
        } }
        if (recordings.isEmpty()) Card { Text("Aucun enregistrement pour l'instant. Reliez un téléphone, puis filmez : la vidéo apparaîtra ici toute seule.", Modifier.fillMaxWidth().padding(20.dp)) }
        var chosen by remember { mutableStateOf(setOf<String>()) }
        val free = recordings.filter { app.assembler.deletable(it) }; val picked = free.filter { it.name in chosen }
        if (recordings.isNotEmpty()) DeleteBar(app, free, picked) { chosen = it }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(recordings, key = { it.name }) { r -> RecordingCard(r, r.name in chosen, app.assembler.deletable(r), { chosen = if (it) chosen + r.name else chosen - r.name }, onNow = { app.assembler.now(r.name) }, onReport = { done ->
                scope.launch {
                    done("Vérification…")
                    done(runCatching { withContext(Dispatchers.IO) {
                        val rep = Verifier(app.assembler.identities).verify(r.dir); if (rep.sealed) keyForReport = true
                        val f = File(app.assembler.videosDir.apply { mkdirs() }, "${r.name} - rapport de preuve.html").let { Verifier.write(rep, it) }
                        open(f); (if (rep.sealed) "Entrez votre clé de secours ci-dessus pour un contrôle complet." else "${rep.title}.") + " Rapport : ${f.path}"
                    } }.getOrElse { "Rapport impossible : ${it.message}" })
                }
            }) }
        }
    }
}

@Composable
private fun RecordingCard(r: Assembler.Recording, picked: Boolean, free: Boolean, onPick: (Boolean) -> Unit, onNow: () -> Unit, onReport: ((String) -> Unit) -> Unit) {
    var note by remember { mutableStateOf<String?>(null) }
    val (label, color) = when (r.state) {
        Assembler.State.RECEIVING -> "Réception en cours" to Warn
        Assembler.State.WORKING -> "Assemblage…" to Warn
        Assembler.State.COMPLETE -> "Complète" to Ok
        Assembler.State.LIGHT -> "Version légère, HD à venir" to Ok
        Assembler.State.PARTIAL -> "Incomplète" to Warn
        Assembler.State.LOCKED -> "Chiffrée" to Warn
        Assembler.State.REMOVED -> "Vidéo retirée" to Color.Gray
        Assembler.State.ERROR -> "Problème" to Rec
    }
    Card { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Checkbox(picked, onPick, enabled = free)
            Text(niceName(r.name), fontWeight = FontWeight.Bold, fontSize = 17.sp)
            if (r.durationMs > 0) Text(Assembler.span(r.durationMs), fontSize = 14.sp)
            Text(label, color = color, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
        Text(r.detail, fontSize = 13.sp)
        if (r.state == Assembler.State.WORKING) r.progress?.let { p -> LinearProgressIndicator({ p }, Modifier.fillMaxWidth()) } ?: LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            r.videos.forEachIndexed { i, v ->
                val text = Assembler.title(r.videos, i)
                if (i == 0) Button(onClick = { if (!open(v)) note = "Vidéo : ${v.path}" }) { Text(text) } else OutlinedButton(onClick = { if (!open(v)) note = "Vidéo : ${v.path}" }) { Text(text) }
            }
            when (r.state) {
                Assembler.State.RECEIVING -> OutlinedButton(onClick = onNow) { Text("Assembler ce qui est déjà arrivé") }
                Assembler.State.LIGHT -> TextButton(onClick = onNow) { Text("Voir aussi la HD déjà arrivée") }
                Assembler.State.REMOVED -> OutlinedButton(onClick = onNow) { Text("Recréer la vidéo") }
                Assembler.State.ERROR -> OutlinedButton(onClick = onNow) { Text("Réessayer") }
                else -> {}
            }
            if (r.state in setOf(Assembler.State.COMPLETE, Assembler.State.PARTIAL, Assembler.State.LIGHT, Assembler.State.REMOVED)) TextButton(onClick = { onReport { note = it } }) { Text("Rapport de preuve") }
        }
        note?.let { SelectionContainer { Text(it, fontSize = 13.sp) } }
    } }
}

/** Réseau de cet ordinateur, relu en continu : le QR code suit tout seul (Wi-Fi changé, Tailscale installé…). */
internal data class NetState(val tailscale: Tailscale.Status, val addresses: List<Receiver.Address>)

@Composable
internal fun ReceiveTab(app: AppState) {
    val receiver = app.receiver
    var running by remember { mutableStateOf(receiver.running) }
    var code by remember { mutableIntStateOf(0) }
    var folder by remember { mutableStateOf(receiver.folder) }
    var net by remember { mutableStateOf<NetState?>(null) }
    LaunchedEffect(Unit) { while (true) {
        running = receiver.running
        net = withContext(Dispatchers.IO) { val t = Tailscale.status(); NetState(t, receiver.addresses(t.name.takeIf { t.state == Tailscale.State.CONNECTED })) }
        kotlinx.coroutines.delay(3000)
    } }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (running) "Prêt à recevoir : les vidéos arrivent toutes seules tant que cet ordinateur est allumé et hors veille." else "La réception est arrêtée : les vidéos attendent sur le téléphone.")
        val n = net
        // Le certificat peut être bloqué un instant par un antivirus : réessayer, sans figer ni fermer la fenêtre.
        val pairing by produceState<Result<String>?>(null, n?.addresses, code) { if (n != null) while (true) {
            value = withContext(Dispatchers.IO) { runCatching { receiver.pairingCode(n.addresses) } }; if (value!!.isSuccess) break; kotlinx.coroutines.delay(3000)
        } }
        val qr = pairing?.getOrNull()
        pairing?.exceptionOrNull()?.let { Text("Code d'appairage indisponible pour l'instant : ${it.message}. Nouvel essai en cours…", color = Rec) }
        if (n == null || qr == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (n.addresses.isEmpty()) Card { Text("Aucun réseau trouvé : reliez cet ordinateur au Wi-Fi ou à la box.", Modifier.padding(16.dp)) }
        else Card { Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.background(Color.White).padding(10.dp)) {
                Image(remember(qr) { qrImage(qr) }, contentDescription = "QR code d'appairage", modifier = Modifier.size(240.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Relier un téléphone", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("1. Ouvrez Témoin sur le téléphone.\n2. Touchez Réglages, puis « Relier mon ordinateur ».\n3. Visez ce code : c'est tout.")
                Text("Ce code contient le mot de passe de réception : ne le montrez qu'à vos téléphones.", fontSize = 12.sp)
            }
        } }
        if (n != null) OutsideCard(n)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { if (running) receiver.stop() else app.startReceiver(); running = receiver.running }) { Text(if (running) "Arrêter la réception" else "Démarrer la réception") }
            OutlinedButton(onClick = { chooseFolder(folder)?.let { receiver.folder = it; folder = it } }, enabled = !running) { Text("Dossier : ${folder.path}") }
        }
        var details by remember { mutableStateOf(false) }
        TextButton(onClick = { details = !details }) { Text(if (details) "Masquer les détails" else "Autres options") }
        if (details && n != null && qr != null) Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            org.temoin.PairingCode.parse(qr)?.let { Text("Numéro de contrôle : ${it.control}  (le téléphone doit afficher le même)", fontWeight = FontWeight.SemiBold) }
            Text("Adresses : " + n.addresses.joinToString("  ") { it.url + if (it.tailscale) " (Tailscale)" else "" }, fontSize = 13.sp)
            Text("Si le pare-feu demande l'autorisation, acceptez (port ${receiver.port}), y compris pour le réseau Tailscale.", fontSize = 13.sp)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                var auto by remember { mutableStateOf(receiver.autoStart) }
                Checkbox(auto, { auto = it; receiver.autoStart = it }); Text("Démarrer la réception à l'ouverture du logiciel")
            }
            OutlinedButton(onClick = { receiver.newPassword(); code++; app.log("Nouveau mot de passe : scannez à nouveau le QR code sur vos téléphones") }) { Text("Changer le mot de passe de réception (téléphone perdu ou volé)") }
        } }
        Text("Journal", fontWeight = FontWeight.SemiBold)
        app.logs.take(200).forEach { Text(it, fontSize = 13.sp) }
    }
}

/** Recevoir aussi quand le téléphone est dehors : état de Tailscale et prochaine chose à faire, une seule à la fois. */
@Composable
internal fun OutsideCard(n: NetState) {
    Card { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Dehors aussi (4G, autre Wi-Fi)", fontWeight = FontWeight.Bold)
        val phones = n.tailscale.phones
        when {
            n.tailscale.state == Tailscale.State.ABSENT -> {
                Text("Tailscale (gratuit) relie cet ordinateur et votre téléphone où qu'ils soient, sans rien ouvrir sur votre box.")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Button(onClick = { browse(Tailscale.DOWNLOAD) }) { Text("1. Installer Tailscale") } }
                Text("2. Connectez-vous dans Tailscale. Cet encadré et le QR code se mettront à jour tout seuls.", fontSize = 13.sp)
            }
            n.tailscale.state == Tailscale.State.DISCONNECTED -> {
                Text("Tailscale est installé, mais pas connecté sur cet ordinateur.", color = Warn)
                var linux by remember { mutableStateOf(false) }
                Button(onClick = { if (!Tailscale.open()) linux = true }) { Text("Ouvrir Tailscale pour se connecter") }
                if (linux) SelectionContainer { Text("Dans un terminal, tapez : ${Tailscale.LINUX_COMMAND}", fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
            }
            phones.isEmpty() -> {
                Text("✓ Tailscale est connecté sur cet ordinateur.", color = Ok)
                Text("Il reste le téléphone : installez-y Tailscale avec le même compte (l'app Témoin vous guide), puis scannez le QR code ci-dessus.")
            }
            else -> {
                Text("✓ Tailscale relie cet ordinateur et " + phones.joinToString(", ") { "« ${it.name} »" + if (it.online) "" else " (hors ligne)" } + ".", color = Ok)
                val live = phones.filter { it.direct != null }
                if (live.any { it.direct == false }) Text("En ce moment, l'envoi passe par un relais de Tailscale : tout reste chiffré et tout arrive, mais moins vite. " +
                    "Facultatif, pour une liaison directe : activez l'option « UPnP » dans les réglages de votre box.", fontSize = 13.sp)
                else if (live.isNotEmpty()) Text("Liaison directe, sans intermédiaire.", fontSize = 13.sp)
                Text("Si le téléphone a été relié avant l'installation de Tailscale, scannez une nouvelle fois le QR code ci-dessus.", fontSize = 13.sp)
                n.tailscale.expiry?.let { e ->
                    val soon = e.isBefore(java.time.Instant.now().plus(30, java.time.temporal.ChronoUnit.DAYS))
                    val date = java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.FRANCE).withZone(java.time.ZoneId.systemDefault()).format(e)
                    Text("À faire une fois : par sécurité, Tailscale déconnectera un de ces appareils le $date, et les vidéos n'arriveraient plus de dehors. " +
                        "Pour l'éviter, ouvrez la liste de vos appareils, puis pour chacun : menu « … » › « Disable key expiry ».", color = if (soon) Warn else Color.Unspecified, fontSize = 13.sp)
                    OutlinedButton(onClick = { browse(Tailscale.MACHINES) }) { Text("Ouvrir la liste de mes appareils Tailscale") }
                }
            }
        }
    } }
}

@Composable
private fun VerifyTab() {
    var session by remember { mutableStateOf<File?>(null) }
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<Verifier.Report?>(null) }
    var reportFile by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    fun run(decrypt: Boolean) {
        val s = session ?: return
        val id = key.trim().takeIf { it.isNotEmpty() }?.let { k -> runCatching { Age.parseIdentity(k) }.getOrElse { status = "Clé de secours invalide"; return } }
        busy = true; report = null
        // Les vidéos déchiffrées vont sur CET ordinateur, jamais dans le dossier de la prise (qui peut être sur le NAS).
        val outDir = File(System.getProperty("user.home"), "Témoin-déchiffré/${s.name}")
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { Verifier(id).verify(s, if (decrypt) outDir else null) { msg -> status = msg } }
                val out = withContext(Dispatchers.IO) {
                    runCatching { Verifier.write(r, File(s, "rapport-verification.html")) }
                        .getOrElse { Verifier.write(r, File(System.getProperty("user.home"), "rapport-verification-${s.name}.html")) }
                }
                report = r; reportFile = out
                status = (if (decrypt) "Vidéos déchiffrées dans ${outDir.path}. " else "") + "Rapport : ${out.path}"
            } catch (e: Exception) {
                status = "Erreur : ${e.message}"
            } finally { busy = false }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Choisissez le dossier d'une prise (par exemple Temoin/2026-12-21_22-10-05 sur le NAS ou dans le dossier de réception).")
        OutlinedButton(onClick = { chooseFolder(session)?.let { session = it; report = null } }) { Text(session?.path ?: "Choisir le dossier de la prise") }
        OutlinedTextField(key, { key = it }, label = { Text("Clé de secours (AGE-SECRET-KEY-…), seulement pour les vidéos chiffrées") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { run(false) }, enabled = session != null && !busy) { Text("Vérifier") }
            Button(onClick = { run(true) }, enabled = session != null && !busy) { Text("Vérifier et déchiffrer") }
            reportFile?.let { f -> OutlinedButton(onClick = { runCatching { Desktop.getDesktop().open(f) } }) { Text("Ouvrir le rapport") } }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status, fontSize = 13.sp)
        report?.let { r ->
            Text(r.title, color = when (r.verdict) { Verifier.Verdict.COMPLETE -> Ok; Verifier.Verdict.ANOMALY -> Rec; else -> Warn }, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            (r.reasons + r.dates).forEach { Text("• $it", fontSize = 13.sp) }
            LazyColumn(Modifier.fillMaxSize()) {
                items(r.lines) { l ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text(when (l.ok) { true -> "✔"; false -> "✘"; null -> "–" }, color = when (l.ok) { true -> Color(0xFF7BD88F); false -> Rec; null -> Color.Gray }, modifier = Modifier.width(28.dp))
                        Column { Text(l.what, fontWeight = FontWeight.SemiBold); Text(l.detail, fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}
