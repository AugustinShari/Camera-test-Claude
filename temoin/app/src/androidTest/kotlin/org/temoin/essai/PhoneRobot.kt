package org.temoin.essai

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.util.regex.Pattern

/** Les gestes d'une personne sur le téléphone virtuel. [name] : nom donné aux images des écrans. */
class PhoneRobot(val name: String) {
    private val tools = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(tools)
    val app get() = tools.targetContext.applicationContext as TemoinApp
    val guard: KeyguardManager = tools.targetContext.getSystemService(KeyguardManager::class.java)

    /**
     * Le bouton de Témoin, pas l'icône « Filmer » de l'écran d'accueil : encore affiché à l'ouverture, il a reçu le
     * toucher à sa place, trois fois sur dix (29/12/2026).
     */
    val filmButton: BySelector = By.pkg(tools.targetContext.packageName).desc("Filmer")

    fun need(what: BySelector, ms: Long = 15_000): UiObject2 {
        val limit = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < limit) {
            // L'outil d'essai garde une copie périmée de l'écran : redonner ses réglages la vide.
            tools.uiAutomation.serviceInfo = tools.uiAutomation.serviceInfo
            device.findObject(what)?.let { return it }
            Thread.sleep(200)
        }
        photo("absent")
        tell("absent")
        error("introuvable à l'écran : $what")
    }

    /** Touche. L'écran s'est redessiné entre-temps : retrouver l'élément, puis le toucher. */
    fun tap(what: BySelector, ms: Long? = null, scroll: Boolean = false) {
        repeat(5) {
            try {
                val found = if (scroll) reach(what) else need(what)
                // Où, et quelle fenêtre l'attendait : un toucher perdu ne laisse aucune trace dans Témoin.
                val front = tools.uiAutomation.windows.filter { it.isFocused }.map { it.root?.packageName }
                ask("TOUCHE $what en ${found.visibleCenter}, devant : $front")
                return if (ms == null) found.click() else found.click(ms)
            } catch (e: StaleObjectException) { ask("élément périmé : $what") }
        }
        error("toujours périmé : $what")
    }

    fun sees(what: BySelector): Boolean {
        tools.uiAutomation.serviceInfo = tools.uiAutomation.serviceInfo
        return device.hasObject(what)
    }

    /** Comme [need], en faisant défiler l'écran : téléphone couché, tout n'y tient pas. */
    fun reach(what: BySelector): UiObject2 {
        // Descendre, puis remonter : la ligne a pu passer pendant que l'écran changeait (vu le 29/12/2026).
        for ((from, to) in List(6) { 7 to 3 } + List(8) { 3 to 7 }) {
            repeat(3) {
                tools.uiAutomation.serviceInfo = tools.uiAutomation.serviceInfo
                device.findObject(what)?.let { return it }
                Thread.sleep(200)
            }
            val (x, h) = device.displayWidth / 2 to device.displayHeight
            device.swipe(x, h * from / 10, x, h * to / 10, 20)
            Thread.sleep(500)
        }
        return need(what, 1_000)
    }

    /** Les questions d'Android ne se laissent pas photographier : ce que l'écran donne à lire, au journal. */
    fun tell(step: String) = read().chunked(12).forEach { ask("LU $step $it") }

    private fun read() = device.findObjects(By.pkg(Pattern.compile(".*"))).mapNotNull {
        try {
            val text = it.text ?: it.contentDescription
            if (text == null && !it.isFocused) null else "${it.className.substringAfterLast('.')}=$text"
        } catch (e: StaleObjectException) { null } // l'écran vient de changer
    }

    fun photo(step: String) { device.executeShellCommand("screencap -p /data/local/tmp/essai/$name-$step.png") }

    /** Demande un geste au banc d'essai (outils/banc), qui surveille ce journal. */
    fun ask(gesture: String) { Log.i("TemoinEssai", gesture) }

    /** Verrouille par le code 1234, que le banc a posé, puis rallume l'écran. */
    fun lock() {
        device.sleep()
        Thread.sleep(1_500)
        device.wakeUp()
        Thread.sleep(1_000)
        assertTrue("téléphone verrouillé", guard.isKeyguardLocked)
    }

    fun unlock() {
        device.wakeUp()
        device.executeShellCommand("cmd statusbar collapse")
        device.executeShellCommand("wm dismiss-keyguard")
        Thread.sleep(1_500)
        if (guard.isKeyguardLocked) type("1234")
        assertFalse("téléphone déverrouillé", guard.isKeyguardLocked)
    }

    /** Au clavier du téléphone, pas à celui de Témoin. */
    fun type(code: String) {
        device.executeShellCommand("input text $code")
        device.executeShellCommand("input keyevent 66")
        Thread.sleep(2_000)
    }

    /** La tuile, volet ouvert. Le banc l'a mise en première page. */
    fun tile(): UiObject2 {
        device.executeShellCommand("cmd statusbar expand-settings")
        val tile = By.pkg("com.android.systemui").descStartsWith("Filmer")
        need(tile)
        Thread.sleep(1_500) // le volet descend encore : touché trop tôt, il ne répond pas
        return need(tile)
    }

    fun wake() {
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
    }

    /** Touche l'icône de Témoin, rien de plus. */
    fun launch() {
        Configurator.getInstance().setWaitForIdleTimeout(0) // le compteur bouge : l'écran n'est jamais immobile
        wake()
        val context = tools.targetContext
        val launch = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    /** Ouvre l'application, autorisations données. Sans le micro, Android le redemande : la réponse est non. */
    fun open(microphone: Boolean = true) {
        val context = tools.targetContext
        listOfNotNull(
            Manifest.permission.CAMERA, if (microphone) Manifest.permission.RECORD_AUDIO else null,
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null,
        ).forEach { tools.uiAutomation.grantRuntimePermission(context.packageName, it) }
        tools.runOnMainSync { app.first.finish() } // les quatre pages ont leur propre essai : StageSevenTest
        launch()
        if (!microphone) {
            val no = need(By.res(Pattern.compile(".*:id/permission_deny.*button")))
            photo("0-question")
            no.click()
            // Encore là en partant, la question reçoit le toucher suivant à la place de Témoin (vu le 01/01/2027).
            val asker = By.pkg(Pattern.compile(".*permissioncontroller"))
            assertTrue("la question est partie", device.wait(Until.gone(asker), 10_000))
        }
        need(filmButton)
    }
}
