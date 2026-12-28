package org.temoin.envoi

/**
 * Fichiers mis de côté un moment après un échec, pour laisser passer les autres. Quand un envoi réussit alors que
 * plusieurs avaient échoué, c'était le réseau et non eux : ils reprennent leur place.
 */
internal class SetAside(private val now: () -> Long) {
    private class Wait(val until: Long, val delay: Long, val stumbled: Boolean)

    private val waits = HashMap<String, Wait>()

    /** L'ordinateur ne veut pas de ce fichier : 1 minute, puis de plus en plus, jusqu'à une heure. */
    fun refused(key: String) = put(key, 60_000, 3_600_000, false)

    /** Le réseau a lâché pendant cet envoi : 15 secondes, puis de plus en plus, jusqu'à 5 minutes. */
    fun stumbled(key: String) = put(key, 15_000, 300_000, true)

    private fun put(key: String, first: Long, most: Long, stumbled: Boolean) {
        val delay = waits[key]?.let { minOf(it.delay * 2, most) } ?: first
        waits[key] = Wait(now() + delay, delay, stumbled)
    }

    fun succeeded(key: String) {
        waits.remove(key)
        if (waits.values.count { it.stumbled } > 1) waits.values.removeIf { it.stumbled }
    }

    fun ready(key: String) = (waits[key]?.until ?: 0) <= now()

    fun any() = waits.isNotEmpty()

    /** Un fichier de cette prise attend-il son tour ? */
    fun busy(take: String) = waits.keys.any { "/$take/" in it }

    /** L'ordinateur n'en veut pas, pour l'instant. */
    fun unwanted(key: String) = waits[key]?.stumbled == false

    /** Peut repartir si rien d'autre n'attend. */
    fun onlyStumbled(key: String) = waits[key]?.stumbled == true
}
