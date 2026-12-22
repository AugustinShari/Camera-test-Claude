package org.temoin

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val Rec = Color(0xFFFF453A)
internal val Bg = Color(0xFF0E1013)
internal val Panel = Color(0xFF1B1F25)
internal val Mute = Color(0xFFAAB1BC)

class MainActivity : ComponentActivity() {
    private var recordWhenReady = false
    /** Écran affiché ; tenu par l'activité pour qu'un déclencheur ramène TOUJOURS à l'écran d'enregistrement. */
    internal var screen by mutableStateOf("home")

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.CAMERA] == true && recordWhenReady) startRecording() else releaseLockScreen()
        recordWhenReady = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Aucune fenêtre d'une autre app par-dessus Témoin : elle pourrait cacher un vrai bouton sous un faux.
        if (Build.VERSION.SDK_INT >= 31) runCatching { window.setHideOverlayWindows(true) }
        val quick = isRecord(intent)
        // Activité recréée (rotation, mort du processus) ou relancée depuis les récents : ne pas relancer un enregistrement tout seul.
        if (savedInstanceState == null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) handle(intent)
        // Des vidéos d'une session précédente restent à envoyer ? On reprend l'envoi.
        if (!RecorderState.recording.value && RecorderService.instance == null) RecorderService.send(this, null)
        // Premier lancement : choix du profil (sauf si un raccourci a déjà lancé un enregistrement).
        if (savedInstanceState == null && Settings(this).profile.isEmpty() && !quick && !RecorderState.recording.value) screen = "profile"
        setContent { MaterialTheme(colorScheme = darkColorScheme(primary = Rec, onPrimary = Color.White, background = Bg, surface = Panel)) { App() } }
    }

    /** App rouverte alors que l'envoi s'était arrêté (fermé par Android, limite de 6 h) : le reprendre s'il reste quelque chose. */
    override fun onStart() {
        super.onStart()
        if (RecorderService.instance != null) return
        lifecycleScope.launch {
            val left = withContext(Dispatchers.IO) { runCatching { Uploader.left(RecorderService.sessionsRoot(this@MainActivity), Settings(this@MainActivity)) > 0 }.getOrDefault(false) }
            if (left && RecorderService.instance == null) RecorderService.send(this@MainActivity, null)
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    /** Demande de filmer venue de Témoin lui-même (tuile, widget, raccourci). L'écran principal est ouvert à toutes les apps : aucune autre ne doit pouvoir faire filmer. */
    private fun isRecord(i: Intent?) = i?.action == ACTION_RECORD &&
        runCatching { i.getStringExtra(TOKEN) }.getOrNull() == Settings(this).triggerToken // contenu illisible (Android 11 et 12) : une demande étrangère, et surtout pas une panne pendant une prise

    private fun handle(i: Intent?) {
        if (isRecord(i)) {
            setIntent(Intent(this, MainActivity::class.java))
            screen = "home" // jamais l'assistant ni les réglages par-dessus l'écran verrouillé
            // Seul un déclenchement d'enregistrement peut s'afficher par-dessus l'écran verrouillé (jamais les réglages ni l'historique).
            setShowWhenLocked(true); setTurnScreenOn(true)
            requestRecord()
        }
    }

    fun requestRecord() {
        if (RecorderState.decoy.value) { RecorderState.resumeFromDecoy(); return } // bouton rouge, tuile ou raccourci : même comportement
        val needed = buildList {
            add(Manifest.permission.CAMERA); add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val granted = { p: String -> ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED }
        // Caméra ET micro : un micro refusé une fois est redemandé (s'il est refusé définitivement, la prise part sans son, avec un message).
        if (granted(Manifest.permission.CAMERA) && granted(Manifest.permission.RECORD_AUDIO)) startRecording()
        else { recordWhenReady = true; askPermissions.launch(needed.toTypedArray()) }
    }

    private fun startRecording() {
        RecorderService.send(this, RecorderService.ACTION_RECORD)
    }

    fun stopRecording() {
        RecorderService.send(this, RecorderService.ACTION_STOP)
        showFilming(false)
    }

    /** Écran allumé pendant la prise seulement. Après un arrêt, vrai ou faux, le téléphone doit se comporter exactement pareil. */
    fun showFilming(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); releaseLockScreen() }
    }

    /** Après la prise, l'app ne doit plus être visible par-dessus l'écran verrouillé. */
    fun releaseLockScreen() { setShowWhenLocked(false); setTurnScreenOn(false) }

    /** Réglages et historique : déverrouillage obligatoire si le téléphone est verrouillé. */
    fun unlockThen(block: () -> Unit) {
        val km = getSystemService(android.app.KeyguardManager::class.java)
        if (!km.isKeyguardLocked) { releaseLockScreen(); block(); return }
        km.requestDismissKeyguard(this, object : android.app.KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { releaseLockScreen(); block() } // verrouiller à nouveau cachera bien les réglages
        })
    }

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { Alert.openWithFreshLocation(this, Settings(this)) }

    /** Alerte SMS aux proches (Q11D) ; demande la position la première fois, l'alerte part même si elle est refusée. */
    fun sendAlert() {
        if (Alert.hasLocationPermission(this)) Alert.openWithFreshLocation(this, Settings(this))
        else askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    fun setDim(on: Boolean) {
        window.attributes = window.attributes.apply { screenBrightness = if (on) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
    }

    companion object {
        const val ACTION_RECORD = "org.temoin.action.RECORD"
        private const val TOKEN = "jeton"
        /** À garder dans l'app : ce jeton, tiré au sort sur ce téléphone, est ce qui distingue une demande de Témoin de celle d'une autre app. */
        internal fun recordIntent(c: Context) = Intent(c, MainActivity::class.java).setAction(ACTION_RECORD).putExtra(TOKEN, Settings(c).triggerToken)
    }
}

@Composable
private fun App() {
    val act = androidx.activity.compose.LocalActivity.current as MainActivity
    val recording by RecorderState.recording.collectAsState()
    val decoy by RecorderState.decoy.collectAsState()
    val filming = recording && !decoy
    var wasFilming by remember { mutableStateOf(filming) }
    LaunchedEffect(filming) {
        if (filming) { act.screen = "home"; act.showFilming(true) } // bouton d'accueil, tuile, raccourci : montrer le bouton rouge, quel que soit l'écran ouvert
        else if (wasFilming) act.showFilming(false) // prise terminée, même arrêtée par le service
        wasFilming = filming
    }
    val failed by RecorderState.failedStarts.collectAsState()
    val failedBefore = remember { failed }
    LaunchedEffect(failed) { if (failed > failedBefore) act.releaseLockScreen() }
    Surface(Modifier.fillMaxSize(), color = Bg) {
        when (act.screen) {
            "profile" -> ProfileScreen(onLater = { act.screen = "home" }) { p -> act.screen = if (p.missing(Settings(act)).isNotEmpty()) "setup" else "home" }
            "setup" -> SetupScreen(onDone = { act.screen = "home" }, onAdvanced = { act.screen = "settings" })
            "settings" -> SettingsScreen(onBack = { act.screen = "home" }, onChangeProfile = { act.screen = "profile" }, onSetup = { act.screen = "setup" })
            "history" -> HistoryScreen(onBack = { act.screen = "home" })
            else -> HomeScreen(onSettings = { act.screen = "settings" }, onHistory = { act.screen = "history" }, onSetup = { act.screen = "setup" })
        }
    }
}

@Composable
private fun HomeScreen(onSettings: () -> Unit, onHistory: () -> Unit, onSetup: () -> Unit) {
    val act = androidx.activity.compose.LocalActivity.current as MainActivity
    val recording by RecorderState.recording.collectAsState()
    val startedAt by RecorderState.startedAt.collectAsState()
    val segments by RecorderState.segments.collectAsState()
    val realPending by RecorderState.pending.collectAsState()
    val realUploaded by RecorderState.uploaded.collectAsState()
    val upErr by RecorderState.uploadError.collectAsState()
    val realError by RecorderState.error.collectAsState()
    val codec by RecorderState.codec.collectAsState()
    val decoy by RecorderState.decoy.collectAsState()
    val light by RecorderState.lightActive.collectAsState()
    val dualOn by RecorderState.dual.collectAsState()
    val encrypted by RecorderState.encrypted.collectAsState()
    val waitingWifi by RecorderState.waitingWifi.collectAsState()
    val settings = remember { Settings(act) }
    val (pending, uploaded, err) = remember(decoy, realPending, realUploaded, realError) { RecorderState.shown(realPending, realUploaded, realError) }
    var askPin by remember { mutableStateOf(false) }
    var dim by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(recording) { while (recording) { now = System.currentTimeMillis(); delay(500) } }
    LaunchedEffect(recording) { if (!recording && dim) { dim = false; act.setDim(false) } }

    if (dim && recording) {
        BackHandler { dim = false; act.setDim(false) }
        // Écran assombri (Q11B) : l'indicateur d'enregistrement reste visible, comme l'exigent les stores.
        Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { dim = false; act.setDim(false) })
        }) {
            Row(Modifier.align(Alignment.TopEnd).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Rec))
                Spacer(Modifier.width(6.dp)); Text("REC", color = Color(0xFF6B6F76), fontSize = 12.sp)
            }
            Text("Toucher deux fois pour rallumer", color = Color(0xFF3A3D42), fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp))
        }
        return
    }

    val showRecording = recording && !decoy
    // Prise arrêtée, vraiment ou non : même fenêtre, mêmes mots, même résultat visible. Le vrai code arrête alors la prise cachée, sans un mot.
    if (askPin) PinDialog(
        title = if (showRecording) "Code d'arrêt" else "Vérifier votre code d'arrêt",
        confirm = if (showRecording) "Arrêter" else "Valider",
        dismiss = if (showRecording) "Continuer à filmer" else "Annuler",
        onDismiss = { askPin = false },
        onPin = { pin ->
            when {
                pin == settings.stopPin -> { askPin = false; RecorderState.unhide(act); if (recording) act.stopRecording(); null }
                settings.duressPin.isNotEmpty() && pin == settings.duressPin -> {
                    // Code de contrainte (Q10D) : l'écran affiche « arrêté », l'enregistrement et l'envoi continuent.
                    askPin = false; if (showRecording) { RecorderState.beginDecoy(); act.showFilming(false) }; null
                }
                else -> "Code incorrect"
            }
        })
    val requestStop = { if (settings.stopPin.isEmpty()) act.stopRecording() else askPin = true }

    Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Témoin", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Profile.of(settings.profile)?.let { Text("Profil ${it.title}", color = Mute, fontSize = 13.sp) }
            }
            if (!showRecording) TextButton(onClick = { act.unlockThen(onHistory) }) { Text("Historique") }
            // Pendant le faux arrêt, tout se comporte exactement comme après un vrai arrêt (une demande de code trahirait la prise) ;
            // les réglages sensibles y restent de toute façon protégés par l'empreinte.
            TextButton(onClick = { act.unlockThen(onSettings) }, enabled = !showRecording) { Text("Réglages") }
        }
        val status = when {
            showRecording -> "● Enregistrement ${fmt((now - startedAt) / 1000)} · $segments morceaux · $codec"
            pending > 0 -> "Envoi : $pending fichier(s) en attente"
            else -> "Prêt"
        }
        Text(status, color = if (showRecording) Rec else Mute, fontSize = 15.sp, modifier = Modifier.padding(vertical = 6.dp))
        val flags = listOfNotNull(if (encrypted) "chiffré" else null, if (light) "version légère d'abord" else null,
            if (waitingWifi) "pleine qualité en attente du Wi-Fi" else null).joinToString(" · ")
        Text("Envoyés : $uploaded · en attente : $pending" + if (flags.isNotEmpty()) " · $flags" else "", color = Mute, fontSize = 13.sp)
        listOfNotNull(err, upErr.takeUnless { it == Uploader.NO_STORAGE && settings.storageConfigured }).forEach { Text(it, color = Color(0xFFFFB4AB), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }

        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
            if (showRecording) {
                CameraPreview()
                // Bascule avant/arrière (Q16B), seulement en mode une caméra.
                if (!dualOn) FilledTonalButton(onClick = { RecorderService.instance?.switchCamera() },
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) { Text("Changer de caméra") }
                else Text("Avant + arrière", color = Color.White, fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).background(Color(0x99000000)).padding(6.dp))
            } else Column(Modifier.align(Alignment.Center).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val missing = remember(recording) { Profile.of(settings.profile)?.missing(settings).orEmpty().filter { !it.contains("facultatif") } }
                if (missing.isNotEmpty()) {
                    Text("Encore ${if (missing.size == 1) "une étape" else "${missing.size} étapes"} pour être protégé :", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(missing.first().replaceFirstChar { it.uppercase() }, color = Mute, fontSize = 14.sp)
                    Button(onClick = { act.unlockThen(onSetup) }) { Text("Continuer avec l'assistant") }
                } else Text("Touchez le bouton rouge pour filmer.\nMaintenez-le pour arrêter.", color = Mute, fontSize = 15.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                val dualOk = remember { CameraRecorder.dualSupported(act) }
                var cam by remember { mutableStateOf(if (settings.dualCamera && dualOk) "deux" else if (settings.useFrontCamera) "avant" else "arriere") }
                CameraChoice(cam, dualOk) { c -> cam = c; settings.dualCamera = c == "deux"; settings.useFrontCamera = c == "avant" }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { dim = true; act.setDim(true) }, enabled = showRecording, modifier = Modifier.width(120.dp)) { Text("Assombrir") }
            RecordButton(showRecording,
                onTap = { if (!showRecording) act.requestRecord() },
                // Appui long : toujours possible, y compris pendant le faux arrêt ; sans prise en cours, la même fenêtre s'ouvre pour ne rien trahir.
                onLongPress = { if (recording || settings.stopPin.isNotEmpty()) requestStop() },
                longLabel = if (showRecording) "Arrêter" else if (settings.stopPin.isNotEmpty()) "Vérifier le code d'arrêt" else null)
            OutlinedButton(onClick = { act.sendAlert() }, enabled = settings.alertNumbers.isNotBlank(), modifier = Modifier.width(120.dp)) { Text("Alerter") }
        }
        Text(if (showRecording) "Maintenir le bouton pour arrêter" else "Toucher pour filmer",
            color = Mute, fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp))
    }
}

/** Démarre d'un appui ; s'arrête seulement par un appui long (Q10B) pour éviter les fausses manœuvres. */
@Composable
private fun RecordButton(recording: Boolean, onTap: () -> Unit, onLongPress: () -> Unit, longLabel: String?) {
    val tap by rememberUpdatedState(onTap)
    val longPress by rememberUpdatedState(onLongPress)
    Box(
        Modifier.size(84.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).padding(8.dp)
            .clip(if (recording) RoundedCornerShape(10.dp) else CircleShape).background(Rec)
            .semantics {
                contentDescription = if (recording) "Arrêter l'enregistrement, appui long" else "Filmer"
                if (longLabel != null) onLongClick(longLabel) { onLongPress(); true }
            }
            .pointerInput(Unit) { detectTapGestures(onTap = { tap() }, onLongPress = { longPress() }) }
    )
}

@Composable
private fun CameraPreview() {
    AndroidView(factory = { ctx ->
        SurfaceView(ctx).apply {
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {
                    RecorderService.previewSurface = h.surface; RecorderService.instance?.attachPreview(h.surface)
                }
                override fun surfaceDestroyed(h: SurfaceHolder) {
                    RecorderService.previewSurface = null; RecorderService.instance?.attachPreview(null)
                }
            })
        }
    }, modifier = Modifier.fillMaxSize())
}

/** Codes et clés : ni capture d'écran, ni enregistrement d'écran, ni aperçu dans les applis récentes. */
internal val SecureDialog = androidx.compose.ui.window.DialogProperties(securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn)

@Composable
internal fun PinDialog(title: String = "Code d'arrêt", message: String? = null, confirm: String = "Arrêter",
                       dismiss: String = "Annuler", onDismiss: () -> Unit, onPin: (String) -> String?) {
    val ctx = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, properties = SecureDialog,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                message?.let { Text(it) }
                OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(8) }, singleLine = true, label = { Text("Code") },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                msg?.let { Text(it, color = Color(0xFFFFB4AB)) }
            }
        },
        confirmButton = { TextButton(onClick = { msg = CodeGuard.attempt(ctx, pin, onPin); pin = "" }, enabled = pin.isNotEmpty()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismiss) } })
}

private fun fmt(s: Long) = "%02d:%02d".format(s / 60, s % 60)
