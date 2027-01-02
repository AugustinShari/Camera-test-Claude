package org.temoin.essai

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.temoin.essai.diagnostic.Diagnostics
import org.temoin.essai.diagnostic.PhoneFacts
import org.temoin.essai.first.FirstRun
import org.temoin.essai.quick.Buzz
import org.temoin.essai.quick.QuickButtons
import org.temoin.essai.send.MissingNotice
import org.temoin.essai.send.Sending
import org.temoin.essai.stop.StopCode
import org.temoin.essai.take.Library
import org.temoin.essai.take.TakeController
import java.io.File

/** Assemble les pièces, une seule fois. */
class TemoinApp : Application() {
    lateinit var diagnostics: Diagnostics
        private set
    lateinit var sending: Sending
        private set
    lateinit var takes: TakeController
        private set
    lateinit var quick: QuickButtons
        private set
    lateinit var buzz: Buzz
        private set
    lateinit var stopCode: StopCode
        private set
    lateinit var first: FirstRun
        private set

    /** Fenêtres de Témoin à l'écran. L'une s'ouvre avant que l'autre ne se ferme : on les compte. */
    private val windows = HashSet<Any>()

    /** Une fenêtre arrive à l'écran, ou en part. */
    fun watched(window: Any, on: Boolean) {
        val before = windows.isNotEmpty()
        if (on) windows += window else windows -= window
        val now = windows.isNotEmpty()
        if (now == before) return
        takes.visible(now)
        sending.visible(now)
    }

    override fun onCreate() {
        super.onCreate()
        diagnostics = Diagnostics(File(filesDir, "diagnostics"))
        val facts = PhoneFacts(this)
        recordCrashes()
        facts.lastEnds().forEach(diagnostics::noteEnd)
        diagnostics.begin(null, facts.header())
        val prises = File(filesDir, "prises")
        sending = Sending(this, prises, diagnostics) { MissingNotice.show(this, it) }.apply { start() }
        val app = "Témoin ${BuildConfig.VERSION_NAME}"
        val library = Library(prises, app, diagnostics, sending::computer, facts::fellSince)
        buzz = Buzz(this, diagnostics)
        stopCode = StopCode(this, diagnostics)
        takes = TakeController(this, diagnostics, facts, library, sending, buzz)
        quick = QuickButtons(this, diagnostics)
        val scope = MainScope() // aussi longtemps que Témoin vit
        val used = sending.linked || !prises.list().isNullOrEmpty()
        first = FirstRun(this, takes, diagnostics, scope, used)
        scope.launch(Dispatchers.Main.immediate) { buzz.follow(takes.state, sending.state) }
    }

    /** Coupé, il est aussi effacé ; rallumé, il repart de zéro. */
    fun keepDiagnostic(on: Boolean) {
        diagnostics.keep(on)
        if (on) diagnostics.begin(null, PhoneFacts(this).header())
    }

    /** Un plantage est écrit en entier avant que l'application ne tombe. */
    private fun recordCrashes() {
        val usual = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            diagnostics.note("PLANTAGE", "fil ${thread.name}", error)
            diagnostics.flush()
            usual?.uncaughtException(thread, error)
        }
    }
}
