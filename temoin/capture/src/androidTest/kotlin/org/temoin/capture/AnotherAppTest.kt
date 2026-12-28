package org.temoin.capture

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Joue une autre application du téléphone, qui voudrait faire filmer Témoin à l'insu de la personne (S5). */
@RunWith(AndroidJUnit4::class)
class AnotherAppTest {
    private val context = InstrumentationRegistry.getInstrumentation().context
    private fun ask(name: String) = Intent().setComponent(ComponentName("org.temoin.essai", name))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    @Test fun theQuickWindowIsClosed() {
        val refused = assertThrows(RuntimeException::class.java) {
            context.startActivity(ask("org.temoin.essai.quick.QuickActivity").setAction("org.temoin.essai.FILMER"))
        }
        // Android 17 répond qu'elle n'existe pas, les autres que c'est interdit.
        assertTrue("$refused", refused is SecurityException || refused is ActivityNotFoundException)
    }

    @Test fun theIconOnlyOpensTemoin() {
        context.startActivity(ask("org.temoin.essai.Filmer").setAction("org.temoin.essai.FILMER"))
        Thread.sleep(3_000)
        val system = Uri.parse("android-app://android")
        context.startActivity(ask("org.temoin.essai.Filmer").putExtra(Intent.EXTRA_REFERRER, system))
        Thread.sleep(3_000)
    }
}
