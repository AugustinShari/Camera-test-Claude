package org.temoin

import java.security.MessageDigest
import java.util.Base64

/**
 * Avis de l'ordinateur au téléphone : « ces vidéos ne sont plus ici » (docs/ECHANGE.md, partie 9). Chaque vidéo y est désignée par une marque
 * tirée de son nom : le téléphone qui l'a filmée la reconnaît, un autre n'en apprend rien.
 */
object Notice {
    private const val PREFIX = "absentes "
    /** Un avis ne peut pas dépasser 4 ko une fois chiffré. */
    const val MOST = 100

    fun mark(take: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest("temoin/$take".toByteArray()).copyOf(16))

    /** Toujours de la même taille, complété par des espaces : Google, qui le transporte chiffré, ne peut pas compter les vidéos. */
    fun encode(marks: List<String>): ByteArray { require(marks.size in 1..MOST); return (PREFIX + marks.joinToString(" ")).padEnd(PREFIX.length + 23 * MOST).toByteArray() }

    /** Marques annoncées ; vide si ce n'est pas un avis de Témoin. */
    fun parse(content: ByteArray): Set<String> = content.decodeToString().let { t ->
        if (!t.startsWith(PREFIX)) emptySet() else t.removePrefix(PREFIX).split(' ').filter { it.length == 22 }.take(MOST).toSet()
    }
}
