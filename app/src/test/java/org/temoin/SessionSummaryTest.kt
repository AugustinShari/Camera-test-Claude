package org.temoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SessionSummaryTest {
    private val S = "2026-12-21_10-00-00"
    private fun session(): File {
        val root = createTempDir()
        val s = File(root, S).apply { mkdirs() }
        File(s, "morceaux").mkdirs()
        listOf("seg_000001.mp4.age", "seg_000002.mp4.age").forEach { File(s, "morceaux/$it").writeText("x".repeat(100)) }
        File(s, "$S.mp4.age").writeText("y".repeat(300))
        File(s, "manifest.json").writeText("""{"encrypted":"age v1","segments":[{"durationMs":5000},{"durationMs":4800}],"complete":[{"durationMs":9900}]}""")
        File(s, "manifest.tsr").writeText("t")
        File(root, "autre-dossier-du-telephone.txt").writeText("ne doit jamais être touché")
        return root
    }

    @Test fun summaryAndPerDestinationState() {
        val root = session()
        val sum = SessionSummary.of(root, File(root, S), listOf("webdav", "pc"), encrypt = true, recordingNow = null)
        assertEquals(9900, sum.durationMs); assertEquals(2, sum.segments)
        assertTrue(sum.encrypted); assertTrue(sum.timestamped); assertTrue(sum.finished)
        assertEquals(500, sum.localBytes)
        assertTrue(sum.pending.getValue("webdav") > 0)
        assertFalse(sum.safeEverywhere)
        // Le NAS confirme le fichier complet : à l'abri pour lui, toujours en attente pour l'ordinateur.
        UploadPlan.markDone(File(root, "$S/$S.mp4.age"), "webdav", "")
        val after = SessionSummary.of(root, File(root, S), listOf("webdav", "pc"), encrypt = true, recordingNow = null)
        assertEquals(0, after.pending.getValue("webdav")); assertTrue(after.pending.getValue("pc") > 0)
    }

    @Test fun deletingTouchesOnlyThisSessionsVideos() {
        val root = session()
        val sum = SessionSummary.of(root, File(root, S), listOf("webdav"), encrypt = true, recordingNow = null)
        assertEquals(3, SessionSummary.deleteLocalVideos(sum))
        assertTrue(File(root, "$S/manifest.json").exists())               // historique conservé
        assertTrue(File(root, "autre-dossier-du-telephone.txt").exists()) // rien d'autre n'est touché
        val after = SessionSummary.of(root, File(root, S), listOf("webdav"), encrypt = true, recordingNow = null)
        assertEquals(0, after.localBytes); assertEquals(9900, after.durationMs)
    }

    @Test fun currentRecordingIsFlagged() {
        val root = session()
        assertFalse(SessionSummary.of(root, File(root, S), emptyList(), true, recordingNow = S).finished)
    }
}
