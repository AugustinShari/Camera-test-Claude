package org.temoin.essai.send

import org.temoin.PairingCode
import org.temoin.contrat.Journal
import java.io.File
import java.io.FileOutputStream

/** L'ordinateur relié : son code QR, dans l'espace privé de l'application et hors de toute sauvegarde. */
class ComputerStore(private val file: File, private val journal: Journal) {
    fun read(): PairingCode? = if (!file.exists()) null else try {
        PairingCode.parse(file.readText())
    } catch (e: IllegalArgumentException) { // abîmé : la personne devra le relier à nouveau, et l'écran le dira
        journal.note("ordinateur", "code gardé illisible (${e.javaClass.simpleName})")
        null
    }

    /** Écrit à côté puis remplacé d'un coup : téléphone éteint à cet instant, l'ancien reste. */
    fun save(code: PairingCode) {
        val part = File(file.path + ".part")
        FileOutputStream(part).use {
            it.write(code.encode().toByteArray())
            it.fd.sync()
        }
        if (!part.renameTo(file)) journal.note("ordinateur", "code non gardé")
    }

    fun clear() {
        if (!file.delete()) journal.note("ordinateur", "code non effacé")
    }
}
