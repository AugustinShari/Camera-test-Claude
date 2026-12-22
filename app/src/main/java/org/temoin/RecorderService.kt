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
    /** Nombre de prises en cours de finalisation (fichier complet, horodatage) : le service ne doit pas s'arrêter. */
    private val finalizingCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val finalizing get() = finalizingCount.get() > 0
    /** Tout ce qui appartient à UNE prise : une nouvelle prise lancée pendant la finalisation de la précédente ne le partage pas. */
    private class Session(val dir: File, val name: String, val chain: ProofChain, val frontChain: ProofChain?, var lightChain: ProofChain?,
                          val exec: java.util.concurrent.ExecutorService, val wakeLock: PowerManager.WakeLock)
    private var session: Session? = null
    /** Empreinte + chiffrement de chaque segment, hors des fils vidéo (qui ne doivent jamais attendre). */
    /** Fil de service (récupération après plantage) ; chaque prise a son propre fil (Session.exec). */
    private val segExec = Executors.newSingleThreadExecutor()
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
        val enc = settings.encrypt
        val recipients = settings.ageRecipients.mapNotNull { runCatching { Age.parseRecipient(it) }.getOrNull() }
        val chain = ProofChain(dir, name, enc, "full").also { proof = it }
        val frontChain = if (settings.dualCamera) ProofChain(dir, name, enc, "avant", "manifest-avant.json") else null
        val exec = Executors.newSingleThreadExecutor()
        val wl = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "temoin:rec").apply { acquire(6 * 60 * 60 * 1000L) }
        session = Session(dir, name, chain, frontChain, null, exec, wl)
        RecorderState.currentSession.value = name
        RecorderState.error.value = if (!hasMic) "Micro non autorisé : vidéo sans son (Réglages Android › Applications › Témoin › Autorisations)" else null
        RecorderState.segments.value = 0
        RecorderState.encrypted.value = enc && recipients.isNotEmpty()

        fun process(seg: File, startUs: Long, durUs: Long, pc: ProofChain, countIt: Boolean) = exec.execute {
            runCatching {
                pc.add(seg, startUs, durUs) // empreinte de la vidéo en clair, avant chiffrement
                if (recipients.isNotEmpty()) sealFile(seg, recipients)
                if (countIt) RecorderState.segments.value += 1
                uploader.poke()
            }.onFailure { RecorderState.error.value = "Traitement d'un segment : ${it.message}" }
        }
        val rec = CameraRecorder(this, settings.segmentSeconds, onError = { RecorderState.error.value = it })
        recorder = rec
        val main = CameraRecorder.Target(segDir, File(dir, WHOLE_PART)) { seg, at, d -> process(seg, at, d, chain, true) }
        val light = if (settings.lightFirst) {
            lightDir.mkdirs(); val lp = ProofChain(lightDir, name, enc, "light").also { lightProof = it; session?.lightChain = it }
            CameraRecorder.Target(lightDir, null) { seg, at, d -> process(seg, at, d, lp, false) }
        } else null
        val front = frontChain?.let { fc ->
            CameraRecorder.Target(File(dir, SEG_FRONT_DIR).apply { mkdirs() }, File(dir, WHOLE_FRONT_PART)) { seg, at, d -> process(seg, at, d, fc, false) }
        }
        runCatching {
            rec.start(withAudio = hasMic, front = settings.useFrontCamera, main = main, light = light,
                frontTarget = front, wantDual = settings.dualCamera)
        }.onFailure {
            RecorderState.error.value = "Démarrage impossible : ${it.message}"
            stopRecording() // libère micro, encodeurs et caméras déjà ouverts (rec.stop() est sans effet s'il a déjà tout libéré)
            return
        }
        RecorderState.dual.value = rec.isDual
        if (rec.isDual) watchHeat(rec)
        RecorderState.lightActive.value = rec.hasLight
        previewSurface?.let { rec.setPreview(it) }
        RecorderState.codec.value = rec.codecName + if (rec.isDual) " · 2 caméras" else ""
        RecorderState.startedAt.value = System.currentTimeMillis()
        RecorderState.recording.value = true
        uploader.start()
    }

    private fun stopRecording() {
        val rec = recorder
        recorder = null
        RecorderState.recording.value = false
        RecorderState.decoy.value = false
        RecorderState.currentSession.value = null
        val sess = session
        finalizingCount.incrementAndGet()
        RecorderState.finalizingSession.value = sess?.name
        val manifests = listOfNotNull(proof?.manifestFile, sess?.frontChain?.manifestFile, lightProof?.manifestFile)
        proof = null; lightProof = null; session = null
        RecorderState.dual.value = false
        stopHeatWatch()
        scope.launch {
            val parts = rec?.stop().orEmpty()
            // Attendre que les derniers segments soient hachés et chiffrés.
            sess?.exec?.let { it.shutdown(); it.awaitTermination(30, TimeUnit.SECONDS) }
            if (sess != null) {
                val (frontParts, mainParts) = parts.partition { it.name.startsWith(WHOLE_FRONT_PART.removeSuffix(".part")) }
                publishComplete(sess.dir, sess.name, mainParts.sortedBy { partIndex(it) }, sess.chain)
                sess.frontChain?.let { publishComplete(sess.dir, sess.name + "-avant", frontParts.sortedBy { partIndex(it) }, it) }
            }
            // Marquer la fin AVANT l'horodatage, qui couvre ainsi le manifeste définitif.
            runCatching { sess?.chain?.finish(); sess?.frontChain?.finish(); sess?.lightChain?.finish() }
            // Horodatage certifié du manifeste final (Q24). Sans réseau : la vidéo reste valable, sans ce sceau.
            for (m in manifests.filter { it.exists() }) {
                runCatching { TimeStamp.stampFile(settings.tsaUrl, m) }
                    .onFailure { RecorderState.uploadError.value = "Horodatage certifié impossible (${it.message})" }
            }
            sess?.wakeLock?.let { if (it.isHeld) it.release() } // processeur éveillé jusqu'à la fin du hachage et du chiffrement
            if (RecorderState.finalizingSession.value == sess?.name) RecorderState.finalizingSession.value = null
            finalizingCount.decrementAndGet()
            uploader.poke()
            startUploadOnly()
        }
    }

    /**
     * Fichier unique de la prise entière : empreinte ajoutée au manifeste (donc couverte par l'horodatage),
     * puis chiffrement éventuel, puis publication sous un nom en .mp4 que la file d'envoi reconnaît.
     */
    private fun publishComplete(dir: File, base: String, parts: List<File>, chain: ProofChain) {
        if (parts.isEmpty()) return
        runCatching {
            fun duration(f: File) = runCatching {
                android.media.MediaMetadataRetriever().use { r ->
                    r.setDataSource(f.path)
                    r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
                }
            }.getOrDefault(0L)
            val durations = parts.map { duration(it) }
            // Ne publier que si chaque partie est lisible et si l'ensemble couvre toute la prise (sinon les morceaux font foi).
            val expected = chain.totalDurationMs()
            if (durations.any { it <= 0 } || durations.sum() < expected - (settings.segmentSeconds * 1000L + 2000) * parts.size) {
                parts.forEach { it.delete() }; RecorderState.error.value = "Fichier complet incomplet : non publié, les morceaux font foi"; return
            }
            val recipients = settings.ageRecipients.mapNotNull { runCatching { Age.parseRecipient(it) }.getOrNull() }
            if (recipients.isNotEmpty() && dir.usableSpace < parts.sumOf { it.length() } + 200L * 1024 * 1024) {
                parts.forEach { it.delete() }; RecorderState.error.value = "Espace insuffisant pour chiffrer le fichier complet : les morceaux font foi"; return
            }
            parts.forEachIndexed { i, part ->
                val fileName = if (parts.size == 1) "$base.mp4" else "$base-partie${i + 1}.mp4"
                chain.addComplete(fileName, ProofChain.sha256(part), part.length(), durations[i])
                if (recipients.isNotEmpty()) {
                    val tmp = File(dir, "$fileName.age.part")
                    Age.encryptFile(part, tmp, recipients)
                    if (tmp.renameTo(File(dir, "$fileName.age"))) part.delete()
                } else part.renameTo(File(dir, fileName))
            }
        }.onFailure { RecorderState.error.value = "Fichier complet : ${it.message} (les morceaux restent disponibles)" }
    }

    private fun partIndex(f: File) = Regex("-(\\d+)\\.part$").find(f.name)?.groupValues?.get(1)?.toInt() ?: 1

    // --- Chauffe (Q17C) : en double caméra, la caméra avant est coupée en premier ---
    private var heatListener: PowerManager.OnThermalStatusChangedListener? = null
    private fun watchHeat(rec: CameraRecorder) {
        val pm = getSystemService(PowerManager::class.java)
        val l = PowerManager.OnThermalStatusChangedListener { status ->
            if (status >= PowerManager.THERMAL_STATUS_SEVERE && rec.isDual) {
                rec.dropFront("Téléphone trop chaud : caméra avant coupée, la caméra arrière continue")
                RecorderState.dual.value = false
            }
        }
        heatListener = l
        pm.addThermalStatusListener(mainExecutor, l)
    }
    private fun stopHeatWatch() {
        heatListener?.let { getSystemService(PowerManager::class.java).removeThermalStatusListener(it) }
        heatListener = null
    }

    fun switchCamera() { recorder?.switchCamera() }

    /** Chiffre un segment vers les clés publiques, puis efface la version en clair (Q23). */
    private fun sealFile(seg: File, recipients: List<ByteArray>) {
        val part = File(seg.path + ".age.part")
        Age.encryptFile(seg, part, recipients)
        if (part.renameTo(File(seg.path + ".age"))) seg.delete()
    }

    /** Après un plantage : ne jamais envoyer en clair un segment qui aurait dû être chiffré. */
    private fun recoverPlaintext() {
        // Fichier complet d'une prise interrompue par un plantage : inutilisable, les morceaux font foi.
        sessionsRoot(this).walkTopDown().filter { it.name.startsWith(".video-complete") && it.name.endsWith(".part") && it.lastModified() < createdAt }.forEach { it.delete() }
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
        uploader.stop()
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
        const val SEG_FRONT_DIR = "morceaux-avant"
        const val WHOLE_FRONT_PART = ".video-complete-avant.part"
        @Volatile var instance: RecorderService? = null
        @Volatile var previewSurface: Surface? = null

        fun sessionsRoot(c: Context) = File(c.filesDir, "sessions").apply { mkdirs() }

        fun send(c: Context, action: String?) =
            ContextCompat.startForegroundService(c, Intent(c, RecorderService::class.java).setAction(action))
    }
}
