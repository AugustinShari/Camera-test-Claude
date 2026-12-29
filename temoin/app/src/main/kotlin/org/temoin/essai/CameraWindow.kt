package org.temoin.essai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.temoin.capture.CameraInfo
import org.temoin.essai.stop.StopAsk
import org.temoin.essai.take.DeviceTilt
import org.temoin.essai.take.TakeState

/** Une fenêtre où l'on filme : la principale, ou celle qui passe par-dessus l'écran verrouillé. */
abstract class CameraWindow : ComponentActivity() {
    val app get() = application as TemoinApp
    protected lateinit var tilt: DeviceTilt
        private set
    private var held = false
    val stopping = StopAsk(this)
    var cameraAllowed by mutableStateOf(false)
        protected set

    /** Le micro n'est pas autorisé : la vidéo serait muette. */
    var mute by mutableStateOf(false)
        protected set

    /**
     * Ce qui a ouvert la fenêtre, remplacé par une demande vide. Seuls l'action et l'origine comptent : ce qu'une autre
     * application y joint n'est jamais lu, ni par Témoin, ni par Android. Piégé, il ferait tomber une prise en cours.
     */
    protected fun demand(): Intent = intent.also { intent = Intent() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        alone()
        tilt = DeviceTilt(this)
        lifecycleScope.launch { app.takes.state.collect(::holdScreen) }
    }

    /**
     * Rien d'une autre application par-dessus Témoin : un faux écran percé d'un trou ferait toucher le bouton rouge, ou
     * verrait taper un code (S5). Avant Android 12, seul un toucher qui traverse ce faux écran peut être refusé, et la
     * personne doit savoir pourquoi : un simple filtre de couleur fait le même effet.
     */
    private fun alone() { if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true) }

    /** Une autre application couvre l'écran, et Android 11 ne sait pas l'effacer. */
    var covered by mutableStateOf(false)
        private set

    class Said(val text: String)

    /**
     * Dit un instant, en haut. Pas par un message d'Android : il se poserait sur le bouton rouge, et Android 11 le
     * compte comme une autre fenêtre ; le toucher serait refusé (vu le 28/12/2026).
     */
    var said by mutableStateOf<Said?>(null)
        private set
    fun say(text: String) { said = Said(text) }
    fun heard() { said = null }

    /** Déjà touchée depuis qu'elle est à l'écran. Un toucher perdu avant d'arriver ici ne laissait aucune trace. */
    private var touched = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (!touched) app.diagnostics.note("écran", "premier toucher")
            touched = true
            // Une autre fenêtre est devant, percée elle aussi. Android l'empêche lui-même depuis sa version 13.
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                app.diagnostics.note("écran", "toucher refusé : une autre fenêtre est devant")
                return true
            }
            covered = Build.VERSION.SDK_INT < 31 && event.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED != 0
            if (covered) app.diagnostics.note("écran", "toucher refusé : une autre application couvre l'écran")
        }
        return if (covered) true else super.dispatchTouchEvent(event)
    }

    /** Pendant une prise, l'écran garde le sens du départ, comme la vidéo. */
    private fun holdScreen(state: TakeState) {
        if (state.filming == held) return
        held = state.filming
        // Le sens est nommé : « verrouillé » suivrait l'écran de verrouillage, toujours droit (vu en vrai, 24/12/2026).
        requestedOrientation = if (!held) ActivityInfo.SCREEN_ORIENTATION_SENSOR else when (turns()) {
            Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            Surface.ROTATION_180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    override fun onStart() {
        super.onStart()
        cameraAllowed = allowed()
        mute = !microphoneAllowed()
        tilt.start()
        touched = false
        app.watched(this, true)
        app.diagnostics.note("écran", "visible, sens ${turns()}")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val size = "${newConfig.screenWidthDp}x${newConfig.screenHeightDp}"
        app.diagnostics.note("écran", "sens ${turns()}, $size, téléphone tenu à ${tilt.degrees(turns())}°")
    }

    override fun onStop() {
        tilt.stop()
        stopping.close() // à l'allumage suivant, l'image et la phrase d'état d'abord
        heard()
        app.watched(this, false)
        app.diagnostics.note("écran", "quitté ou éteint")
        super.onStop()
    }

    protected fun allowed() =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    protected fun turns(): Int = display?.rotation ?: 0

    open fun film(camera: CameraInfo) = app.takes.ask(camera, tilt.degrees(turns()))
}

fun Context.microphoneAllowed() =
    checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
