package org.temoin.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.util.Size
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.temoin.contrat.Journal
import org.temoin.media.Origin
import org.temoin.media.Piece
import org.temoin.media.SegmentMuxer
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * La copie légère, tirée de la vraie vidéo avec le vrai Android, sans caméra. Piège du S25 Ultra (27/12/2026) : une
 * troisième image demandée à la caméra, et rien n'est filmé.
 */
@RunWith(AndroidJUnit4::class)
class LightCopyDeviceTest {
    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "legere")
    private val notes = ConcurrentLinkedQueue<String>()
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) { notes += "$topic : $text ${error ?: ""}" }
    }
    private val size = Size(1280, 720)
    private val real = ConcurrentLinkedQueue<Piece>()
    private val small = ConcurrentLinkedQueue<Piece>()
    private val origin = Origin()
    private val clock = CameraClock(journal)
    private val frames = FrameCount()
    private var dead = 0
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
        c.drawRect(n % 40 * 8f, h - 20, n % 40 * 8f + 40, h + 20, Paint().apply { color = Color.BLACK })
        surface.unlockCanvasAndPost(c)
        Thread.sleep(33)
    }

    private fun picture(piece: Piece): Bitmap = MediaMetadataRetriever().use {
        it.setDataSource(piece.file.path)
        checkNotNull(it.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST))
    }

    private fun near(expected: Int, seen: Int) = listOf<(Int) -> Int>(Color::red, Color::green, Color::blue)
        .all { kotlin.math.abs(it(expected) - it(seen)) < 60 }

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
        val (a, b) = real.sumOf { it.durationUs } to small.sumOf { it.durationUs }
        assertTrue("même durée : $a et $b", kotlin.math.abs(a - b) < 300_000)
        assertEquals("même départ", real.first().startUs / 100_000, small.first().startUs / 100_000)
        for (p in small) picture(p).let {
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
        assertTrue("va jusqu'au bout : $end sur $realEnd", kotlin.math.abs(end - realEnd) < 500_000)
    }

    /** Abandonnée en pleine prise : la vraie vidéo n'attend pas et ne perd rien. */
    @Test fun realVideoGoesOnWithoutIt() {
        val muxer = muxer("vraie", real)
        val light = LightCopy(size, muxer("petite", small), journal, { ended++ }, { dead++ })
        var source: LightCopy? = light
        val encoder = VideoEncoder(size, muxer, clock, frames, journal, {}, {}, also = { source?.source })
        draw(encoder.surface, 60)
        source = null
        light.abandon()
        draw(encoder.surface, 60)
        encoder.finish(3_000)
        muxer.finish()
        assertEquals("un abandon voulu n'est pas une panne : $notes", 0, dead)
        assertEquals("fin annoncée une fois", 1, ended)
        assertTrue("la vraie vidéo est entière : $frames", frames.longestGapUs < 1_000_000 && frames.images >= 110)
    }
}
