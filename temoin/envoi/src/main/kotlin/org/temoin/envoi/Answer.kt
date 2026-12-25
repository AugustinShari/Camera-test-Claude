package org.temoin.envoi

/** Ce que l'ordinateur a répondu. [Kept] est la seule preuve d'arrivée ; tout le reste veut dire « à renvoyer ». */
sealed interface Answer {
    data object Kept : Answer

    /** Disque de l'ordinateur plein. */
    data object Full : Answer
    data object WrongPassword : Answer

    /** Un autre appareil répond à cette adresse. Il n'a rien reçu, pas même le mot de passe. */
    data object Stranger : Answer

    /** Ce fichier-là n'est pas accepté ; les autres peuvent l'être. */
    data class Refused(val code: Int) : Answer

    /** L'ordinateur a un souci passager. */
    data class Busy(val code: Int) : Answer

    /** Personne ne répond. [why] : genre d'erreur, pour le diagnostic seulement. */
    data class Silent(val why: String) : Answer

    /** Rien d'utile à cette adresse : essayer les autres. */
    val elsewhere get() = this is Silent || this is Stranger
}
