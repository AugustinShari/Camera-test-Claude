package org.temoin.essai.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import org.temoin.PairingCode

/** Ce qu'un carré vu par la caméra veut dire pour Témoin. */
sealed interface Seen {
    data class Code(val code: PairingCode) : Seen

    /** Un autre code QR, ou celui de Témoin abîmé ou d'une version inconnue. */
    data object Wrong : Seen
}

/** Cherche un code QR dans une image de la caméra. Aucune image n'est gardée ni envoyée. */
class QrReader {
    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true),
        )
    }

    /** [gris] : l'image en niveaux de gris, [stride] octets par ligne. Null si aucun carré n'y est lisible. */
    fun read(gris: ByteArray, stride: Int, width: Int, height: Int): Seen? {
        val rows = minOf(height, gris.size / stride)
        val source = PlanarYUVLuminanceSource(gris, stride, rows, 0, 0, minOf(width, stride), rows, false)
        return try {
            meaning(reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text)
        } catch (_: ReaderException) {
            null // rien dans cette image : la suivante arrive tout de suite, et le noter remplirait le diagnostic
        } finally {
            reader.reset()
        }
    }

    companion object {
        fun meaning(text: String): Seen = try {
            PairingCode.parse(text)?.let(Seen::Code) ?: Seen.Wrong
        } catch (_: IllegalArgumentException) { // l'écran le dit
            Seen.Wrong
        }
    }
}
