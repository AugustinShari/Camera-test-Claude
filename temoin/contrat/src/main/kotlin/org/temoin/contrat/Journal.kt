package org.temoin.contrat

/**
 * Reçoit tout ce qui mérite d'être raconté dans le fichier de diagnostic. Une erreur ignorée y est toujours notée.
 * Jamais d'image, de son, de position, de code, de clé ni d'adresse.
 */
interface Journal {
    fun note(topic: String, text: String, error: Throwable? = null)
}
