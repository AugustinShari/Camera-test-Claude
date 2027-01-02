package org.temoin.essai.diagnostic

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.temoin.contrat.Journal
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Le fichier de diagnostic (cahier des charges, section 6). Écrit au fur et à mesure : il reste lisible si
 * l'application plante ou si le téléphone s'éteint. Un fichier par ouverture de l'application et un par prise.
 */
class Diagnostics(private val dir: File, private val now: () -> LocalDateTime = LocalDateTime::now) : Journal {
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "diagnostic").apply { isDaemon = true } }
    private var file: File? = null
    private var began = now()
    private var syncedNs = 0L

    /** Présent : la personne a coupé le diagnostic. */
    private val cut = File(dir, "coupe")
    private val kept: MutableStateFlow<Boolean>

    /** Faux : plus rien n'est écrit. Seule la version définitive se coupe (cahier des charges, section 6). */
    val on: StateFlow<Boolean> get() = kept.asStateFlow()

    init {
        dir.mkdirs()
        kept = MutableStateFlow(!cut.exists())
    }

    /** Couper efface aussi ce qui est déjà écrit. Rallumé, rien ne s'écrit avant le prochain [begin]. */
    fun keep(on: Boolean) {
        kept.value = on
        writer.execute {
            file = null
            if (on) cut.delete() else {
                files().forEach { it.delete() }
                try {
                    cut.createNewFile()
                } catch (_: IOException) {
                    // mémoire pleine : coupé jusqu'à la prochaine ouverture, où l'écran Réglages le dira rallumé
                }
            }
        }
    }

    /** Commence un nouveau fichier. [name] : nom de la prise, ou null à l'ouverture de l'application. */
    fun begin(name: String?, header: List<String>) {
        val at = now()
        writer.execute {
            if (!kept.value) return@execute
            began = at
            file = File(dir, fileName(name ?: FILE.format(at)))
            write("Témoin, fichier de diagnostic du ${DAY.format(at)}\n" +
                "Heure | depuis le début | sujet | ce qui s'est passé\n")
            header.forEach { write(line(at, "téléphone", it, null)) }
            files().drop(KEPT).forEach { it.delete() }
        }
    }

    override fun note(topic: String, text: String, error: Throwable?) {
        val at = now()
        writer.execute { write(line(at, topic, text, error)) }
    }

    /** Ajoute au dernier fichier de l'ouverture précédente la raison de son arrêt. À appeler avant [begin]. */
    fun noteEnd(text: String) {
        writer.execute {
            files().firstOrNull()?.let { last ->
                try {
                    last.appendText("--- Lu à l'ouverture suivante --- ${Scrubber.clean(text)}\n")
                } catch (_: IOException) {
                    // mémoire pleine : le fichier précédent reste comme il est, et rien d'autre ne peut l'écrire
                }
            }
        }
    }

    /** Attend que tout soit écrit, une seconde au plus : utilisé quand l'application est en train de tomber. */
    fun flush() {
        try {
            writer.submit { syncedNs = 0L; write("") }.get(1, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            // le disque ne répond pas : ne pas retenir davantage l'application
        }
    }

    /** Du plus récent au plus ancien. */
    fun files(): List<File> =
        dir.listFiles { f -> f.name.startsWith(PREFIX) }.orEmpty().sortedByDescending { it.lastModified() }

    fun of(take: String): File? = File(dir, fileName(take)).takeIf { it.exists() }

    /** Les dernières utilisations en un seul fichier : après une panne, c'est l'avant-dernière qui l'explique. */
    fun bundle(into: File): File {
        flush()
        into.mkdirs()
        val out = File(into, "$PREFIX${FILE.format(now())}.txt")
        out.writeText(files().take(BUNDLED).joinToString("\n==========\n\n") { it.readText() })
        return out
    }

    private fun fileName(name: String) = "$PREFIX$name.txt"

    private fun line(at: LocalDateTime, topic: String, text: String, error: Throwable?): String {
        val since = Duration.between(began, at).toMillis()
        val head = "%s | %+.3f s | %s | ".format(Locale.ROOT, TIME.format(at), since / 1000.0, topic)
        val trace = error?.let { Scrubber.clean(it.stackTraceToString()).trimEnd().prependIndent("    ") + "\n" }
        return head + Scrubber.clean(text) + "\n" + trace.orEmpty()
    }

    /** Sur le fil d'écriture. Disque forcé une fois par seconde au plus : c'est ce que l'on perd téléphone éteint. */
    private fun write(text: String) {
        val f = file ?: return
        try {
            FileOutputStream(f, true).use { out ->
                out.write(text.toByteArray())
                val ns = System.nanoTime()
                if (syncedNs == 0L || ns - syncedNs > 1_000_000_000L) {
                    out.fd.sync()
                    syncedNs = ns
                }
            }
        } catch (_: IOException) {
            // mémoire pleine : la prise compte plus que son récit, et il n'y a nulle part où le noter
        }
    }

    private companion object {
        const val PREFIX = "diagnostic_"
        const val KEPT = 20
        const val BUNDLED = 10
        val FILE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.ROOT)
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT)
    }
}
