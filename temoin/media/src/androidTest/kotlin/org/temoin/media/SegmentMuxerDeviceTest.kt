package org.temoin.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.temoin.contrat.Journal
import org.temoin.contrat.Names
import java.io.File
import java.nio.ByteBuffer

/** Découpage puis assemblage avec le vrai Android : quoi qu'il arrive au son, aucune image ne doit être perdue. */
@RunWith(AndroidJUnit4::class)
class SegmentMuxerDeviceTest {
    private class Frame(val data: ByteArray, val pts: Long, val flags: Int)
    private class Filmed(
        val pieces: List<Map<String, Int>>, val whole: Map<String, Int>, val rotation: Int, val leftovers: List<String>,
        val lastImageUs: Long,
    )
    private val frames = 180 // 6 s à 30 images par seconde
    private val silent = object : Journal { override fun note(topic: String, text: String, error: Throwable?) = Unit }

    /** Vraies images H.264, une image clé par seconde. */
    private fun encode(): Pair<MediaFormat, List<Frame>> {
        val wanted = MediaFormat.createVideoFormat("video/avc", 320, 240).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 300_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType("video/avc")
        codec.configure(wanted, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val out = ArrayList<Frame>()
        val info = MediaCodec.BufferInfo()
        var format: MediaFormat? = null
        var sent = 0
        while (true) {
            if (sent <= frames) codec.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { feed(codec, it, sent++) }
            val o = codec.dequeueOutputBuffer(info, 5_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
            if (o < 0) continue
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val data = ByteArray(info.size)
                codec.getOutputBuffer(o)!!.apply { position(info.offset) }.get(data)
                out += Frame(data, info.presentationTimeUs, info.flags)
            }
            codec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        codec.stop()
        codec.release()
        return format!! to out
    }

    private fun feed(codec: MediaCodec, i: Int, n: Int) {
        val at = T0 + n * 33_333L
        if (n == frames) return codec.queueInputBuffer(i, 0, 0, at, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        // Android 11 (encodeur logiciel) ne donne pas d'image clé de lui-même : l'app la demande, l'essai aussi.
        if (n > 0 && n % 30 == 0) {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
        val size = 320 * 240 * 3 / 2
        codec.getInputBuffer(i)!!.apply { clear() }.put(ByteArray(size) { (it / 320 + n * 3).toByte() })
        codec.queueInputBuffer(i, 0, size, at, 0)
    }

    private fun count(f: File): Map<String, Int> {
        val x = MediaExtractor()
        x.setDataSource(f.path)
        val n = HashMap<String, Int>()
        for (t in 0 until x.trackCount) x.selectTrack(t)
        while (x.sampleTrackIndex >= 0) {
            val mime = x.getTrackFormat(x.sampleTrackIndex).getString(MediaFormat.KEY_MIME)!!
            n.merge(mime.substringBefore('/'), 1, Int::plus)
            x.advance()
        }
        x.release()
        return n
    }

    private fun lastImage(f: File): Long {
        val x = MediaExtractor()
        x.setDataSource(f.path)
        val mimes = (0 until x.trackCount).map { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!! }
        x.selectTrack(mimes.indexOfFirst { it.startsWith("video") })
        var last = 0L
        do last = maxOf(last, x.sampleTime) while (x.advance())
        x.release()
        return last
    }

    private fun rotationOf(f: File): Int = MediaMetadataRetriever().run {
        setDataSource(f.path)
        extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)!!.toInt().also { release() }
    }

    /** Filme 6 s avec du son sur [sound] (µs depuis le début), et assemble. */
    private fun film(
        sound: LongRange, track: Boolean = true, lostAt: Int = -1, rotation: Int = 90, crash: Boolean = false,
        soundAheadUs: Long = 0, skip: (Int) -> Boolean = { false },
        endAtUs: Long = Long.MAX_VALUE,
    ): Filmed {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val take = File(cache, "2026-12-24_10-00-00_abcdefgh").apply { deleteRecursively() }
        val dir = File(take, Names.PIECES_DIR).apply { mkdirs() }
        val (format, images) = encode()
        val pieces = ArrayList<Piece>()
        val m = SegmentMuxer(dir, 2_000_000, rotation, expectAudio = track, journal = silent) { pieces += it }
        m.setVideoFormat(format)
        if (endAtUs < Long.MAX_VALUE) m.endAt(T0 + endAtUs)
        if (track) m.setAudioFormat(MediaFormat.createAudioFormat("audio/mp4a-latm", 48_000, 1).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0x11, 0x88.toByte())))
        })
        val info = MediaCodec.BufferInfo()
        val quiet = byteArrayOf(0x01, 0x18, 0x20, 0x07)
        var a = 0L
        for ((n, i) in images.withIndex()) {
            if (skip(n)) continue
            if (n == lostAt) { m.encoderLost(); m.setVideoFormat(format) }
            while (track && T0 + a < i.pts + soundAheadUs) {
                if (a in sound) {
                    info.set(0, quiet.size, T0 + a, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    m.writeAudio(ByteBuffer.wrap(quiet), info)
                }
                a += 21_333
            }
            info.set(0, i.data.size, i.pts, i.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
            m.writeVideo(ByteBuffer.wrap(i.data), info)
        }
        if (!crash) m.finish()
        info.set(0, images[0].data.size, T0 + 60_000_000, MediaCodec.BUFFER_FLAG_KEY_FRAME)
        if (!crash) m.writeVideo(ByteBuffer.wrap(images[0].data), info) // image en retard, après la fin
        val counts = pieces.map { count(it.file) }
        val used = if (crash) onDisk(dir) else pieces
        val video = TakeVideo.assemble(take, used, silent)
        TakeVideo.removePieces(take, used, silent)
        val left = take.walk().filter { it.isFile }.map { it.name }.toList()
        return Filmed(counts, count(video), rotationOf(video), left, lastImage(video))
    }

    /** Ce qu'une application tuée retrouve à l'ouverture suivante. */
    private fun onDisk(dir: File): List<Piece> {
        var at = 0L
        return dir.listFiles { f -> Names.isPiece(f.name) }!!.sortedBy { it.name }.map { f ->
            val length = TakeVideo.durationUs(f, silent)
            Piece(f, at, length).also { at += length }
        }
    }

    private fun check(r: Filmed) {
        assertEquals("aucune image perdue dans les morceaux ${r.pieces}", frames, r.pieces.sumOf { it["video"] ?: 0 })
        assertEquals("ni dans la vidéo", frames, r.whole["video"])
        assertTrue("morceaux de 2 s environ ${r.pieces}", r.pieces.size in 2..4)
        assertEquals("il ne reste que la vidéo", 1, r.leftovers.size)
    }

    @Test fun soundAllAlong() = film(0L..Long.MAX_VALUE).let { r ->
        check(r)
        assertTrue(r.pieces.all { it["audio"]!! > 80 })
    }

    /** Défaut vu sur téléphone virtuel : l'image est encodée jusqu'à une demi-seconde après le son, qui était jeté. */
    @Test fun soundThatComesBeforeTheFirstImageIsKept() = film(0L..Long.MAX_VALUE, soundAheadUs = 500_000).let { r ->
        check(r)
        assertTrue("tout le son est là ${r.whole}", r.whole["audio"]!! >= 6_000_000 / 21_333)
    }

    /** Défaut vu sur téléphone virtuel : images irrégulières avant une coupe, la vidéo s'allongeait à chaque fois. */
    @Test fun irregularImagesDoNotStretchTheVideo() = film(0L..Long.MAX_VALUE, skip = { it % 60 in 52..58 }).let { r ->
        val expected = (frames - 1) * 33_333.0
        assertEquals("dernière image à sa place ${r.pieces}", expected, r.lastImageUs.toDouble(), 5_000.0)
    }

    /** Défaut vu sur téléphone virtuel : du silence par-dessus le son déjà rangé, et la fin s'allongeait. */
    @Test fun silenceNeverOverlapsSoundThatCameEarly() = film(0L..5_000_000L, soundAheadUs = 1_600_000).let { r ->
        check(r)
        assertTrue("six secondes de son, pas plus ${r.whole}", r.whole["audio"]!! in 275..285)
    }

    @Test fun imageAndSoundStopTogether() = film(0L..9_000_000L, soundAheadUs = 500_000, endAtUs = 5_000_000).let { r ->
        assertEquals(5_000_000.0, r.lastImageUs.toDouble(), 40_000.0)
        assertEquals("son jusqu'à cinq secondes", 5_000_000 / 21_333.0, r.whole["audio"]!!.toDouble(), 2.0)
    }

    @Test fun microphoneTakenMidway() = film(0L..2_500_000L).let { r ->
        check(r)
        assertTrue("silence à la place du son", r.pieces.all { it["audio"]!! > 20 })
    }

    @Test fun microphoneNeverGivesAnything() = check(film(LongRange.EMPTY))
    @Test fun noMicrophone() = check(film(LongRange.EMPTY, track = false))

    /** Défaut vu en vrai le 24/12/2026 : la rotation choisie au départ doit survivre à l'assemblage. */
    @Test fun rotationSurvivesTheAssembly() = listOf(0, 90, 180, 270).forEach {
        assertEquals(it, film(0L..Long.MAX_VALUE, rotation = it).rotation)
    }

    /** Encodeur perdu en pleine prise : ce qui est filmé est gardé, la suite reprend à l'image clé suivante. */
    @Test fun encoderLostMidway() = film(0L..Long.MAX_VALUE, lostAt = 90).let { r ->
        val n = r.pieces.sumOf { it["video"] ?: 0 }
        assertTrue("au plus une seconde perdue ${r.pieces}", n in frames - 31..frames)
        assertEquals(n, r.whole["video"])
    }

    /** Application tuée : la vidéo est refaite avec les morceaux déjà terminés. */
    @Test fun killedMidwayKeepsFinishedPieces() = film(0L..Long.MAX_VALUE, crash = true).let { r ->
        assertTrue("au moins 4 s sauvées ${r.whole}", r.whole["video"]!! >= 100)
    }

    private companion object { const val T0 = 5_000_000_000L }
}
