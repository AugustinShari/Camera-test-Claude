package org.temoin.essai.quick

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * Dit sans écran si la vidéo est partie : court, la première image est enregistrée ; long, la
 * caméra ne filme pas, ou ne filme plus (téléphone plein).
 */
class Buzz(context: Context) {
    private val vibrator = context.getSystemService(Vibrator::class.java)

    fun started() = play(150)
    fun failed() = play(900)

    /** Comme une alarme : une vibration de confort serait tue par le mode silencieux ou par un réglage. */
    private fun play(ms: Long) {
        val effect = VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION") // sa remplaçante n'existe que depuis Android 13
            vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
    }
}
