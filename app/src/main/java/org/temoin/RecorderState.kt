package org.temoin

import kotlinx.coroutines.flow.MutableStateFlow

/** État partagé entre le service d'enregistrement et l'interface. */
object RecorderState {
    val recording = MutableStateFlow(false)
    val startedAt = MutableStateFlow(0L)
    val segments = MutableStateFlow(0)
    val pending = MutableStateFlow(0)
    val uploaded = MutableStateFlow(0)
    val uploadError = MutableStateFlow<String?>(null)
    val error = MutableStateFlow<String?>(null)
    val codec = MutableStateFlow("")
    val waitingWifi = MutableStateFlow(false)
    val lightActive = MutableStateFlow(false)
    val dual = MutableStateFlow(false)
    /** Nom du dossier de la prise en cours (null hors enregistrement). */
    val currentSession = MutableStateFlow<String?>(null)
    /** Prises arrêtées mais encore en finalisation (derniers morceaux, fichier complet, horodatage). */
    val finalizing = MutableStateFlow<Set<String>>(emptySet())
    /** Prises que personne d'autre ne doit toucher (ni nettoyage, ni chiffrement après coup) : en cours, ou en finalisation. */
    val busy get() = finalizing.value + setOfNotNull(currentSession.value)
    val encrypted = MutableStateFlow(false)
    /** Code de contrainte saisi : l'écran fait croire à l'arrêt, l'enregistrement et l'envoi continuent. */
    val decoy = MutableStateFlow(false)
    /** Démarrages refusés par le téléphone (caméra prise, mémoire pleine) : l'écran ne doit pas rester au-dessus du verrouillage. */
    val failedStarts = MutableStateFlow(0)

    /** Ce que l'écran montre pendant le faux arrêt : des compteurs qui ne font que se vider, comme après un vrai arrêt. */
    data class Shown(val pending: Int, val uploaded: Int, val error: String?)
    private var frozen = Shown(0, 0, null)
    fun beginDecoy() { frozen = Shown(pending.value, uploaded.value, error.value); decoy.value = true }

    /**
     * Compteurs à afficher. Les vrais remonteraient à chaque nouveau morceau et trahiraient la prise. Il reste toujours « 1 en attente » :
     * Android laisse la notification d'envoi affichée tant que la prise continue, les deux doivent dire la même chose.
     */
    fun shown(pending: Int, uploaded: Int, error: String?): Shown {
        if (!decoy.value) return Shown(pending, uploaded, error)
        val left = maxOf(1, minOf(frozen.pending, pending))
        return Shown(left, uploaded = frozen.uploaded + maxOf(0, frozen.pending - left), frozen.error).also { frozen = it }
    }

    /** « Filmer » touché pendant le faux arrêt : simuler un nouveau départ (chrono à zéro), l'enregistrement n'a jamais cessé. */
    fun resumeFromDecoy() { startedAt.value = System.currentTimeMillis(); segments.value = 0; decoy.value = false }
}
