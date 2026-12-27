package org.temoin.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.temoin.contrat.Journal
import org.temoin.media.Origin
import org.temoin.media.Piece
import org.temoin.media.SegmentMuxer
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * La copie légère, tirée de la vraie vidéo avec le vrai Android, sans caméra. Piège du S25 Ultra (27/12/2026) : une
 * troisième image demandée à la caméra, et rien n'est filmé.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LightCopyDeviceTest {
    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "legere")
    private val notes = ConcurrentLinkedQueue<String>()
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) {
            notes += "$topic : $text ${error ?: ""}"
            Log.i("TemoinPiece", "$topic : $text", error)
        }
    }
    private val size = Size(1920, 1080)
    private val real = ConcurrentLinkedQueue<Piece>()
    private val small = ConcurrentLinkedQueue<Piece>()
    private val origin = Origin()
    private val clock = CameraClock(journal)
    private val frames = FrameCount()
    @Volatile private var dead = 0
    private var ended = 0

    @Before fun clean() {
        folder.deleteRecursively()
        listOf("vraie", "petite").forEach { File(folder, it).mkdirs() }
    }

    private fun muxer(name: String, into: ConcurrentLinkedQueue<Piece>) =
        SegmentMuxer(File(folder, name), 2_000_000, 0, false, journal, {}, origin) { into += it }

    private fun encoder(muxer: SegmentMuxer, light: LightCopy?) =
        VideoEncoder(size, muxer, clock, frames, journal, {}, {}, also = { light?.source })

    /** Une scène dont chaque coin a sa couleur : retournée ou en miroir, elle se reconnaît. */
    private fun draw(surface: Surface, count: Int) = repeat(count) { n ->
        val c: Canvas = surface.lockHardwareCanvas()
        c.drawColor(Color.WHITE)
        val (w, h) = size.width / 2f to size.height / 2f
        c.drawRect(0f, 0f, w, h, Paint().apply { color = Color.RED })
        c.drawRect(w, h, 2 * w, 2 * h, Paint().apply { color = Color.BLUE })
        c.drawRect(n * SPEED, h - 30, n * SPEED + 60, h + 30, Paint().apply { color = Color.BLACK })
        surface.unlockCanvasAndPost(c)
        Thread.sleep(33)
    }

    private fun picture(piece: Piece, us: Long): Bitmap = MediaMetadataRetriever().use {
        it.setDataSource(piece.file.path)
        checkNotNull(it.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST))
    }

    /** Où en est le carré noir qui traverse l'image, en points de la vraie vidéo. */
    private fun square(b: Bitmap): Int {
        val dark = (0 until b.width).filter { x ->
            val p = b.getPixel(x, b.height / 2)
            Color.red(p) + Color.green(p) + Color.blue(p) < 120
        }
        assertTrue("le carré noir se voit", dark.isNotEmpty())
        return dark.first() * size.width / b.width
    }

    private fun total(pieces: Collection<Piece>) = pieces.sumOf { it.durationUs }

    private fun near(expected: Int, seen: Int) = listOf<(Int) -> Int>(Color::red, Color::green, Color::blue)
        .all { abs(it(expected) - it(seen)) < 60 }

    @Test fun smallImageComesFromTheRealVideo() {
        val muxer = muxer("vraie", real)
        val light = LightCopy(size, muxer("petite", small), journal, { ended++ }, { dead++ })
        val encoder = encoder(muxer, light)
        draw(encoder.surface, 150)
        encoder.finish(3_000)
        muxer.finish()
        light.finish(3_000)
        light.close()
        assertEquals("aucune panne : $notes", 0, dead)
        assertEquals("fin annoncée une fois", 1, ended)
        val images = Regex("^(\\d+) images").find("$light")!!.groupValues[1].toInt()
        assertTrue("presque toutes les images : $light pour $frames", images >= frames.images * 0.9)
        assertTrue("des morceaux de deux secondes : ${small.size} pour ${real.size}", small.size >= 2)
        val (a, b) = total(real) to total(small)
        assertTrue("même durée : $a et $b", abs(a - b) < 300_000)
        assertEquals("même départ", real.first().startUs / 100_000, small.first().startUs / 100_000)
        for (p in small) {
            val us = minOf(500_000, p.durationUs / 2)
            val it = picture(p, us)
            val at = p.startUs + us
            val same = real.first { r -> at in r.startUs..r.startUs + r.durationUs }
            val (seen, expected) = square(it) to square(picture(same, at - same.startUs))
            assertTrue("à la même heure, la même scène : $seen et $expected", abs(seen - expected) <= 3 * SPEED)
            assertEquals("petite image", "640x360", "${it.width}x${it.height}")
            val corners = listOf(it.getPixel(80, 60), it.getPixel(560, 60), it.getPixel(80, 300), it.getPixel(560, 300))
            val wanted = listOf(Color.RED, Color.WHITE, Color.WHITE, Color.BLUE)
            assertTrue("bon sens, bonnes couleurs : ${corners.map(Integer::toHexString)}",
                wanted.zip(corners).all { (w, s) -> near(w, s) })
        }
    }

    /** L'encodeur de la vraie vidéo est perdu en route : la copie légère continue avec le suivant. */
    @Test fun smallImageSurvivesANewEncoder() {
        val muxer = muxer("vraie", real)
        val light = LightCopy(size, muxer("petite", small), journal, {}, { dead++ })
        val first = encoder(muxer, light)
        draw(first.surface, 80)
        first.surface.release() // sinon l'outil de dessin de l'essai garde un encodeur fermé, et plante
        first.abandon()
        muxer.encoderLost()
        val second = encoder(muxer, light)
        draw(second.surface, 90)
        second.finish(3_000)
        muxer.finish()
        light.finish(3_000)
        light.close()
        assertEquals("aucune panne : $notes", 0, dead)
        val end = small.maxOf { it.startUs + it.durationUs }
        val realEnd = real.maxOf { it.startUs + it.durationUs }
        assertTrue("va jusqu'au bout : $end sur $realEnd", abs(end - realEnd) < 500_000)
        val (a, b) = total(real) to total(small)
        // La petite peut durer plus : elle continue pendant que l'encodeur de la vraie est remplacé.
        assertTrue("sans rien perdre du début : $a et $b", b > a - 800_000)
    }

    /** Abandonnée en pleine prise : la vraie vidéo n'attend pas et ne perd rien. */
    @Test fun realVideoGoesOnWithoutIt() {
        val muxer = muxer("vraie", real)
        val light = LightCopy(size, muxer("petite", small), journal, { ended++ }, { dead++ })
        var source: LightCopy? = light
        val encoder = VideoEncoder(size, muxer, clock, frames, journal, {}, {}, also = { source?.source })
        draw(encoder.surface, 60)
        source = null
        val gone = thread { light.abandon() } // comme dans une prise
        draw(encoder.surface, 60)
        gone.join()
        encoder.finish(3_000)
        muxer.finish()
        assertEquals("un abandon voulu n'est pas une panne : $notes", 0, dead)
        assertEquals("fin annoncée une fois", 1, ended)
        assertTrue("la vraie vidéo est entière : $frames", frames.longestGapUs < 1_000_000 && frames.images >= 110)
    }

    /** Cinq secondes de vraie vidéo déjà encodée, à rejouer d'un coup. */
    private fun film(): Pair<MediaFormat, List<Pair<ByteArray, MediaCodec.BufferInfo>>> {
        val kept = ArrayList<Pair<ByteArray, MediaCodec.BufferInfo>>()
        val formats = ArrayList<MediaFormat>()
        val keep = object : Encoded {
            override fun onFormat(format: MediaFormat) { formats += format }
            override fun onImage(image: ByteBuffer, info: MediaCodec.BufferInfo) {
                val data = ByteArray(info.size).also { image.duplicate().apply { position(info.offset) }.get(it) }
                kept += data to MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
            }
        }
        val muxer = muxer("vraie", real)
        val encoder = VideoEncoder(size, muxer, clock, frames, journal, {}, {}, also = { keep })
        draw(encoder.surface, 150)
        encoder.finish(3_000)
        muxer.finish()
        return formats.first() to kept
    }

    private fun play(light: LightCopy, images: List<Pair<ByteArray, MediaCodec.BufferInfo>>, shiftUs: Long = 0) {
        for ((data, info) in images) {
            val again = MediaCodec.BufferInfo()
            again.set(0, data.size, info.presentationTimeUs + shiftUs, info.flags)
            light.source.onImage(ByteBuffer.wrap(data), again)
        }
    }

    /** Arrêtée avec beaucoup de retard, plusieurs fois de suite : fermée en plein travail, elle fermait Témoin. */
    @Test fun stoppedInTheMiddleOfItsWork() {
        val (format, images) = film()
        val busy = AtomicBoolean(true) // un téléphone saturé, où tout dure plus que prévu
        repeat(16) { thread(isDaemon = true) { while (busy.get()) Math.sin(1.0) } }
        repeat(6) { n ->
            val light = LightCopy(size, muxer("petite", small), journal, { ended++ }, { dead++ })
            light.source.onFormat(format)
            play(light, images.take(140))
            Thread.sleep(300L + 60 * n)
            if (n % 2 == 0) light.finish(100) else light.abandon()
            if (n % 2 == 0) light.close()
        }
        Thread.sleep(3_000) // un plantage arrive un peu après
        busy.set(false)
        assertEquals("un arrêt voulu n'est pas une panne : $notes", 0, dead)
        assertEquals("fins annoncées", 6, ended)
    }

    /** Expérience du 27/12/2026 : fermer l'encodeur pendant que l'on dessine encore dessus. */
    @Test fun zExperimentClosedUnderneath() {
        val (format, images) = film()
        repeat(6) { n ->
            val small = VideoEncoder(Size(640, 360), muxer("petite", small), null, FrameCount(), journal, {}, {}, light = true)
            val image = SmallImage(Size(640, 360), small.surface, journal) { dead++ }
            image.onFormat(format)
            for ((data, info) in images.take(140)) image.onImage(ByteBuffer.wrap(data), info)
            Thread.sleep(300L + 60 * n)
            small.abandon()
            Thread.sleep(1_000)
        }
    }

    /** Dix secondes de vidéo d'un coup : la copie s'arrête seule, sans jamais faire attendre qui les lui donne. */
    @Test fun tooMuchAtOnceNeverHoldsTheRealVideo() {
        val (format, images) = film()
        val light = LightCopy(size, muxer("petite", small), journal, { ended++ }, { dead++ })
        light.source.onFormat(format)
        val before = System.nanoTime()
        repeat(2) { round -> play(light, images, round * 10_000_000L) }
        val tookMs = (System.nanoTime() - before) / 1_000_000
        light.abandon()
        assertTrue("n'attend jamais : $tookMs ms pour ${images.size * 2} images", tookMs < 1_000)
        assertEquals("arrêtée une fois, d'elle-même : $notes", 1, dead)
        assertEquals("fin annoncée une fois", 1, ended)
    }

    private companion object {
        /** Points parcourus par le carré noir à chaque image. */
        const val SPEED = 8f
    }
}
