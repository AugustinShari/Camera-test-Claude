package org.temoin.essai.stop

import android.hardware.biometrics.BiometricPrompt

/**
 * Cette erreur d'Android veut-elle dire que le lecteur d'empreinte ne peut pas servir ? La personne doit alors savoir
 * que seul son code d'arrêt marche, au lieu de croire à un doigt mal posé.
 */
fun fingerUnusable(error: Int) = error in listOf(
    BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE,
    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT,
    BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS,
    BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT,
)
