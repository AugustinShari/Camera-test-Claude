package org.temoin.essai

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.temoin.PairingCode
import org.temoin.contrat.Journal
import org.temoin.essai.send.ComputerStore
import org.temoin.essai.ui.QrReader
import org.temoin.essai.ui.Seen
import java.io.File

/** Du carré affiché par l'ordinateur à l'ordinateur relié, sans caméra. */
class LinkingTest {
    @get:Rule val tmp = TemporaryFolder()
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) = Unit
    }
    private val code = PairingCode(
        "temoin", "abcd2345efgh", List(32) { "%02X".format(it) }.joinToString(":"),
        listOf("https://pc.tail1.ts.net:8443", "https://192.168.1.20:8443"),
    )

    /** Image de la caméra : le carré au milieu d'un fond gris, avec des octets de remplissage en bout de ligne. */
    private fun picture(text: String, stride: Int = 1344, width: Int = 1280, height: Int = 720): ByteArray {
        val qr = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 500, 500)
        return ByteArray(stride * height) { i ->
            val x = i % stride - 390
            val y = i / stride - 110
            (if (x !in 0..499 || y !in 0..499) 0x90 else if (qr[x, y]) 0x20 else 0xE0).toByte()
        }
    }

    private fun see(text: String) = QrReader().read(picture(text), 1344, 1280, 720)

    @Test fun theSquareShownByTheComputerIsRead() = assertEquals(Seen.Code(code), see(code.encode()))
    @Test fun anotherSquareIsRefused() = assertEquals(Seen.Wrong, see("https://exemple.fr/menu"))
    @Test fun aDamagedCodeIsRefused() =
        assertEquals(Seen.Wrong, QrReader.meaning(code.encode().replace("&f=0", "&f=z")))
    @Test fun anEmptyPictureMeansNothing() = assertNull(QrReader().read(ByteArray(1344 * 720), 1344, 1280, 720))

    @Test fun theComputerIsRememberedThenForgotten() {
        val file = File(tmp.root, "ordinateur.txt")
        val store = ComputerStore(file, journal)
        assertNull(store.read())
        store.save(code)
        assertEquals(code, ComputerStore(file, journal).read())
        file.writeText(code.encode().take(40))
        assertNull("abîmé : à relier à nouveau", store.read())
        store.clear()
        assertNull(store.read())
    }
}
