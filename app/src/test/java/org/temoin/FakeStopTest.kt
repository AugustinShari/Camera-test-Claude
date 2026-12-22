package org.temoin

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Pendant un faux arrêt, l'historique doit montrer ce qu'il montrerait après un vrai. */
class FakeStopTest {
    private val root = createTempDir(); private val name = "2026-12-22_10-00-00"; private val s = File(root, name)
    @After fun clean() { RecorderState.decoy.value = false; RecorderState.reset(); RecorderState.segments.value = 0; root.deleteRecursively() }
    private fun film(r: IntRange) = r.forEach { n -> for (d in listOf("morceaux", "version-legere")) File(s, "$d/seg_%06d.mp4".format(n)).apply { parentFile!!.mkdirs(); writeText("$d $n") } }
    private fun shown(live: Boolean = false) = SessionSummary.disguised(root, SessionSummary.of(root, s, listOf("pc"), setOf(name), setOf("pc")), RecorderState.fakes.value, listOf("pc"), setOf("pc"), true,
        if (live) RecorderState.startedAt.value else null, RecorderState.counted)

    @Test fun theHiddenRecordingLooksFinished() {
        film(1..5); File(s, "manifest.json").writeText("{}"); RecorderState.startedAt.value = System.currentTimeMillis() - 10_000; RecorderState.segments.value = 5; RecorderState.beginDecoy()
        film(6..9); RecorderState.segments.value = 9 // elle continue
        shown().single().let { assertTrue(it.finished); assertEquals(5, it.segments); assertEquals(mapOf("pc" to 10), it.pending); assertTrue(it.durationMs in 9_900..10_500); assertTrue("bouton Lire, comme après un arrêt", it.playable != null); assertEquals(5, it.playPieces.size) }
        // Les morceaux montrés finissent d'arriver : « à l'abri », même si la suite attend encore.
        for (n in 1..5) for (d in listOf("morceaux", "version-legere")) UploadPlan.markDone(File(s, "$d/seg_%06d.mp4".format(n)), "pc", "")
        assertTrue(shown().single().safeEverywhere)
        // « Filmer » touché : la première reste terminée, une nouvelle est en cours.
        RecorderState.resumeFromDecoy(); film(10..11); RecorderState.segments.value = 2
        shown(live = true).let { l -> assertEquals(2, l.size); assertFalse(l[0].finished); assertEquals(2, l[0].segments); assertTrue(l[1].finished); assertEquals(5, l[1].segments) }
        RecorderState.beginDecoy(); assertEquals(listOf(2, 5), shown().map { it.segments })
        // « Effacée » sous la contrainte : l'écran le dit, les morceaux sont toujours là.
        // Les morceaux 10 et 11 manquaient encore : ce nombre reste figé, comme après un vrai retrait, même quand ils arrivent.
        val items = shown(); RecorderState.fakes.value = RecorderState.fakes.value.map { f -> f.copy(removed = items.first { it.fake == f }.missingIfRemoved()) }
        fun check() = shown().let { l -> assertEquals(listOf(mapOf("pc" to 2), mapOf("pc" to 0)), l.map { it.lost }); l.forEach { assertEquals(0L, it.localBytes); assertNull(it.playable); assertEquals(mapOf("pc" to 0), it.pending) } }
        check(); for (n in 10..11) UploadPlan.markDone(File(s, "morceaux/seg_%06d.mp4".format(n)), "pc", ""); check()
       ; assertEquals(11, File(s, "morceaux").list()!!.count { it.endsWith(".mp4") })
    }

    /** Une prise dont la caméra n'a jamais démarré ne passe pas pour une prise à l'abri. */
    /** Le lecteur vidéo affiche souvent le nom du fichier : celui d'un faux arrêt a la même forme que les autres, et ne change pas d'une fois à l'autre. */
    @Test fun theFileToPlayIsNamedLikeAnyOther() {
        val date = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.ROOT); val dir = File(root, "2026-12-21_10-00-00_abcd2345").apply { mkdirs() }; film(1..1)
        fun play(at: String): String { val x = SessionSummary.of(root, s, listOf("pc")).copy(dir = dir, startedAt = date.parse(at)); val names = (1..2).map { SessionSummary.nameToPlay(x) }.distinct(); return names.single() }
        assertEquals("2026-12-21_10-00-00_abcd2345.mp4", play("2026-12-21_10-00-00"))
        assertTrue(Regex("2026-12-21_10-04-07_[${RecorderService.NAME_END}]{8}\\.mp4").matches(play("2026-12-21_10-04-07"))); assertFalse(play("2026-12-21_10-04-07").takeLast(12) == play("2026-12-21_10-05-07").takeLast(12))
    }

    @Test fun nothingFilmedIsNotSafe() {
        File(s, "morceaux").mkdirs(); val r = SessionSummary.of(root, s, listOf("pc")); assertTrue(r.empty); assertFalse(r.safeEverywhere)
    }
}
