package org.temoin

import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Assemble les morceaux MP4 d'une prise en UN SEUL fichier MP4, sans réencoder : les images et le son sont
 * recopiés tels quels (aucune perte de qualité, très rapide), seules les tables d'index sont reconstruites.
 *
 * Pourquoi un assembleur dédié : les morceaux viennent tous du même encodeur, et leur position exacte dans la
 * prise est connue (manifeste). On peut donc recoller son et image au plus juste, sans décalage qui s'accumule,
 * et sans limite de taille (adresses sur 64 bits, contrairement au fichier complet écrit par Android, limité à 4 Go).
 *
 * Un changement de caméra en cours de prise peut changer la rotation de l'image : un MP4 ne permettant qu'une rotation
 * par piste, un nouveau fichier commence alors (rare ; l'app fait tout pour l'éviter).
 */
object Mp4Join {
    /** Images ou sons d'une piste : plus de 48 h à 60 images par seconde. */
    private const val MAX_SAMPLES = 12_000_000
    private const val MAX_BOXES = 1_000
    /** Durée d'une piste : une semaine, en secondes. */
    private const val MAX_S = 604_800L

    /** Un morceau ; [startUs] = position dans la prise (manifeste), null = juste après le précédent. */
    class Piece(val file: File, val startUs: Long? = null)

    /** Fichier produit. [gaps] : passages manquants (jamais filmés ou jamais reçus), sautés dans la vidéo ; [gapMs] : leur durée en tout. */
    class Output(val file: File, val durationMs: Long, val pieces: Int, val gaps: Int, val width: Int, val height: Int, val gapMs: Long = 0)

    /** Caractéristiques d'un fichier MP4. [startMs] : début d'affichage de la piste qui commence le plus tôt, zéro à une image près dans un vrai fichier. */
    class Info(val durationMs: Long, val width: Int, val height: Int, val videoSamples: Int, val audioSamples: Int, val startMs: Long = 0)

    fun probe(f: File): Info = Source.read(f).let { s ->
        val v = s.tracks.firstOrNull { it.type == "vide" }; val a = s.tracks.firstOrNull { it.type == "soun" }
        Info(s.endUs() / 1000, (v?.width ?: 0) ushr 16, (v?.height ?: 0) ushr 16, v?.sizes?.size ?: 0, a?.sizes?.size ?: 0, s.startUs() / 1000)
    }

    /**
     * Assemble [pieces] (dans l'ordre) vers [target]. Renvoie un seul fichier, sauf changement de rotation :
     * les suivants s'appellent alors « nom - partie 2.mp4 ». L'écriture est atomique (.part puis renommage).
     */
    fun join(pieces: List<Piece>, target: File, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<Output> {
        require(pieces.isNotEmpty()) { "aucun morceau à assembler" }
        // Groupes de même format et même rotation. Un seul index en mémoire à la fois : ceux d'une prise de plusieurs heures, tous ensemble,
        // rempliraient celle d'un téléphone. Ils sont relus un par un pendant l'assemblage.
        val groups = ArrayList<MutableList<Pair<File, Long?>>>(); var format: Format? = null
        for (p in pieces) {
            val f = Source.read(p.file).format()
            if (groups.isEmpty() || !f.same(format!!)) { groups.add(mutableListOf()); format = f }
            groups.last() += p.file to p.startUs
        }
        target.parentFile?.mkdirs()
        val outs = ArrayList<Output>()
        groups.forEachIndexed { i, g ->
            val dst = if (i == 0) target else File(target.parentFile, target.name.removeSuffix(".mp4") + " - partie ${i + 1}.mp4")
            outs += Writer(g, dst, onProgress).write()
        }
        return outs
    }

    // ------------------------------------------------------------------ lecture

    private class Box(val type: String, val start: Int, val body: Int, val end: Int)

    private fun boxes(b: ByteBuffer, from: Int, to: Int): List<Box> {
        val r = ArrayList<Box>()
        var p = from
        while (p + 8 <= to) {
            var size = b.getInt(p).toLong() and 0xFFFFFFFFL
            val type = String(byteArrayOf(b.get(p + 4), b.get(p + 5), b.get(p + 6), b.get(p + 7)), Charsets.ISO_8859_1)
            var body = p + 8
            if (size == 1L) { size = b.getLong(p + 8); body = p + 16 } else if (size == 0L) size = (to - p).toLong()
            if (size < body - p || p + size > to) throw IOException("structure MP4 invalide ($type)")
            if (r.size >= MAX_BOXES) throw IOException("structure MP4 invalide (trop d'éléments)") // un objet par élément : des millions rempliraient la mémoire
            r += Box(type, p, body, (p + size).toInt())
            p = (p + size).toInt()
        }
        return r
    }

    private class Track(
        val type: String, val timescale: Long, val matrix: ByteArray, val width: Int, val height: Int, val language: Int,
        val hdlr: ByteArray, val mediaHeader: ByteArray, val dinf: ByteArray,
        /** Descriptions de codec (stsd), leur clé de comparaison, et celle utilisée par chaque image/son. */
        val entries: List<ByteArray>, val keys: List<String>, val desc: IntArray,
        val sizes: IntArray, val offsets: LongArray, val dts: LongArray, val durations: IntArray,
        val cts: IntArray?, val ctsSigned: Boolean, val sync: BooleanArray?,
        /** Décalage de cette piste dans le film (liste d'édition), en microsecondes. */
        val shiftUs: Long,
    ) {
        /** Première et fin d'affichage (avec images B, l'ordre d'affichage diffère de l'ordre de décodage). */
        val shownFrom = dts.indices.minOf { dts[it] + (cts?.get(it) ?: 0) }
        val shownTo = dts.indices.maxOf { dts[it] + (cts?.get(it) ?: 0) + durations[it] }
        val codec get() = String(entries[0], 4, 4, Charsets.ISO_8859_1)
    }

    /** Configuration utile du codec, sans les informations annexes qui changent d'un morceau à l'autre (débit moyen…). */
    private fun codecKey(entry: ByteArray): String {
        val b = ByteBuffer.wrap(entry); val type = String(entry, 4, 4, Charsets.ISO_8859_1)
        val video = type in setOf("avc1", "avc3", "hvc1", "hev1", "av01")
        val children = runCatching { boxes(b, if (video) 86 else 36, entry.size) }.getOrDefault(emptyList())
        val config = children.firstOrNull { it.type in setOf("avcC", "hvcC", "av1C") }?.let { entry.copyOfRange(it.start, it.end) }
            ?: children.firstOrNull { it.type == "esds" }?.let { decoderInfo(entry.copyOfRange(it.body + 4, it.end)) } ?: entry
        val head = if (video) entry.copyOfRange(32, 36) else entry.copyOfRange(24, 36) // taille, ou canaux et fréquence
        return type + java.util.Base64.getEncoder().encodeToString(head + config)
    }

    /** Réglages du décodeur AAC (balise 5 du descripteur esds). */
    private fun decoderInfo(d: ByteArray): ByteArray {
        var i = 0
        while (i + 2 < d.size) {
            val tag = d[i].toInt() and 0xFF; i++
            // Quatre octets de longueur au plus (norme MPEG-4) : au-delà, elle deviendrait négative, et la lecture reculerait sans fin.
            var len = 0; var c: Int; var k = 0
            do { c = d[i].toInt() and 0xFF; i++; k++; len = (len shl 7) or (c and 0x7F) } while (c and 0x80 != 0 && k < 4 && i < d.size)
            when (tag) { 0x03 -> i += 3; 0x04 -> i += 13; 0x05 -> return d.copyOfRange(i, minOf(d.size, i + len)); else -> i += len }
        }
        return d
    }

    /** Une piste MP4 n'a qu'une rotation et qu'une taille. Le reste (débit annoncé, réglages du codec, micro absent) peut varier. */
    private class Format(val matrix: ByteArray, val width: Int, val height: Int, val codec: String) {
        fun same(o: Format) = matrix.contentEquals(o.matrix) && width == o.width && height == o.height && codec == o.codec
    }

    private class Source(val file: File, val tracks: List<Track>) {
        fun startUs() = tracks.minOfOrNull { it.shiftUs + it.shownFrom * 1_000_000 / it.timescale } ?: 0L
        fun endUs() = tracks.maxOfOrNull { it.shiftUs + it.shownTo * 1_000_000 / it.timescale } ?: 0L

        fun format() = tracks.first { it.type == "vide" }.let { Format(it.matrix, it.width, it.height, it.codec) }

        companion object {
            fun read(f: File): Source = RandomAccessFile(f, "r").use { raf ->
                val len = raf.length()
                var pos = 0L; var moov: ByteArray? = null; var count = 0
                while (pos + 8 <= len) {
                    if (++count > MAX_BOXES) throw IOException("${f.name} : structure MP4 invalide (trop d'éléments)") // un vrai morceau en a moins de dix
                    raf.seek(pos)
                    var size = raf.readInt().toLong() and 0xFFFFFFFFL
                    val t = ByteArray(4).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1)
                    var head = 8
                    if (size == 1L) { size = raf.readLong(); head = 16 } else if (size == 0L) size = len - pos
                    if (size < head || pos + size > len) throw IOException("${f.name} : fichier tronqué ($t)")
                    when (t) {
                        "moov" -> { if (size > minOf(256L shl 20, maxOf(16L shl 20, len / 20))) throw IOException("${f.name} : index trop grand"); raf.seek(pos + head); moov = ByteArray((size - head).toInt()).also { raf.readFully(it) } }
                        "moof" -> throw IOException("${f.name} : MP4 fragmenté non pris en charge")
                    }
                    pos += size
                }
                val m = moov ?: throw IOException("${f.name} : pas d'index vidéo (fichier incomplet)")
                val b = ByteBuffer.wrap(m)
                val top = boxes(b, 0, m.size)
                val mvhd = top.first { it.type == "mvhd" }
                val movieTs = if (b.get(mvhd.body).toInt() == 1) b.getInt(mvhd.body + 20).toLong() and 0xFFFFFFFFL else b.getInt(mvhd.body + 12).toLong() and 0xFFFFFFFFL
                // Une image et un son : les autres pistes ne servent jamais, et les lire remplirait la mémoire. La première de chaque sorte compte.
                val tracks = ArrayList<Track>()
                for (t in top) if (t.type == "trak") track(b, t, movieTs, f, len, tracks.map { it.type })?.let { tracks += it }
                if (tracks.none { it.type == "vide" }) throw IOException("${f.name} : aucune piste vidéo")
                Source(f, tracks)
            }

            private fun track(b: ByteBuffer, trak: Box, movieTs: Long, f: File, fileLen: Long, have: List<String>): Track? {
                val t = boxes(b, trak.body, trak.end)
                val tkhd = t.first { it.type == "tkhd" }
                val v1 = b.get(tkhd.body).toInt() == 1
                val mx = tkhd.body + (if (v1) 52 else 40)
                val matrix = ByteArray(36) { b.get(mx + it) }
                val w = b.getInt(mx + 36); val h = b.getInt(mx + 40)
                val mdia = t.first { it.type == "mdia" }.let { boxes(b, it.body, it.end) }
                val mdhd = mdia.first { it.type == "mdhd" }
                val mv1 = b.get(mdhd.body).toInt() == 1
                val ts = b.getInt(mdhd.body + if (mv1) 20 else 12).toLong() and 0xFFFFFFFFL
                val lang = b.getShort(mdhd.body + if (mv1) 32 else 20).toInt() and 0xFFFF
                val hdlr = mdia.first { it.type == "hdlr" }
                val type = String(ByteArray(4) { b.get(hdlr.body + 8 + it) }, Charsets.ISO_8859_1)
                if (type != "vide" && type != "soun" || type in have) return null
                val minf = mdia.first { it.type == "minf" }.let { boxes(b, it.body, it.end) }
                val stbl = minf.first { it.type == "stbl" }.let { boxes(b, it.body, it.end) }
                fun raw(x: Box) = ByteArray(x.end - x.start) { b.get(x.start + it) }

                // Tailles
                val stsz = stbl.first { it.type == "stsz" }
                val uniform = b.getInt(stsz.body + 4); val n = b.getInt(stsz.body + 8)
                if (n == 0) return null // piste vide (micro coupé tout de suite)
                // Fichier fabriqué pour nuire : des tailles annoncées sans rapport avec le fichier rempliraient la mémoire ou le disque.
                if (n !in 1..MAX_SAMPLES || uniform < 0 || uniform > 0 && n > 1_000_000 || n > fileLen) throw IOException("${f.name} : index incohérent")
                val sizes = if (uniform != 0) IntArray(n) { uniform } else IntArray(n) { b.getInt(stsz.body + 12 + 4 * it) }
                // Positions (stsc + stco/co64)
                val stsc = stbl.first { it.type == "stsc" }
                val sc = b.getInt(stsc.body + 4)
                val co = stbl.firstOrNull { it.type == "stco" }; val co64 = stbl.firstOrNull { it.type == "co64" }
                val chunks = b.getInt((co ?: co64!!).body + 4)
                val offsets = LongArray(n); val desc = IntArray(n)
                var s = 0; var e = 0
                for (c in 0 until chunks) {
                    while (e + 1 < sc && b.getInt(stsc.body + 8 + 12 * (e + 1)) - 1 <= c) e++
                    val per = b.getInt(stsc.body + 8 + 12 * e + 4); val di = b.getInt(stsc.body + 8 + 12 * e + 8) - 1
                    var o = if (co != null) b.getInt(co.body + 8 + 4 * c).toLong() and 0xFFFFFFFFL else b.getLong(co64!!.body + 8 + 8 * c)
                    for (k in 0 until per) { if (s >= n) break; offsets[s] = o; desc[s] = di; o += sizes[s]; s++ }
                }
                if (s != n) throw IOException("${f.name} : index incohérent")
                for (i in 0 until n) if (sizes[i] < 0 || offsets[i] < 0 || offsets[i] + sizes[i] > fileLen) throw IOException("${f.name} : données tronquées")
                if (sizes.sumOf { it.toLong() } > fileLen) throw IOException("${f.name} : index incohérent")
                // Durées
                val stts = stbl.first { it.type == "stts" }
                val dts = LongArray(n); val dur = IntArray(n)
                var i = 0; var t0 = 0L
                for (k in 0 until b.getInt(stts.body + 4)) {
                    if (i >= n) break
                    val cnt = b.getInt(stts.body + 8 + 8 * k).toLong() and 0xFFFFFFFFL; val d = b.getInt(stts.body + 12 + 8 * k)
                    repeat(minOf(cnt, (n - i).toLong()).toInt()) { dts[i] = t0; dur[i] = d; t0 += d.toLong() and 0xFFFFFFFFL; i++ }
                }
                while (i < n) { dts[i] = t0; dur[i] = 0; i++ }
                if (n > 1 && dur[n - 1] == 0) dur[n - 1] = dur[n - 2] // certains téléphones laissent une durée nulle à la dernière image
                // Décalages d'affichage (images B)
                var signed = false
                val cts = stbl.firstOrNull { it.type == "ctts" }?.let { x ->
                    signed = b.get(x.body).toInt() == 1
                    val out = IntArray(n); var j = 0
                    for (k in 0 until b.getInt(x.body + 4)) {
                        if (j >= n) break
                        val cnt = b.getInt(x.body + 8 + 8 * k).toLong() and 0xFFFFFFFFL; val v = b.getInt(x.body + 12 + 8 * k)
                        repeat(minOf(cnt, (n - j).toLong()).toInt()) { out[j++] = v }
                    }
                    out
                }
                val sync = stbl.firstOrNull { it.type == "stss" }?.let { x ->
                    BooleanArray(n).also { arr -> for (k in 0 until b.getInt(x.body + 4)) { val idx = b.getInt(x.body + 8 + 4 * k) - 1; if (idx in 0 until n) arr[idx] = true } }
                }
                // Liste d'édition : décalage de la piste dans le film
                var shift = 0L
                t.firstOrNull { it.type == "edts" }?.let { ed -> boxes(b, ed.body, ed.end).firstOrNull { it.type == "elst" } }?.let { x ->
                    val ev1 = b.get(x.body).toInt() == 1
                    var p = x.body + 8; var empty = 0L
                    for (k in 0 until b.getInt(x.body + 4)) {
                        val d = if (ev1) b.getLong(p) else b.getInt(p).toLong() and 0xFFFFFFFFL
                        val mt = if (ev1) b.getLong(p + 8) else b.getInt(p + 4).toLong()
                        p += if (ev1) 20 else 12
                        if (mt == -1L) empty += d else { shift = empty * 1_000_000 / movieTs - mt * 1_000_000 / ts; break }
                    }
                }
                val stsd = stbl.first { it.type == "stsd" }
                val entries = boxes(b, stsd.body + 8, stsd.end).map { raw(it) }
                if (entries.isEmpty() || desc.any { it !in entries.indices }) throw IOException("${f.name} : description du codec illisible")
                val track = Track(type, ts, matrix, w, h, lang, raw(hdlr), raw(minf.first { it.type == "vmhd" || it.type == "smhd" }), raw(minf.first { it.type == "dinf" }),
                    entries, entries.map { codecKey(it) }, desc, sizes, offsets, dts, dur, cts, signed, sync, shift)
                // Durée absurde : les morceaux suivants seraient repoussés à la fin des temps.
                if (dur.any { it < 0 } || track.shownFrom < -MAX_S * ts || track.shownTo > MAX_S * ts || abs(shift) > MAX_S * 1_000_000) throw IOException("${f.name} : durée incohérente")
                return track
            }
        }
    }

    // ------------------------------------------------------------------ écriture

    private const val MOVIE_TS = 90_000L

    private class OutTrack(val model: Track, val id: Int) {
        val sizes = IntList(); val cts = IntList(); val sync = java.util.BitSet()
        val dts = LongList()
        var lastDuration = 0
        /** Position de chaque bloc continu (relative au début des données) et nombre d'images/sons par bloc. */
        val chunkOffsets = LongList(); val chunkCounts = IntList(); val chunkDesc = IntList()
        var hasCts = false; var allSync = true
        /** Descriptions de codec réellement utilisées, sans doublon. */
        val entries = ArrayList<ByteArray>(); private val keys = ArrayList<String>()
        fun entry(t: Track, i: Int): Int = keys.indexOf(t.keys[i]).takeIf { it >= 0 } ?: run { keys += t.keys[i]; entries += t.entries[i]; keys.size - 1 }
        /** Fin de la piste (ordre de décodage), en unités de sa base de temps. */
        val end get() = if (dts.size == 0) Long.MIN_VALUE else dts[dts.size - 1] + lastDuration
        fun shownFrom(): Long { var m = Long.MAX_VALUE; for (i in 0 until dts.size) m = minOf(m, dts[i] + cts[i]); return m }
        fun shownTo(): Long { var m = Long.MIN_VALUE; for (i in 0 until dts.size) m = maxOf(m, dts[i] + cts[i] + if (i + 1 < dts.size) dts[i + 1] - dts[i] else lastDuration.toLong()); return m }
    }

    private class Writer(val group: List<Pair<File, Long?>>, val target: File, val onProgress: (Int, Int) -> Unit) {
        private class Written(val counts: Map<String, Int>, val width: Int, val height: Int, val gaps: Int, val gapUs: Long)

        fun write(): Output {
            val part = File(target.path + ".part")
            val w = compose(part) // à part : ses tables, grandes comme l'index d'une prise de plusieurs heures, sont libérées avant la relecture
            // 3. Relecture de contrôle : le fichier produit doit être lisible et complet avant d'être publié.
            val check = Source.read(part)
            for ((type, n) in w.counts) {
                val t = check.tracks.first { it.type == type }
                if (t.sizes.size != n || t.dts.size != n) { part.delete(); throw IOException("assemblage incohérent") }
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) throw IOException("impossible d'écrire ${target.path}")
            return Output(target, check.endUs() / 1000, group.size, w.gaps, w.width ushr 16, w.height ushr 16, w.gapUs / 1000)
        }

        private fun compose(part: File): Written {
            val first = Source.read(group.first().first)
            val outs = listOfNotNull(first.tracks.firstOrNull { it.type == "vide" }, group.firstNotNullOfOrNull { g -> Source.read(g.first).tracks.firstOrNull { it.type == "soun" } })
                .mapIndexed { i, t -> OutTrack(t, i + 1) }
            // 1. Plan de copie et tables, morceau par morceau.
            val copies = ArrayList<LongArray>() // [source, position, longueur]
            var rel = 0L; var gaps = 0; var gapUs = 0L
            var cursorUs = 0L           // fin de l'IMAGE déjà placée (c'est elle qui commence et finit chaque morceau)
            var originUs: Long? = null  // position (manifeste) du premier morceau
            var shiftUs = 0L            // passages manquants supprimés
            group.forEachIndexed { gi, (file, start) ->
                val src = Source.read(file)
                val video = src.tracks.first { it.type == "vide" }
                val at = if (start == null) cursorUs else {
                    if (originUs == null) originUs = start
                    var t = start - originUs!! - shiftUs
                    if (t - cursorUs > GAP_US) { shiftUs += t - cursorUs; gapUs += t - cursorUs; gaps++; t = cursorUs } // morceaux manquants : on enchaîne
                    maxOf(t, cursorUs - OVERLAP_US)
                }
                // Début du film de ce morceau, tel que sa première image AFFICHÉE tombe à « at ».
                val base = at - video.shiftUs - video.shownFrom * 1_000_000 / video.timescale
                val samples = ArrayList<IntArray>() // [piste de sortie, index]
                outs.forEachIndexed { oi, o -> src.tracks.firstOrNull { it.type == o.model.type }?.let { t -> addTimes(o, t, base); for (k in t.sizes.indices) samples += intArrayOf(oi, k) } }
                val offs = outs.map { o -> src.tracks.firstOrNull { it.type == o.model.type }?.offsets }
                samples.sortWith(compareBy { offs[it[0]]!![it[1]] })
                var run: LongArray? = null
                var lastTrack = -1; var lastDesc = -1; var expected = -1L
                val tracks = outs.map { o -> src.tracks.firstOrNull { it.type == o.model.type } }
                for (smp in samples) {
                    val oi = smp[0]; val k = smp[1]
                    val o = outs[oi]; val t = tracks[oi]!!
                    val size = t.sizes[k]; val off = t.offsets[k]; val de = o.entry(t, t.desc[k])
                    if (oi == lastTrack && de == lastDesc && rel == expected) o.chunkCounts.inc() else { o.chunkOffsets.add(rel); o.chunkCounts.add(1); o.chunkDesc.add(de) }
                    lastTrack = oi; lastDesc = de; expected = rel + size
                    if (run != null && run[1] + run[2] == off) run[2] += size.toLong() else { run = longArrayOf(gi.toLong(), off, size.toLong()); copies += run }
                    rel += size
                }
                cursorUs = maxOf(cursorUs, at + (video.shownTo - video.shownFrom) * 1_000_000 / video.timescale)
            }
            // 2. Index (moov) placé en tête : lecture immédiate, même à travers le réseau.
            val ftyp = Out().apply { box("ftyp") { ascii("isom"); u32(0x200); ascii("isom"); ascii("iso2"); ascii("mp42") } }
            val moov = moov(outs).also { it.shift(ftyp.size.toLong() + it.size + 16) }
            FileOutputStream(part).use { fos ->
                val out = BufferedOutputStream(fos, 1 shl 20)
                ftyp.writeTo(out); moov.writeTo(out)
                DataOutputStream(out).apply { writeInt(1); writeBytes("mdat"); writeLong(16 + rel) }
                val buf = ByteArray(1 shl 20)
                var opened = -1; var raf: RandomAccessFile? = null
                try {
                    for ((s, pos, len) in copies.map { Triple(it[0].toInt(), it[1], it[2]) }) {
                        if (s != opened) { raf?.close(); raf = RandomAccessFile(group[s].first, "r"); opened = s; onProgress(s + 1, group.size) }
                        raf!!.seek(pos); var left = len
                        while (left > 0) { val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) throw IOException("morceau raccourci pendant l'assemblage"); out.write(buf, 0, n); left -= n }
                    }
                } finally { raf?.close() }
                out.flush(); fos.fd.sync()
            }
            val v = first.tracks.first { it.type == "vide" }
            return Written(outs.associate { it.model.type to it.sizes.size }, v.width, v.height, gaps, gapUs)
        }

        /** Place les images/sons d'un morceau à leur position dans la prise. */
        private fun addTimes(o: OutTrack, t: Track, baseUs: Long) {
            val ts = o.model.timescale
            fun conv(v: Long) = if (t.timescale == ts) v else v * ts / t.timescale
            var start = Math.floorDiv((baseUs + t.shiftUs) * ts + 500_000, 1_000_000L)
            if (o.dts.size > 0) {
                val expected = o.end
                // Le son sort en continu du même encodeur : un écart de quelques ms ne vient que des arrondis, on le gomme.
                // L'écart est mesuré par rapport à la position absolue, il ne peut donc pas s'accumuler au fil des morceaux.
                if (t.type == "soun" && abs(start - expected) <= ts * SNAP_MS / 1000) start = expected
                if (start < o.dts[o.dts.size - 1] + 1) start = expected
            }
            if (t.cts != null) o.hasCts = true
            if (t.sync != null) o.allSync = false
            for (k in t.sizes.indices) {
                o.sizes.add(t.sizes[k]); o.cts.add(conv((t.cts?.get(k) ?: 0).toLong()).toInt()); if (t.sync?.get(k) != false) o.sync.set(o.sizes.size - 1)
                o.dts.add(start + conv(t.dts[k]))
            }
            o.lastDuration = conv(t.durations.last().toLong()).toInt().coerceAtLeast(1)
        }

        /** L'index du film, écrit d'une traite. Sa taille ne dépend pas de la place des données, connue ensuite : [Out.shift]. */
        private fun moov(outs: List<OutTrack>): Out {
            // Origine du film : la piste qui commence en premier.
            val zeroUs = outs.filter { it.dts.size > 0 }.minOf { it.shownFrom() * 1_000_000 / it.model.timescale }
            val lens = outs.map { o -> movieTicks(o, zeroUs) }
            return Out(outs.sumOf { it.sizes.size } * 8 + 65_536).apply { box("moov") {
                box("mvhd") { full(1, 0); u64(0); u64(0); u32(MOVIE_TS); u64(lens.maxOf { it.first + it.second }); u32(0x00010000); u16(0x0100); u16(0); u64(0)
                    intArrayOf(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000).forEach { u32(it.toLong() and 0xFFFFFFFFL) }; repeat(6) { u32(0) }; u32(outs.size + 1L) }
                outs.forEachIndexed { i, o -> trak(o, lens[i].first, lens[i].second) }
            } }
        }

        /** Retard de départ et durée d'une piste, en unités du film. */
        private fun movieTicks(o: OutTrack, zeroUs: Long): Pair<Long, Long> {
            val from = o.shownFrom()
            return (from * 1_000_000 / o.model.timescale - zeroUs) * MOVIE_TS / 1_000_000 to (o.shownTo() - from) * MOVIE_TS / o.model.timescale
        }

        private fun Out.trak(o: OutTrack, delay: Long, length: Long) {
            val t = o.model; val n = o.sizes.size; val base = o.dts[0]
            box("trak") {
                box("tkhd") { full(1, 7); u64(0); u64(0); u32(o.id.toLong()); u32(0); u64(delay + length); u64(0); u16(0); u16(if (t.type == "soun") 1 else 0)
                    u16(if (t.type == "soun") 0x0100 else 0); u16(0); bytes(t.matrix); u32(t.width.toLong() and 0xFFFFFFFFL); u32(t.height.toLong() and 0xFFFFFFFFL) }
                box("edts") { box("elst") {
                    full(1, 0); u32(if (delay > 0) 2 else 1)
                    if (delay > 0) { u64(delay); u64(-1); u16(1); u16(0) }
                    u64(length); u64(o.shownFrom() - base); u16(1); u16(0)
                } }
                box("mdia") {
                    box("mdhd") { full(1, 0); u64(0); u64(0); u32(t.timescale); u64(o.end - base); u16(t.language); u16(0) }
                    raw(t.hdlr)
                    box("minf") {
                        raw(t.mediaHeader); raw(t.dinf)
                        box("stbl") {
                            box("stsd") { full(0, 0); u32(o.entries.size.toLong()); o.entries.forEach { raw(it) } }
                            box("stts") { full(0, 0)
                                runs(n) { i -> if (i + 1 < n) o.dts[i + 1] - o.dts[i] else o.lastDuration.toLong() } }
                            if (o.hasCts) box("ctts") { full(if (t.ctsSigned) 1 else 0, 0); runs(n) { i -> o.cts[i].toLong() and 0xFFFFFFFFL } }
                            if (!o.allSync) box("stss") { full(0, 0); u32(o.sync.cardinality().toLong()); o.sync.stream().forEach { u32(it + 1L) } }
                            box("stsc") { full(0, 0)
                                val r = ArrayList<IntArray>()
                                for (c in 0 until o.chunkCounts.size) if (r.isEmpty() || r.last()[1] != o.chunkCounts[c] || r.last()[2] != o.chunkDesc[c]) r += intArrayOf(c + 1, o.chunkCounts[c], o.chunkDesc[c])
                                u32(r.size.toLong()); r.forEach { u32(it[0].toLong()); u32(it[1].toLong()); u32(it[2] + 1L) } }
                            box("stsz") { full(0, 0); u32(0); u32(n.toLong()); for (i in 0 until n) u32(o.sizes[i].toLong()) }
                            box("co64") { full(0, 0); u32(o.chunkOffsets.size.toLong()); places(o.chunkOffsets) }
                        }
                    }
                }
            }
        }
    }

    /** Un écart de plus d'une seconde entre deux morceaux = morceaux manquants. */
    private const val GAP_US = 1_000_000L
    private const val OVERLAP_US = 100_000L
    private const val SNAP_MS = 60L

    // ------------------------------------------------------------------ petits outils

    /** Boîtes MP4 écrites les unes dans les autres, sans copie : la longueur de chacune est notée quand elle se referme. */
    private class Out(room: Int = 256) {
        private var a = ByteArray(room); var size = 0; private set
        private val moving = ArrayList<IntArray>() // positions de données : où, et combien
        private fun room(n: Int) { if (size + n > a.size) a = a.copyOf(maxOf(size + n, a.size + a.size / 2)) }
        private fun put(v: Long, n: Int, at: Int) { for (k in 0 until n) a[at + k] = (v ushr 8 * (n - 1 - k)).toByte() }
        private fun add(v: Long, n: Int) { room(n); put(v, n, size); size += n }
        fun u16(v: Int) = add(v.toLong(), 2)
        fun u32(v: Long) = add(v, 4)
        fun u64(v: Long) = add(v, 8)
        fun ascii(s: String) = bytes(s.toByteArray(Charsets.ISO_8859_1))
        fun bytes(b: ByteArray) { room(b.size); b.copyInto(a, size); size += b.size }
        fun raw(b: ByteArray) = bytes(b)
        fun full(version: Int, flags: Int) = u32(((version shl 24) or flags).toLong() and 0xFFFFFFFFL)
        fun box(type: String, content: Out.() -> Unit) { val at = size; u32(0); ascii(type); content(); put((size - at).toLong(), 4, at) }
        fun places(l: LongList) { moving += intArrayOf(size, l.size); for (i in 0 until l.size) u64(l[i]) }
        /** Les données commencent à [start] : toutes leurs positions avancent d'autant. */
        fun shift(start: Long) { for ((at, n) in moving) for (i in 0 until n) { val p = at + 8 * i; var v = 0L; for (k in 0 until 8) v = v shl 8 or (a[p + k].toLong() and 0xFF); put(v + start, 8, p) } }
        fun writeTo(o: java.io.OutputStream) = o.write(a, 0, size)
        /** Table compressée (nombre, valeur) comme stts et ctts. */
        fun runs(n: Int, value: (Int) -> Long) {
            val counts = IntList(); val values = LongList()
            for (i in 0 until n) { val v = value(i); if (values.size > 0 && values[values.size - 1] == v) counts.inc() else { counts.add(1); values.add(v) } }
            u32(counts.size.toLong()); for (i in 0 until counts.size) { u32(counts[i].toLong()); u32(values[i]) }
        }
    }

    private class IntList { var size = 0; private var a = IntArray(1024)
        fun add(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
        operator fun get(i: Int) = a[i]
        fun inc() { a[size - 1]++ } }
    private class LongList { var size = 0; private var a = LongArray(1024)
        fun add(v: Long) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
        operator fun get(i: Int) = a[i] }
}
