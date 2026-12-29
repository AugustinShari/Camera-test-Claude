package org.temoin.essai.stop

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.temoin.contrat.Journal
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Ce que vaut un code tapé. [WAIT] : trop de mauvais codes, celui-ci n'a même pas été regardé. */
enum class Answer { GOOD, WRONG, WAIT }

/**
 * Le code d'arrêt (F12, S6, décision D23), de 4 à 8 chiffres. Témoin n'en garde qu'une trace brouillée : beaucoup
 * prennent le même code partout.
 *
 * Cinq essais libres, puis une attente qui double, de 30 s à 5 min : sans elle, un code à quatre chiffres se trouve en
 * essayant tout. Le compte est gardé Témoin fermé. L'heure est celle du démarrage du téléphone, car sa date se change à
 * la main ; après un redémarrage, l'attente repart de là. La vidéo continue pendant l'attente : bloquer le clavier ne
 * profite pas à celui qui essaie, et l'empreinte arrête toujours.
 */
class StopCode(
    private val context: Context, private val journal: Journal,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val saved = context.getSharedPreferences("code-d-arret", Context.MODE_PRIVATE)
    private val flow = MutableStateFlow(saved.contains(TRACE))
    val exists: StateFlow<Boolean> = flow.asStateFlow()

    /** Faux si le téléphone n'a pas pu l'écrire : l'ancien, s'il y en a un, vaut toujours. */
    @Synchronized fun create(code: String): Boolean {
        require(code.length in LENGTH && code.all { it in '0'..'9' })
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val done = write { putString(SALT, hex(salt)).putString(TRACE, hex(trace(code, salt))).remove(FAILURES) }
        journal.note("code d'arrêt", if (done) "créé" else "pas écrit : téléphone plein ?")
        flow.value = saved.contains(TRACE)
        return done
    }

    /** Faux si le téléphone n'a pas pu l'écrire : le code protège toujours l'arrêt. */
    @Synchronized fun remove(): Boolean {
        val done = write { clear() }
        journal.note("code d'arrêt", if (done) "retiré" else "pas retiré : téléphone plein ?")
        flow.value = saved.contains(TRACE)
        return done
    }

    /** Android change la mémoire avant le disque : si l'écriture rate, remettre en mémoire ce qui y était. */
    private fun write(change: SharedPreferences.Editor.() -> SharedPreferences.Editor): Boolean {
        val before = HashMap(saved.all)
        if (saved.edit().change().commit()) return true
        val back = saved.edit().clear()
        for ((name, value) in before) when (value) {
            is String -> back.putString(name, value)
            is Int -> back.putInt(name, value)
            is Long -> back.putLong(name, value)
        }
        back.commit()
        return false
    }

    /** Secondes à attendre avant le prochain essai. Zéro : essai permis. Lu par l'écran : n'attend jamais [attempt]. */
    fun waitSeconds(): Int {
        val last = saved.getLong(LAST, 0)
        // Plus loin que maintenant : elle date d'avant un redémarrage qu'Android n'a pas compté.
        val since = if (saved.getInt(BOOT, -1) == boot() && last <= now()) last else 0
        return ((since + pause(saved.getInt(FAILURES, 0)) - now() + 999) / 1000).coerceAtLeast(0).toInt()
    }

    /** Long exprès, une fraction de seconde : pas sur le fil de l'écran. */
    @Synchronized fun attempt(code: String): Answer {
        if (waitSeconds() > 0) return Answer.WAIT
        val n = saved.getInt(FAILURES, 0) + 1
        // Compté avant d'être regardé : fermer Témoin aussitôt ne rend pas l'essai gratuit.
        saved.edit().putInt(FAILURES, n).putLong(LAST, now()).putInt(BOOT, boot()).commit()
        val right = saved.getString(TRACE, null)
        val good = right != null && MessageDigest.isEqual(
            right.toByteArray(), hex(trace(code, bytes(saved.getString(SALT, null).orEmpty()))).toByteArray(),
        )
        if (good) saved.edit().remove(FAILURES).commit()
        journal.note("code d'arrêt", if (good) "bon code" else "mauvais code n° $n, attente ${waitSeconds()} s")
        return if (good) Answer.GOOD else Answer.WRONG
    }

    /** La personne vient de prouver que c'est elle : ses essais ratés sont oubliés. */
    @Synchronized fun forgive() { saved.edit().remove(FAILURES).apply() }

    private fun boot() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private fun pause(failures: Int): Long =
        if (failures < FREE) 0 else (30_000L shl (failures - FREE).coerceAtMost(4)).coerceAtMost(300_000)

    private fun trace(code: String, salt: ByteArray): ByteArray {
        if (code.isEmpty() || salt.isEmpty()) return ByteArray(0) // refusé par la bibliothèque, et jamais bon
        val spec = PBEKeySpec(code.toCharArray(), salt, 100_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    companion object {
        val LENGTH = 4..8
        private const val FREE = 5
        private const val TRACE = "trace"
        private const val SALT = "sel"
        private const val FAILURES = "essais"
        private const val LAST = "dernier"
        private const val BOOT = "demarrage"
    }
}
