package org.temoin.essai.stop

import android.hardware.biometrics.BiometricPrompt

/**
 * Cette erreur d'Android veut-elle dire que le lecteur d'empreinte ne peut pas servir ? Un simple refus, un doigt mal
 * posé ou une question fermée n'ouvrent jamais le passage par le code du téléphone.
 */
fun fingerUnusable(error: Int) = error in listOf(
    BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE,
    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT,
    BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS,
    BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT,
)
