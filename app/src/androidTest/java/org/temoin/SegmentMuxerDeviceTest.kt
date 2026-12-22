package org.temoin

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer

/** Découpage avec le vrai MediaMuxer d'Android : quoi qu'il arrive au son, aucune image ne doit être perdue. */
@RunWith(AndroidJUnit4::class)
class SegmentMuxerDeviceTest {
    private class Frame(val data: ByteArray, val pts: Long, val flags: Int)
    private val frames = 180 // 6 s à 30 images par seconde

    /** Vraies images H.264, une image clé par seconde. */
    private fun encode(): Pair<MediaFormat, List<Frame>> {
        val f = MediaFormat.createVideoFormat("video/avc", 320, 240).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 300_000); setInteger(MediaFormat.KEY_FRAME_RATE, 30); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val c = MediaCodec.createEncoderByType("video/avc"); c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); c.start()
        val out = ArrayList<Frame>(); var format: MediaFormat? = null; val info = MediaCodec.BufferInfo(); var sent = 0
        while (true) {
            if (sent <= frames) c.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { i ->
                val b = c.getInputBuffer(i)!!; val size = 320 * 240 * 3 / 2
                if (sent == frames) c.queueInputBuffer(i, 0, 0, T0 + sent * 33_333L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                else {
                    // Android 11 (encodeur logiciel) ne donne pas d'image clé de lui-même : l'app la demande, l'essai aussi.
                    if (sent > 0 && sent % 30 == 0) c.setParameters(android.os.Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
                    b.clear(); b.put(ByteArray(size) { (it / 320 + sent * 3).toByte() }); c.queueInputBuffer(i, 0, size, T0 + sent * 33_333L, 0) }
                sent++
            }
            val o = c.dequeueOutputBuffer(info, 5_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = c.outputFormat
            if (o >= 0) {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) out += Frame(ByteArray(info.size).also { c.getOutputBuffer(o)!!.apply { position(info.offset) }.get(it) }, info.presentationTimeUs, info.flags)
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        c.stop(); c.release()
        return format!! to out
    }

    private fun count(f: File): Map<String, Int> {
        val x = MediaExtractor(); x.setDataSource(f.path); val n = HashMap<String, Int>()
        for (t in 0 until x.trackCount) x.selectTrack(t)
        while (x.sampleTrackIndex >= 0) { n.merge(x.getTrackFormat(x.sampleTrackIndex).getString(MediaFormat.KEY_MIME)!!.substringBefore('/'), 1, Int::plus); x.advance() }
        x.release(); return n
    }

    /** Filme 6 s avec du son sur [sound] (µs depuis le début), et renvoie les morceaux et le fichier complet. */
    private fun film(name: String, sound: LongRange, soundTrack: Boolean = true, encoderLostAt: Int = -1): Pair<List<Map<String, Int>>, Map<String, Int>?> {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "decoupe-$name").apply { deleteRecursively(); mkdirs() }
        val (vf, images) = encode(); val pieces = ArrayList<File>(); val whole = File(dir, "tout.part")
        val m = SegmentMuxer(dir, 2_000_000, 90, expectAudio = soundTrack, wholeFile = whole) { f, _, _ -> pieces += f }
        m.setVideoFormat(vf)
        if (soundTrack) m.setAudioFormat(MediaFormat.createAudioFormat("audio/mp4a-latm", 48_000, 1).apply { setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0x11, 0x88.toByte()))) })
        val info = MediaCodec.BufferInfo(); var a = 0L; val quiet = byteArrayOf(0x01, 0x18, 0x20, 0x07)
        for ((n, i) in images.withIndex()) {
            if (n == encoderLostAt) { m.encoderLost(); m.setVideoFormat(vf) } // encodeur repris par Android, un autre prend la suite
            info.set(0, i.data.size, i.pts, i.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME); m.writeVideo(ByteBuffer.wrap(i.data), info)
            while (soundTrack && T0 + a < i.pts) { if (a in sound) { info.set(0, quiet.size, T0 + a, MediaCodec.BUFFER_FLAG_KEY_FRAME); m.writeAudio(ByteBuffer.wrap(quiet), info) }; a += 21_333 }
        }
        val done = m.finish(); info.set(0, images[0].data.size, T0 + 60_000_000, MediaCodec.BUFFER_FLAG_KEY_FRAME); m.writeVideo(ByteBuffer.wrap(images[0].data), info)
        assertEquals("rien ne traîne après la fin", emptyList<String>(), dir.list()!!.filter { it.endsWith(".mp4.part") })
        return pieces.map(::count) to done.map(::count).reduceOrNull { a, b -> (a.keys + b.keys).associateWith { (a[it] ?: 0) + (b[it] ?: 0) } }
    }

    private fun check(name: String, r: Pair<List<Map<String, Int>>, Map<String, Int>?>) {
        assertEquals("$name : aucune image perdue dans les morceaux ${r.first}", frames, r.first.sumOf { it["video"] ?: 0 })
        assertEquals("$name : ni dans le fichier complet", frames, r.second?.get("video"))
        assertTrue("$name : morceaux de 2 s environ ${r.first}", r.first.size in 2..4)
    }

    @Test fun soundAllAlong() = film("normal", 0L..Long.MAX_VALUE).let { check("son normal", it); assertTrue(it.first.all { p -> p["audio"]!! > 80 }) }
    @Test fun microphoneTakenMidway() = film("coupe", 0L..2_500_000L).let { check("micro repris en cours de prise", it); assertTrue("silence à la place du son", it.first.all { p -> p["audio"]!! > 20 }) }
    @Test fun microphoneNeverGivesAnything() = check("micro muet", film("muet", LongRange.EMPTY))
    @Test fun noMicrophone() = check("sans micro", film("sans", LongRange.EMPTY, soundTrack = false))

    /** Encodeur perdu en pleine prise : le morceau en cours est fermé et gardé, la suite commence à l'image clé suivante. */
    @Test fun encoderLostMidway() = film("encodeur", 0L..Long.MAX_VALUE, encoderLostAt = 90).let { (pieces, whole) ->
        val n = pieces.sumOf { it["video"] ?: 0 }; assertTrue("au plus une seconde perdue $pieces", n in frames - 31..frames); assertEquals(n, whole?.get("video")); assertTrue("$pieces", pieces.all { it["video"]!! > 0 })
    }

    private companion object { const val T0 = 5_000_000_000L }
}
