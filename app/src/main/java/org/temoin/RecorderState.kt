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
    /** Prise arrêtée mais encore en finalisation (derniers morceaux, fichier complet, horodatage). */
    val finalizingSession = MutableStateFlow<String?>(null)
    val encrypted = MutableStateFlow(false)
    /** Code de contrainte saisi : l'écran fait croire à l'arrêt, l'enregistrement et l'envoi continuent. */
    val decoy = MutableStateFlow(false)
}
