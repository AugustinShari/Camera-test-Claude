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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Rec = Color(0xFFFF453A)
private val Bg = Color(0xFF0E1013)
private val Panel = Color(0xFF1B1F25)
private val Mute = Color(0xFFAAB1BC)

class MainActivity : ComponentActivity() {
    private var recordWhenReady = false

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.CAMERA] == true && recordWhenReady) startRecording()
        recordWhenReady = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
        // Des vidéos d'une session précédente restent à envoyer ? On reprend l'envoi.
        if (!RecorderState.recording.value && RecorderService.instance == null) RecorderService.send(this, null)
        setContent { MaterialTheme(colorScheme = darkColorScheme(primary = Rec, background = Bg, surface = Panel)) { App() } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent?) {
        if (i?.action == ACTION_RECORD) { setIntent(Intent(this, MainActivity::class.java)); requestRecord() }
    }

    fun requestRecord() {
        val needed = buildList {
            add(Manifest.permission.CAMERA); add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startRecording()
        else { recordWhenReady = true; askPermissions.launch(needed.toTypedArray()) }
    }

    private fun startRecording() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        RecorderService.send(this, RecorderService.ACTION_RECORD)
    }

    fun stopRecording() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        RecorderService.send(this, RecorderService.ACTION_STOP)
    }

    fun setDim(on: Boolean) {
        window.attributes = window.attributes.apply { screenBrightness = if (on) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
    }

    companion object {
        const val ACTION_RECORD = "org.temoin.action.RECORD"
        fun recordIntent(c: Context) = Intent(c, MainActivity::class.java).setAction(ACTION_RECORD)
    }
}

@Composable
private fun App() {
    var screen by remember { mutableStateOf("home") }
    Surface(Modifier.fillMaxSize(), color = Bg) {
        when (screen) {
            "settings" -> SettingsScreen { screen = "home" }
            else -> HomeScreen(onSettings = { screen = "settings" })
        }
    }
}

@Composable
private fun HomeScreen(onSettings: () -> Unit) {
    val act = androidx.activity.compose.LocalActivity.current as MainActivity
    val recording by RecorderState.recording.collectAsState()
    val startedAt by RecorderState.startedAt.collectAsState()
    val segments by RecorderState.segments.collectAsState()
    val pending by RecorderState.pending.collectAsState()
    val uploaded by RecorderState.uploaded.collectAsState()
    val upErr by RecorderState.uploadError.collectAsState()
    val err by RecorderState.error.collectAsState()
    val codec by RecorderState.codec.collectAsState()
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

    Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Témoin", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
            TextButton(onClick = onSettings, enabled = !recording) { Text("Réglages") }
        }
        val status = when {
            recording -> "● Enregistrement ${fmt((now - startedAt) / 1000)} · $segments morceaux · $codec"
            pending > 0 -> "Envoi : $pending morceau(x) en attente"
            else -> "Prêt"
        }
        Text(status, color = if (recording) Rec else Mute, fontSize = 15.sp, modifier = Modifier.padding(vertical = 6.dp))
        Text("Envoyés : $uploaded · en attente : $pending", color = Mute, fontSize = 13.sp)
        (err ?: upErr)?.let { Text(it, color = Color(0xFFFFB4AB), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }

        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
            if (recording) CameraPreview() else
                Text("L'aperçu apparaît pendant l'enregistrement.\nRaccourcis : tuile « Filmer », widget, appui long sur l'icône.",
                    color = Mute, fontSize = 14.sp, modifier = Modifier.align(Alignment.Center).padding(24.dp))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { dim = true; act.setDim(true) }, enabled = recording) { Text("Assombrir") }
            RecordButton(recording, onStart = { act.requestRecord() }, onStop = { act.stopRecording() })
            Spacer(Modifier.width(110.dp))
        }
        Text(if (recording) "Maintenir le bouton pour arrêter" else "Toucher pour filmer",
            color = Mute, fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp))
    }
}

/** Démarre d'un appui ; s'arrête seulement par un appui long (Q10B) pour éviter les fausses manœuvres. */
@Composable
private fun RecordButton(recording: Boolean, onStart: () -> Unit, onStop: () -> Unit) {
    Box(
        Modifier.size(84.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).padding(8.dp)
            .clip(if (recording) RoundedCornerShape(10.dp) else CircleShape).background(Rec)
            .semantics {
                contentDescription = if (recording) "Arrêter l'enregistrement, appui long" else "Filmer"
                if (recording) onLongClick("Arrêter") { onStop(); true }
            }
            .pointerInput(recording) {
                detectTapGestures(onTap = { if (!recording) onStart() }, onLongPress = { if (recording) onStop() })
            }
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

@Composable
private fun SettingsScreen(onBack: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val s = remember { Settings(ctx) }
    var url by remember { mutableStateOf(s.webdavUrl) }
    var user by remember { mutableStateOf(s.webdavUser) }
    var pass by remember { mutableStateOf(s.webdavPassword) }
    var seg by remember { mutableFloatStateOf(s.segmentSeconds.toFloat()) }
    var del by remember { mutableStateOf(s.deleteAfterUpload) }
    var front by remember { mutableStateOf(s.useFrontCamera) }
    var result by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun save() { s.webdavUrl = url; s.webdavUser = user; s.webdavPassword = pass; s.segmentSeconds = seg.toInt(); s.deleteAfterUpload = del; s.useFrontCamera = front }
    BackHandler { save(); onBack() }

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Réglages", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("Stockage WebDAV : NAS (Synology, QNAP, TrueNAS), Nextcloud…", color = Mute, fontSize = 14.sp)
        OutlinedTextField(url, { url = it }, label = { Text("Adresse (https://…)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(user, { user = it }, label = { Text("Utilisateur") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(pass, { pass = it }, label = { Text("Mot de passe") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Text("Conseil : créez sur le NAS un compte réservé à l'app, avec un droit d'écriture seul sur un dossier. Si le téléphone est saisi, ses identifiants ne permettront pas d'effacer les vidéos.",
            color = Mute, fontSize = 13.sp)
        Button(onClick = {
            save(); result = "Test en cours…"
            scope.launch { result = withContext(Dispatchers.IO) { WebDavClient(s.webdavUrl, s.webdavUser, s.webdavPassword).test() } }
        }) { Text("Tester l'envoi") }
        if (result.isNotEmpty()) Text(result, color = Color.White, fontSize = 14.sp)

        HorizontalDivider()
        Text("Durée des morceaux envoyés : ${seg.toInt()} s", color = Color.White)
        Slider(seg, { seg = it }, valueRange = 1f..6f, steps = 4)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Caméra avant par défaut", color = Color.White, modifier = Modifier.weight(1f)); Switch(front, { front = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Supprimer du téléphone après envoi confirmé", color = Color.White, modifier = Modifier.weight(1f)); Switch(del, { del = it })
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { save(); onBack() }, modifier = Modifier.fillMaxWidth()) { Text("Enregistrer") }
    }
}

private fun fmt(s: Long) = "%02d:%02d".format(s / 60, s % 60)
