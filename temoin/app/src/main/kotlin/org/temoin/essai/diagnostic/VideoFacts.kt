package org.temoin.essai.diagnostic

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File

/** Relit la vidéo terminée comme le ferait un lecteur : sens, durée, décalage entre l'image et le son. */
object VideoFacts {
    /** Pour le diagnostic seulement : si Android ne la relit pas, la vidéo est faite quand même. */
    fun describe(video: File): String = try {
        read(video)
    } catch (e: Exception) {
        "vidéo faite, mais Android ne la relit pas : $e"
    }

    private fun read(video: File): String {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(video.path)
            fun read(key: Int) = r.extractMetadata(key) ?: "?"
            return "vidéo relue : ${read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)}x" +
                "${read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)}, rotation " +
                "${read(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)}°, " +
                "${read(MediaMetadataRetriever.METADATA_KEY_DURATION)} ms ; ${tracks(video)}"
        } finally {
            r.release()
        }
    }

    private fun tracks(video: File): String {
        val x = MediaExtractor()
        try {
            x.setDataSource(video.path)
            return (0 until x.trackCount).joinToString(" ; ") { i ->
                val f = x.getTrackFormat(i)
                x.selectTrack(i)
                val first = x.sampleTime / 1000
                // Près de la fin seulement : au-delà, le Galaxy S25 Ultra ne rend plus rien pour le son.
                val length = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0
                x.seekTo(maxOf(0, length - 1_500_000), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var last = x.sampleTime
                while (x.advance()) last = maxOf(last, x.sampleTime)
                x.unselectTrack(i)
                "${f.getString(MediaFormat.KEY_MIME)} de $first à ${last / 1000} ms"
            }
        } finally {
            x.release()
        }
    }
}
