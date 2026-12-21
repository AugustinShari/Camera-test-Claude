package org.temoin

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.view.Surface
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Service au premier plan qui possède la caméra, le micro et la file d'envoi.
 * Android exige qu'il soit démarré pendant que l'app est visible : tous les raccourcis
 * (tuile, widget, raccourci, assistant vocal) ouvrent donc d'abord MainActivity.
 * Une fois lancé, l'enregistrement continue écran éteint.
 */
class RecorderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var settings: Settings
    private lateinit var uploader: Uploader
    private var recorder: CameraRecorder? = null
    private var proof: ProofChain? = null
    private var lightProof: ProofChain? = null
    /** Vrai pendant la finalisation d'une prise (fichier complet, horodatage) : le service ne doit pas s'arrêter. */
    @Volatile private var finalizing = false
    private class Session(val dir: File, val name: String, val wholePart: File)
    private var session: Session? = null
    private var wakeLock: PowerManager.WakeLock? = null
    /** Empreinte + chiffrement de chaque segment, hors des fils vidéo (qui ne doivent jamais attendre). */
    private var segExec = Executors.newSingleThreadExecutor()
    private val createdAt = System.currentTimeMillis()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = Settings(this)
        uploader = Uploader(this, sessionsRoot(this), settings, scope)
        segExec.execute { recoverPlaintext() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RECORD -> startRecording()
            ACTION_STOP -> stopRecording()
            else -> startUploadOnly()
        }
        return START_NOT_STICKY
    }

    private fun startRecording() {
        if (recorder != null) return
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        if (hasMic) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        ServiceCompat.startForeground(this, NOTIF_ID, notification("Enregistrement en cours", true), types)

        val name = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date())
        val dir = File(sessionsRoot(this), name).apply { mkdirs() }
        val segDir = File(dir, SEG_DIR).apply { mkdirs() }
        val lightDir = File(dir, LIGHT_DIR)
        val wholePart = File(dir, WHOLE_PART)
        session = Session(dir, name, wholePart)
        val enc = settings.encrypt
        val recipients = settings.ageRecipients.mapNotNull { runCatching { Age.parseRecipient(it) }.getOrNull() }
        val chain = ProofChain(dir, name, enc, "full").also { proof = it }
        RecorderState.error.value = null
        RecorderState.segments.value = 0
        RecorderState.encrypted.value = enc && recipients.isNotEmpty()
        if (segExec.isShutdown) segExec = Executors.newSingleThreadExecutor()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "temoin:rec").apply { acquire(6 * 60 * 60 * 1000L) }

        fun process(seg: File, durUs: Long, pc: ProofChain, countIt: Boolean) = segExec.execute {
            runCatching {
                pc.add(seg, durUs) // empreinte de la vidéo en clair, avant chiffrement
                if (recipients.isNotEmpty()) sealFile(seg, recipients)
                if (countIt) RecorderState.segments.value += 1
                uploader.poke()
            }.onFailure { RecorderState.error.value = "Traitement d'un segment : ${it.message}" }
        }
        val rec = CameraRecorder(this, segDir, settings.segmentSeconds, settings.useFrontCamera,
            onSegment = { seg, d -> process(seg, d, chain, true) },
            onError = { RecorderState.error.value = it })
        recorder = rec
        val wantLight = settings.lightFirst
        if (wantLight) { lightDir.mkdirs(); lightProof = ProofChain(lightDir, name, enc, "light") }
        runCatching {
            rec.start(withAudio = hasMic, withLight = wantLight, lightDir = lightDir, wholeFile = wholePart,
                onLightSegment = { seg, d -> lightProof?.let { process(seg, d, it, false) } })
        }.onFailure {
            RecorderState.error.value = "Démarrage impossible : ${it.message}"
            recorder = null
            stopRecording()
            return
        }
        RecorderState.lightActive.value = rec.hasLight
        previewSurface?.let { rec.setPreview(it) }
        RecorderState.codec.value = rec.codecName
        RecorderState.startedAt.value = System.currentTimeMillis()
        RecorderState.recording.value = true
        uploader.start()
    }

    private fun stopRecording() {
        val rec = recorder
        recorder = null
        RecorderState.recording.value = false
        RecorderState.decoy.value = false
        finalizing = true
        val manifests = listOfNotNull(proof?.manifestFile, lightProof?.manifestFile)
        val chain = proof
        val sess = session
        proof = null; lightProof = null; session = null
        scope.launch {
            rec?.stop()
            // Attendre que les derniers segments soient hachés et chiffrés.
            val exec = segExec
            exec.shutdown(); exec.awaitTermination(30, TimeUnit.SECONDS)
            segExec = Executors.newSingleThreadExecutor()
            if (sess != null && chain != null) publishComplete(sess, chain)
            // Horodatage certifié du manifeste final (Q24). Sans réseau : la vidéo reste valable, sans ce sceau.
            for (m in manifests.filter { it.exists() }) {
                runCatching { TimeStamp.stampFile(settings.tsaUrl, m) }
                    .onFailure { RecorderState.uploadError.value = "Horodatage certifié impossible (${it.message})" }
            }
            wakeLock?.let { if (it.isHeld) it.release() } // garder le processeur éveillé jusqu'à la fin du hachage et du chiffrement
            finalizing = false
            uploader.poke()
            startUploadOnly()
        }
    }

    /**
     * Fichier unique de la prise entière : empreinte ajoutée au manifeste (donc couverte par l'horodatage),
     * puis chiffrement éventuel, puis publication sous un nom en .mp4 que la file d'envoi reconnaît.
     */
    private fun publishComplete(sess: Session, chain: ProofChain) {
        val part = sess.wholePart
        if (!part.exists() || part.length() == 0L) return
        runCatching {
            val durMs = runCatching {
                android.media.MediaMetadataRetriever().use { r ->
                    r.setDataSource(part.path)
                    r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
                }
            }.getOrDefault(0L)
            // Ne publier que si le fichier est lisible et couvre bien toute la prise (sinon les morceaux font foi).
            val expected = chain.totalDurationMs()
            if (durMs <= 0 || durMs < expected - (settings.segmentSeconds * 1000L + 2000)) {
                part.delete(); RecorderState.error.value = "Fichier complet incomplet : non publié, les morceaux font foi"; return
            }
            val recipientsCheck = settings.ageRecipients.isNotEmpty()
            if (recipientsCheck && sess.dir.usableSpace < part.length() + 200L * 1024 * 1024) {
                part.delete(); RecorderState.error.value = "Espace insuffisant pour chiffrer le fichier complet : les morceaux font foi"; return
            }
            val fileName = "${sess.name}.mp4"
            chain.addComplete(fileName, ProofChain.sha256(part), part.length(), durMs)
            val recipients = settings.ageRecipients.mapNotNull { runCatching { Age.parseRecipient(it) }.getOrNull() }
            if (recipients.isNotEmpty()) {
                val tmp = File(sess.dir, "$fileName.age.part")
                Age.encryptFile(part, tmp, recipients)
                if (tmp.renameTo(File(sess.dir, "$fileName.age"))) part.delete()
            } else part.renameTo(File(sess.dir, fileName))
        }.onFailure { RecorderState.error.value = "Fichier complet : ${it.message} (les morceaux restent disponibles)" }
    }

    /** Chiffre un segment vers les clés publiques, puis efface la version en clair (Q23). */
    private fun sealFile(seg: File, recipients: List<ByteArray>) {
        val part = File(seg.path + ".age.part")
        Age.encryptFile(seg, part, recipients)
        if (part.renameTo(File(seg.path + ".age"))) seg.delete()
    }

    /** Après un plantage : ne jamais envoyer en clair un segment qui aurait dû être chiffré. */
    private fun recoverPlaintext() {
        // Fichier complet d'une prise interrompue par un plantage : inutilisable, les morceaux font foi.
        sessionsRoot(this).walkTopDown().filter { it.name == WHOLE_PART && it.lastModified() < createdAt }.forEach { it.delete() }
        sessionsRoot(this).walkTopDown().filter { it.name.endsWith(".age.part") && it.lastModified() < createdAt && !finalizing }.forEach { it.delete() }
        val recipients = settings.ageRecipients.mapNotNull { runCatching { Age.parseRecipient(it) }.getOrNull() }
        if (recipients.isEmpty()) return
        sessionsRoot(this).walkTopDown().filter { it.isFile && it.name.endsWith(".mp4") && it.lastModified() < createdAt }
            .filter { f -> f.parentFile!!.listFiles().orEmpty().none { it.name.startsWith(f.name + ".ok-") } }
            .forEach { runCatching { sealFile(it, recipients) } }
    }

    /** Après la prise (ou au lancement de l'app) : finit d'envoyer ce qui reste, puis s'arrête. */
    private fun startUploadOnly() {
        if (recorder != null) return
        ServiceCompat.startForeground(this, NOTIF_ID, notification("Envoi des vidéos en cours", false),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        uploader.start()
        scope.launch {
            uploader.drainThenIdle {
                if (recorder == null && !finalizing) { ServiceCompat.stopForeground(this@RecorderService, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf() }
            }
        }
    }

    // Android 15+ : le type dataSync est limité à 6 h par 24 h ; on s'arrête proprement.
    override fun onTimeout(startId: Int, fgsType: Int) {
        if (recorder == null && !finalizing) stopSelf()
    }

    /** Nouvelle destination ou réglage modifié : relancer les files d'envoi. */
    fun settingsChanged() { RecorderState.error.value = null; uploader.start(); uploader.poke() }

    fun attachPreview(surface: Surface?) { recorder?.setPreview(surface) }

    private fun notification(text: String, recording: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, TemoinApp.CHANNEL)
            .setSmallIcon(R.drawable.ic_rec)
            .setContentTitle("Témoin")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(if (recording) NotificationCompat.CATEGORY_SERVICE else NotificationCompat.CATEGORY_PROGRESS)
            .build()
    }

    override fun onDestroy() {
        recorder?.stop(); recorder = null
        RecorderState.recording.value = false
        scope.cancel()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_RECORD = "org.temoin.service.RECORD"
        const val ACTION_STOP = "org.temoin.service.STOP"
        private const val NOTIF_ID = 1
        const val SEG_DIR = "morceaux"
        const val LIGHT_DIR = "version-legere"
        const val WHOLE_PART = ".video-complete.part"
        @Volatile var instance: RecorderService? = null
        @Volatile var previewSurface: Surface? = null

        fun sessionsRoot(c: Context) = File(c.filesDir, "sessions").apply { mkdirs() }

        fun send(c: Context, action: String?) =
            ContextCompat.startForegroundService(c, Intent(c, RecorderService::class.java).setAction(action))
    }
}
