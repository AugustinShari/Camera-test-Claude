package org.temoin

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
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
    /** Nombre de prises en cours de finalisation (fichier complet, horodatage) : le service ne doit pas s'arrêter. */
    private val finalizingCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val finalizing get() = finalizingCount.get() > 0
    /** Tout ce qui appartient à UNE prise : une nouvelle prise lancée pendant la finalisation de la précédente ne le partage pas. */
    private class Session(val dir: File, val name: String, val chain: ProofChain, val frontChain: ProofChain?, var lightChain: ProofChain?,
                          val exec: java.util.concurrent.ExecutorService, val awake: Job)
    private var session: Session? = null
    /** Fil d'entretien ; chaque prise a son propre fil (Session.exec), hors des fils vidéo qui ne doivent jamais attendre. */
    private val upkeep = Executors.newSingleThreadExecutor()
    /** Dernier démarrage demandé : Android refuse d'arrêter le service si un autre est arrivé entre-temps. */
    private var lastStart = 0
    private var idle: Job? = null
    /** Message valable toute la prise (micro refusé, place limitée) : il revient quand un incident passager est réparé. */
    private var standing: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = Settings(this)
        uploader = Uploader(this, sessionsRoot(this), settings, scope)
        maintain()
        // Faux arrêt : le volet des notifications doit dire la même chose qu'après un vrai arrêt.
        scope.launch { RecorderState.decoy.collect { d -> if (recorder != null) getSystemService(NotificationManager::class.java).notify(NOTIF_ID, if (d) notification(SENDING, false) else notification(RECORDING, true)) } }
    }

    /** Entretiens demandés et pas encore finis : le service attend, sinon l'horodatage arriverait après son départ et ne serait jamais envoyé. */
    private val upkeepCount = java.util.concurrent.atomic.AtomicInteger(0)
    private fun maintain() {
        upkeepCount.incrementAndGet()
        upkeep.execute {
            runCatching {
                Upkeep.run(sessionsRoot(this), settings, uploader.destinations())?.let { RecorderState.error.value = it }
                uploader.poke()
                if (Upkeep.stampMissing(sessionsRoot(this), settings.tsaUrl) > 0) uploader.poke()
            }.onFailure { android.util.Log.w("Temoin", "entretien", it) }
            if (upkeepCount.decrementAndGet() == 0) mainExecutor.execute { if (recorder == null && instance === this && idle?.isActive != true) startUploadOnly() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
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
        // Caméra et micro seulement : le type « envoi » (dataSync) est limité à 6 h par Android 15, qui fermerait l'app en pleine prise.
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (hasMic) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        ServiceCompat.startForeground(this, NOTIF_ID, notification(RECORDING, true), types)
        UploadJob.schedule(this) // si l'app est tuée ou le téléphone redémarré, l'envoi reprendra sans l'utilisateur

        // Fin de nom tirée au sort : quelqu'un d'autre, relié au même ordinateur, ne peut pas deviner le dossier d'une prise en cours et y déposer de faux morceaux avant les vrais.
        val rng = java.security.SecureRandom()
        val name = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date()) + "_" + (1..8).map { NAME_END[rng.nextInt(NAME_END.length)] }.joinToString("")
        val dir = File(sessionsRoot(this), name).apply { mkdirs() }
        val segDir = File(dir, SEG_DIR).apply { mkdirs() }
        val lightDir = File(dir, LIGHT_DIR)
        val enc = settings.encrypt
        val chain = ProofChain(dir, name, enc, "full", tracks = listOfNotNull("avant".takeIf { settings.dualCamera }, "light".takeIf { settings.lightFirst }))
        val frontChain = if (settings.dualCamera) ProofChain(dir, name, enc, "avant", "manifest-avant.json") else null
        val exec = Executors.newSingleThreadExecutor()
        session = Session(dir, name, chain, frontChain, null, exec, keepAwake())
        RecorderState.currentSession.value = name
        val free = dir.usableSpace / (1024 * 1024)
        standing = listOfNotNull(if (!hasMic) "Micro non autorisé : vidéo sans son (Réglages Android › Applications › Témoin › Autorisations)" else null,
            if (free < 1024) "Téléphone presque plein ($free Mo libres) : ce qui est envoyé laissera la place à la suite, mais libérez de l'espace dès que possible." else null)
            .joinToString("\n").ifEmpty { null }
        RecorderState.error.value = standing
        RecorderState.segments.value = 0; RecorderState.reset()
        RecorderState.encrypted.value = enc && Upkeep.recipients(settings).isNotEmpty()

        fun process(seg: File, startUs: Long, durUs: Long, pc: ProofChain, countIt: Boolean) = exec.execute {
            runCatching {
                pc.add(seg, startUs, durUs) // empreinte de la vidéo en clair, avant chiffrement
                Upkeep.recipients(settings).let { if (it.isNotEmpty()) Upkeep.seal(seg, it) } // relu à chaque morceau : une clé ajoutée en cours de prise compte tout de suite
                if (countIt) RecorderState.segments.value += 1
                uploader.poke()
            }.onFailure { RecorderState.error.value = "Traitement d'un segment : ${it.message}" }
        }
        val rec = CameraRecorder(this, settings.segmentSeconds, onError = { RecorderState.error.value = it ?: standing })
        recorder = rec
        val main = CameraRecorder.Target(segDir, File(dir, WHOLE_PART)) { seg, at, d -> process(seg, at, d, chain, true) }
        val light = if (settings.lightFirst) {
            lightDir.mkdirs(); val lp = ProofChain(lightDir, name, enc, "light").also { session?.lightChain = it }
            // Version légère arrêtée en route : la pleine qualité n'attend plus le Wi-Fi à partir de là, sinon plus rien ne partirait en 4G.
            CameraRecorder.Target(lightDir, null, onEnded = { runCatching { lightEnded(lightDir) }; RecorderState.lightActive.value = false; uploader.poke() }) { seg, at, d -> process(seg, at, d, lp, false) }
        } else null
        val front = frontChain?.let { fc ->
            CameraRecorder.Target(File(dir, SEG_FRONT_DIR).apply { mkdirs() }, File(dir, WHOLE_FRONT_PART)) { seg, at, d -> process(seg, at, d, fc, false) }
        }
        runCatching {
            rec.start(withAudio = hasMic, front = settings.useFrontCamera, main = main, light = light,
                frontTarget = front, wantDual = settings.dualCamera)
        }.onFailure {
            RecorderState.error.value = "Démarrage impossible : ${it.message}"
            // Téléphone verrouillé, l'app vient de quitter l'écran : sans cette alerte, on croirait filmer.
            runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_FAILED, NotificationCompat.Builder(this, TemoinApp.CHANNEL).setSmallIcon(R.drawable.ic_rec).setContentTitle("Témoin ne filme PAS")
                .setContentText("L'enregistrement n'a pas pu démarrer : ${it.message}").setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()) }
            RecorderState.failedStarts.value++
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
        getSystemService(NotificationManager::class.java).cancel(NOTIF_FAILED)
        uploader.start()
    }

    private fun stopRecording() {
        val rec = recorder
        recorder = null
        val sess = session
        finalizingCount.incrementAndGet()
        sess?.let { s -> RecorderState.finalizing.update { it + s.name } }
        RecorderState.recording.value = false
        RecorderState.decoy.value = false; RecorderState.reset(); runCatching { File(cacheDir, SessionSummary.PLAY_DIR).deleteRecursively() }
        RecorderState.currentSession.value = null // après « en finalisation » : la prise n'est à aucun moment laissée sans protection
        session = null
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
                // Marquer la fin AVANT l'horodatage, qui couvre ainsi le manifeste définitif.
                runCatching { sess.chain.finish(); sess.frontChain?.finish(); sess.lightChain?.finish() }
                // Rien n'a été filmé (caméra refusée au départ) : ne pas laisser dans l'historique une prise vide, qui passerait pour une vraie.
                if (sess.dir.walkTopDown().none { it.isFile && ".mp4" in it.name }) sess.dir.deleteRecursively()
                sess.awake.cancel() // processeur éveillé jusqu'à la fin du hachage et du chiffrement
                RecorderState.finalizing.update { it - sess.name }
            }
            finalizingCount.decrementAndGet()
            uploader.poke()
            // Horodatage certifié du manifeste final (Q24), et chiffrement de ce qui serait resté en clair. Sans réseau : redemandé plus tard.
            maintain()
            mainExecutor.execute { startUploadOnly() }
        }
    }

    /** Garde le processeur éveillé, par tranches de 40 min renouvelées : aucune limite de durée, et rien ne reste bloqué si l'app est tuée. */
    private fun keepAwake(): Job {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "temoin:rec").apply { setReferenceCounted(false); acquire(40 * 60_000L) }
        return scope.launch { try { while (true) { delay(30 * 60_000L); lock.acquire(40 * 60_000L) } } finally { if (lock.isHeld) lock.release() } }
    }

    /** La version légère couvre la prise jusqu'à l'avant-dernier morceau (le dernier est peut-être incomplet). */
    private fun lightEnded(lightDir: File) {
        val last = lightDir.list().orEmpty().mapNotNull { Regex("^seg_(\\d+)\\.mp4").find(it)?.groupValues?.get(1)?.toInt() }.maxOrNull() ?: 0
        File(lightDir, UploadPlan.LIGHT_ENDED).writeText("${last - 1}")
    }

    /**
     * Fichier unique de la prise entière : empreinte ajoutée au manifeste (donc couverte par l'horodatage),
     * puis chiffrement éventuel, puis publication sous un nom en .mp4 que la file d'envoi reconnaît.
     */
    private fun publishComplete(dir: File, base: String, parts: List<File>, chain: ProofChain) {
        if (parts.isEmpty()) return
        runCatching {
            val durations = parts.map { Upkeep.duration(it) }
            // Ne publier que si chaque partie est lisible et si l'ensemble couvre toute la prise (sinon les morceaux font foi).
            val expected = chain.totalDurationMs()
            if (durations.any { it <= 0 } || durations.sum() < expected - (settings.segmentSeconds * 1000L + 2000) * parts.size) {
                parts.forEach { it.delete() }; RecorderState.error.value = "Fichier complet incomplet : non publié, les morceaux font foi"; return
            }
            val recipients = Upkeep.recipients(settings)
            if (recipients.isNotEmpty() && dir.usableSpace < parts.sumOf { it.length() } + 200L * 1024 * 1024) {
                parts.forEach { it.delete() }; RecorderState.error.value = "Espace insuffisant pour chiffrer le fichier complet : les morceaux font foi"; return
            }
            // Tout préparer avant de publier quoi que ce soit : une partie publiée sans les autres passerait pour la prise entière.
            val ready = parts.mapIndexed { i, part ->
                val fileName = if (parts.size == 1) "$base.mp4" else "$base-partie${i + 1}.mp4"
                val hash = ProofChain.sha256(part); val bytes = part.length()
                val f = if (recipients.isEmpty()) part else File(dir, "$fileName.age.part").also { Age.encryptFile(part, it, recipients); part.delete() }
                Ready(f, fileName, hash, bytes, durations[i])
            }
            ready.forEach { chain.addComplete(it.name, it.hash, it.bytes, it.ms) }
            // La partie 1 en dernier : sa présence prouve que les autres y sont (UploadPlan.covered), même si l'app est coupée ici.
            ready.asReversed().forEach { if (!it.file.renameTo(File(dir, it.name + if (recipients.isEmpty()) "" else ".age"))) throw java.io.IOException("publication impossible") }
        }.onFailure { e ->
            parts.forEach { it.delete() }; dir.listFiles { f -> f.name.startsWith("$base.mp4.age.part") || f.name.startsWith("$base-partie") && f.name.endsWith(".age.part") }.orEmpty().forEach { it.delete() }
            RecorderState.error.value = "Fichier complet : ${e.message} (les morceaux restent disponibles)"
        }
    }
    private class Ready(val file: File, val name: String, val hash: ByteArray, val bytes: Long, val ms: Long)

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

    /** Après la prise (ou au lancement de l'app) : finit d'envoyer ce qui reste, puis s'arrête. */
    private fun startUploadOnly() {
        if (recorder != null) return
        UploadJob.schedule(this) // prend le relais si Android arrête ce service avant la fin
        // Peut être refusé (6 h d'envoi déjà utilisées aujourd'hui, Android 15+) : la tâche ci-dessus continue alors sans lui.
        val allowed = runCatching { ServiceCompat.startForeground(this, NOTIF_ID, notification(SENDING, false), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) }.isSuccess
        if (!allowed) { if (!finalizing) stopSelf(); return }
        uploader.start()
        if (idle?.isActive == true) return
        idle = scope.launch {
            uploader.drain()
            mainExecutor.execute { leave() }
        }
    }

    /** Plus rien à envoyer : s'arrêter, sauf si une prise vient d'être demandée (décidé sur le fil principal, comme les démarrages). */
    private fun leave() {
        if (recorder != null || finalizing || upkeepCount.get() > 0 || instance !== this) return
        // Autorité d'horodatage injoignable en fin de prise : la tâche de fond reste programmée et la redemandera.
        val wanted = runCatching { Upkeep.stampsWanted(sessionsRoot(this), settings.tsaUrl) }.getOrDefault(false)
        if (stopSelfResult(lastStart) && !wanted) UploadJob.cancel(this)
    }

    // Android 15+ : l'envoi seul (dataSync) est limité à 6 h par 24 h ; on s'arrête proprement et UploadJob prend le relais.
    override fun onTimeout(startId: Int, fgsType: Int) {
        if (recorder == null) stopSelf()
    }

    /** Nouvelle destination, clé ou réglage modifié : relancer les files d'envoi, et préparer ce qui attendait. */
    fun settingsChanged() {
        RecorderState.error.value = if (recorder != null) standing else null
        maintain(); uploader.start(); uploader.poke()
        if (recorder == null) startUploadOnly()
    }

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
        private const val NOTIF_FAILED = 2
        const val SEG_DIR = "morceaux"
        /** Lettres et chiffres de la fin du nom des prises, sans ceux qui se confondent. */
        const val NAME_END = "abcdefghjkmnpqrstuvwxyz23456789"
        const val LIGHT_DIR = "version-legere"
        const val WHOLE_PART = ".video-complete.part"
        const val SEG_FRONT_DIR = "morceaux-avant"
        const val WHOLE_FRONT_PART = ".video-complete-avant.part"
        @Volatile var instance: RecorderService? = null
        @Volatile var previewSurface: Surface? = null

        fun sessionsRoot(c: Context) = File(c.filesDir, "sessions").apply { mkdirs() }

        private const val RECORDING = "Enregistrement en cours"
        private const val SENDING = "Envoi des vidéos en cours"

        /** Réglages modifiés à l'écran : prévenir le service, ou le lancer s'il s'était arrêté (sinon les vidéos déjà filmées attendraient pour rien). */
        fun settingsChanged(c: Context) { instance?.settingsChanged() ?: send(c, null) }

        fun send(c: Context, action: String?) =
            ContextCompat.startForegroundService(c, Intent(c, RecorderService::class.java).setAction(action))
    }
}
