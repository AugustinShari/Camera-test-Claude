package org.temoin.desktop

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption

/**
 * Un seul Témoin à la fois sur les mêmes réglages. Fermer la fenêtre ne le quitte pas : rouvert par son raccourci, un second Témoin croyait changer le mot
 * de passe d'un téléphone volé, alors que le premier, qui reçoit vraiment, gardait l'ancien. Le verrou est celui du système : il tombe avec le programme.
 */
internal class OnlyOne(private val config: File) {
    private val call = File(config, "montrer")
    private var lock: FileLock? = null

    /** Vrai si ce Témoin est le seul. Un dossier où aucun verrou n'est possible (réseau) n'empêche pas de recevoir. */
    fun first(): Boolean {
        config.mkdirs()
        val file = try { FileChannel.open(File(config, "ouvert").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE) } catch (e: IOException) { return true }
        lock = try { file.tryLock() } catch (e: OverlappingFileLockException) { null } catch (e: IOException) { return true }
        if (lock == null) file.close() else call.delete()
        return lock != null
    }

    /** Demande au premier Témoin de se montrer. Faux s'il n'a pas répondu : sans fenêtre, ou bloqué. */
    fun callFirst(waitMs: Long = 4_000): Boolean {
        runCatching { call.writeText("") }
        val end = System.nanoTime() + waitMs * 1_000_000
        while (call.exists() && System.nanoTime() < end) Thread.sleep(100)
        return !call.delete()
    }

    /** Un second Témoin vient-il de demander à celui-ci de se montrer ? */
    fun called(): Boolean = call.delete()

    fun release() { runCatching { lock?.channel()?.close() }; lock = null }
}
