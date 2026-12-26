package org.temoin.contrat

import java.security.SecureRandom
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Noms des prises et de leurs fichiers, identiques sur le téléphone et sur l'ordinateur.
 * Toujours en chiffres 0-9 : un téléphone réglé en arabe écrirait sinon des noms que l'ordinateur refuse.
 */
object Names {
    const val PIECES_DIR = "morceaux"

    /** Copie légère de la prise : sa liste et ses morceaux, côte à côte. */
    const val LIGHT_DIR = "version-legere"

    /** Lettres et chiffres de la fin du nom, sans ceux qui se confondent. */
    private const val ENDING = "abcdefghjkmnpqrstuvwxyz23456789"
    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.ROOT)
    private val TAKE = Regex("^(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})_[$ENDING]{8}$")

    /** Fin tirée au sort : personne ne peut deviner le dossier d'une prise en cours pour y déposer de faux morceaux. */
    fun take(at: LocalDateTime, random: SecureRandom = SecureRandom()): String =
        DATE.format(at) + "_" + (1..8).map { ENDING[random.nextInt(ENDING.length)] }.joinToString("")

    /** Date de la prise, ou null si ce nom n'est pas celui d'une prise. */
    fun dateOf(take: String): LocalDateTime? = TAKE.find(take)?.let { m ->
        try {
            LocalDateTime.parse(m.groupValues[1], DATE)
        } catch (_: java.time.format.DateTimeParseException) {
            null // un 32 du mois : ce n'est pas une prise
        }
    }

    fun piece(number: Int): String = "seg_%06d.mp4".format(Locale.ROOT, number)
    fun isPiece(name: String): Boolean = Regex("^seg_\\d{6}\\.mp4$").matches(name)
    fun video(take: String): String = "$take.mp4"
}
