package org.temoin.capture

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Joue une autre application du téléphone, qui voudrait faire filmer Témoin à l'insu de la personne (S5). */
@RunWith(AndroidJUnit4::class)
class AnotherAppTest {
    private val context = InstrumentationRegistry.getInstrumentation().context
    private val temoin = InstrumentationRegistry.getArguments().getString("temoin") ?: "org.temoin.essai"
    private fun ask(name: String) = Intent().setComponent(ComponentName(temoin, name))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    @Test fun theQuickWindowIsClosed() {
        val refused = assertThrows(RuntimeException::class.java) {
            context.startActivity(ask("org.temoin.essai.quick.QuickActivity").setAction("org.temoin.essai.FILMER"))
        }
        // Android 17 répond qu'elle n'existe pas, les autres que c'est interdit.
        assertTrue("$refused", refused is SecurityException || refused is ActivityNotFoundException)
    }

    /** Un faux écran magenta, percé d'un trou, par-dessus tout. Le banc a donné l'autorisation. */
    @Test fun aFakeScreenOverTemoinIsErased() {
        assumeTrue("Android 11 ne sait pas l'effacer", Build.VERSION.SDK_INT >= 31)
        val tools = InstrumentationRegistry.getInstrumentation()
        val fake = View(context).apply { setBackgroundColor(Color.MAGENTA) }
        val place = WindowManager.LayoutParams(
            600, 600, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.OPAQUE,
        )
        val windows = context.getSystemService(WindowManager::class.java)
        tools.runOnMainSync { windows.addView(fake, place) }
        try {
            Thread.sleep(2_000)
            assertEquals("il couvre l'accueil", Color.MAGENTA, middle())
            context.startActivity(ask("org.temoin.essai.MainActivity"))
            Thread.sleep(5_000)
            assertNotEquals("il ne couvre plus Témoin", Color.MAGENTA, middle())
        } finally {
            tools.runOnMainSync { windows.removeView(fake) }
        }
    }

    private fun middle() = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        .copy(Bitmap.Config.ARGB_8888, false).let { it.getPixel(it.width / 2, it.height / 2) }

    @Test fun theIconOnlyOpensTemoin() {
        context.startActivity(ask("org.temoin.essai.Filmer").setAction("org.temoin.essai.FILMER"))
        Thread.sleep(3_000)
        val system = Uri.parse("android-app://android")
        context.startActivity(ask("org.temoin.essai.Filmer").putExtra(Intent.EXTRA_REFERRER, system))
        Thread.sleep(3_000)
    }
}
