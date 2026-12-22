package org.temoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Micro simulé : livre un bloc toutes les [period] ms, garde au plus [buffer] ms en réserve, et perd ce qui ne tient pas. */
class SoundClockTest {
    private class Block(val trueStartMs: Long, val ptsMs: Long)
    private class Result(val blocks: List<Block>, val lost: Int)

    /** [stalls] : à quel moment (ms) le téléphone se fige, et combien de temps. */
    private fun record(totalMs: Long, period: Long, perRead: Int, buffer: Long = 1000, startDelay: Long = 0, stalls: Map<Long, Long> = emptyMap()): Result {
        val rate = 48_000; val clock = SoundClock(rate, buffer * 1000, 0)
        val queue = ArrayDeque<Long>(); var produced = 0L; var lost = 0; var t = 0L; val out = ArrayList<Block>(); val todo = stalls.toSortedMap()
        fun produceUntil(now: Long) { while (startDelay + (produced + 1) * period <= now) { if ((queue.size + 1) * period <= buffer) queue += startDelay + produced * period else lost++; produced++ } }
        while (t < totalMs) {
            todo.keys.firstOrNull()?.let { if (it <= t) { t += todo.remove(it)!! } }
            produceUntil(t); val asked = t
            while (queue.size < perRead) { t++; produceUntil(t) }
            val first = queue.first(); repeat(perRead) { queue.removeFirst() }
            out += Block(first, clock.stamp((perRead * period * rate / 1000).toInt(), t * 1000, (t - asked) * 1000) / 1000)
        }
        return Result(out, lost)
    }
    private fun Result.worst(from: Long = 0, to: Long = Long.MAX_VALUE) = blocks.filter { it.trueStartMs in from..to }.maxOf { kotlin.math.abs(it.ptsMs - it.trueStartMs) }
    private fun Result.neverBack() = blocks.zipWithNext().all { (a, b) -> b.ptsMs >= a.ptsMs }

    @Test fun ordinarySoundKeepsItsTime() { for (perRead in listOf(1, 2, 4)) { val r = record(20_000, 20, perRead); assertEquals(0, r.lost); assertTrue("${r.worst()}", r.worst() <= 1) } }

    @Test fun shortFreezesLoseNothing() {
        val r = record(30_000, 20, 2, stalls = mapOf(3_000L to 400L, 8_000L to 900L, 12_000L to 700L, 12_800L to 200L))
        assertEquals(0, r.lost); assertTrue("${r.worst()}", r.worst() <= 1)
    }

    @Test fun longFreezeLeavesAHoleNotAShift() {
        val r = record(30_000, 20, 2, stalls = mapOf(5_000L to 3_000L, 15_000L to 1_300L))
        assertTrue(r.lost > 0); assertTrue(r.neverBack())
        assertTrue("${r.worst(to = 4_900)}", r.worst(to = 4_900) <= 1)
        assertTrue("${r.worst(9_500, 14_900)}", r.worst(9_500, 14_900) <= 110) // recalé avant deux secondes
        assertTrue("${r.worst(19_000)}", r.worst(19_000) <= 110)
    }

    @Test fun aSlowMicrophoneStartsAtTheRightTime() { val r = record(10_000, 20, 2, startDelay = 700); assertTrue("${r.worst()}", r.worst() <= 21) }

    @Test fun aPhoneThatIsAlwaysLateStaysInTime() { // figé sans cesse, plus longtemps que la réserve
        val r = record(60_000, 20, 2, stalls = (1..25).associate { it * 2_000L to 1_400L })
        assertTrue(r.neverBack()); assertTrue("${r.worst()}", r.worst() <= 1_100)
    }
}
