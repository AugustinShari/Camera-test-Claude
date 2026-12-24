package org.temoin.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Micro simulé : un bloc toutes les 20 ms, [BUFFER] ms de réserve au plus, et ce qui ne tient pas est perdu. */
class SoundClockTest {
    private class Block(val trueStartMs: Long, val ptsMs: Long)
    private class Result(val blocks: List<Block>, val lost: Int) {
        fun worst(from: Long = 0, to: Long = Long.MAX_VALUE) =
            blocks.filter { it.trueStartMs in from..to }.maxOf { abs(it.ptsMs - it.trueStartMs) }
        fun neverBack() = blocks.zipWithNext().all { (a, b) -> b.ptsMs >= a.ptsMs }
    }

    /** [stalls] : à quel moment (ms) le téléphone se fige, et combien de temps. */
    private fun record(
        totalMs: Long, perRead: Int, delay: Long = 0, stalls: Map<Long, Long> = emptyMap(), firstStall: Long = 0,
    ): Result {
        val clock = SoundClock(RATE, BUFFER * 1000, 0)
        val queue = ArrayDeque<Long>()
        val out = ArrayList<Block>()
        val todo = stalls.toSortedMap()
        var produced = 0L
        var lost = 0
        var t = 0L
        fun produceUntil(now: Long) {
            while (delay + (produced + 1) * PERIOD <= now) {
                if ((queue.size + 1) * PERIOD <= BUFFER) queue += delay + produced * PERIOD else lost++
                produced++
            }
        }
        while (t < totalMs) {
            todo.keys.firstOrNull()?.let { if (it <= t) t += todo.remove(it)!! }
            produceUntil(t)
            val asked = t
            while (queue.size < perRead) produceUntil(++t)
            if (out.isEmpty()) t += firstStall // figé entre la lecture du premier bloc et la prise de son heure
            val first = queue.first()
            repeat(perRead) { queue.removeFirst() }
            val frames = (perRead * PERIOD * RATE / 1000).toInt()
            val at: Long? = clock.stamp(frames, t * 1000, (t - asked) * 1000)
            if (at != null) out += Block(first, at / 1000)
        }
        return Result(out, lost)
    }

    @Test fun ordinarySoundKeepsItsTime() = listOf(1, 2, 4).forEach {
        val r = record(20_000, it)
        assertEquals(0, r.lost)
        assertTrue("${r.worst()}", r.worst() <= 1)
    }

    @Test fun shortFreezesLoseNothing() {
        val r = record(30_000, 2, stalls = mapOf(3_000L to 400L, 8_000L to 900L, 12_000L to 700L, 12_800L to 200L))
        assertEquals(0, r.lost)
        assertTrue("${r.worst()}", r.worst() <= 1)
    }

    @Test fun longFreezeLeavesAHoleNotAShift() {
        val r = record(30_000, 2, stalls = mapOf(5_000L to 3_000L, 15_000L to 1_300L))
        assertTrue(r.lost > 0)
        assertTrue(r.neverBack())
        assertTrue("${r.worst(to = 4_900)}", r.worst(to = 4_900) <= 1)
        assertTrue("${r.worst(9_500, 14_900)}", r.worst(9_500, 14_900) <= 110) // recalé avant deux secondes
        assertTrue("${r.worst(19_000)}", r.worst(19_000) <= 110)
    }

    @Test fun aSlowMicrophoneStartsAtTheRightTime() {
        val r = record(10_000, 2, delay = 700)
        assertTrue("${r.worst()}", r.worst() <= 21)
    }

    /** Défaut vu sur téléphone virtuel : une seconde de retard du son sur l'image, du début à la fin de la vidéo. */
    @Test fun aFreezeOnTheVeryFirstBlockDoesNotDelayTheWholeSound() {
        val r = record(20_000, 5, firstStall = 900)
        assertTrue(r.neverBack())
        assertTrue("${r.worst(from = 1_500)}", r.worst(from = 1_500) <= 60)
    }

    @Test fun aPhoneThatIsAlwaysLateStaysInTime() { // figé sans cesse, plus longtemps que la réserve
        val r = record(60_000, 2, stalls = (1..25).associate { it * 2_000L to 1_400L })
        assertTrue(r.neverBack())
        assertTrue("${r.worst()}", r.worst() <= 1_100)
    }

    private companion object {
        const val RATE = 48_000
        const val PERIOD = 20L
        const val BUFFER = 1_000L
    }
}
