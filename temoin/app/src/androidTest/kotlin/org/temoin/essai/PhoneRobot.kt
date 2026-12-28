package org.temoin.essai

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import java.util.regex.Pattern

/** Les gestes d'une personne sur le téléphone virtuel. [name] : nom donné aux images des écrans. */
class PhoneRobot(val name: String) {
    private val tools = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(tools)
    val app get() = tools.targetContext.applicationContext as TemoinApp

    fun need(what: BySelector, ms: Long = 15_000): UiObject2 {
        val limit = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < limit) {
            // L'outil d'essai garde une copie périmée de l'écran : redonner ses réglages la vide.
            tools.uiAutomation.serviceInfo = tools.uiAutomation.serviceInfo
            device.findObject(what)?.let { return it }
            Thread.sleep(200)
        }
        photo("absent")
        error("introuvable à l'écran : $what")
    }

    fun sees(what: BySelector): Boolean {
        tools.uiAutomation.serviceInfo = tools.uiAutomation.serviceInfo
        return device.hasObject(what)
    }

    /** Comme [need], en faisant défiler l'écran : téléphone couché, tout n'y tient pas. */
    fun reach(what: BySelector): UiObject2 {
        repeat(6) {
            tools.uiAutomation.serviceInfo = tools.uiAutomation.serviceInfo
            device.findObject(what)?.let { return it }
            val (x, h) = device.displayWidth / 2 to device.displayHeight
            device.swipe(x, h * 7 / 10, x, h * 3 / 10, 20)
            Thread.sleep(500)
        }
        return need(what, 1_000)
    }

    fun photo(step: String) { device.executeShellCommand("screencap -p /data/local/tmp/essai/$name-$step.png") }

    /** Demande un geste au banc d'essai (outils/banc), qui surveille ce journal. */
    fun ask(gesture: String) { Log.i("TemoinEssai", gesture) }

    fun wake() {
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
    }

    /** Ouvre l'application, autorisations données. Sans le micro, Android le redemande : la réponse est non. */
    fun open(microphone: Boolean = true) {
        Configurator.getInstance().setWaitForIdleTimeout(0) // le compteur bouge : l'écran n'est jamais immobile
        val context = tools.targetContext
        listOfNotNull(
            Manifest.permission.CAMERA, if (microphone) Manifest.permission.RECORD_AUDIO else null,
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null,
        ).forEach { tools.uiAutomation.grantRuntimePermission(context.packageName, it) }
        wake()
        val launch = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        if (!microphone) {
            val no = need(By.res(Pattern.compile(".*:id/permission_deny.*button")))
            photo("0-question")
            no.click()
        }
        need(By.desc("Filmer"))
    }
}
