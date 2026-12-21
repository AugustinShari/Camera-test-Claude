package org.temoin

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class UploadPlanTest {
    private val S = "2026-12-21_10-00-00"
    private fun tree(finished: Boolean = false): File {
        val root = createTempDir()
        val s = File(root, S).apply { mkdirs() }
        File(s, "morceaux").mkdirs(); File(s, "version-legere").mkdirs()
        listOf("seg_000001.mp4.age", "seg_000002.mp4.age").forEach { File(s, "morceaux/$it").writeText("x") }
        listOf("seg_000001.mp4.age", "seg_000002.mp4.age").forEach { File(s, "version-legere/$it").writeText("y") }
        File(s, "manifest.json").writeText("m")
        File(s, "version-legere/manifest.json").writeText("l")
        File(s, "morceaux/seg_000003.mp4.part").writeText("en cours")   // jamais envoyé
        File(s, ".video-complete.part").writeText("en cours")            // jamais envoyé
        if (finished) File(s, "$S.mp4.age").writeText("complet")
        return root
    }
    private fun names(root: File, l: List<File>) = l.map { it.relativeTo(File(root, S)).invariantSeparatorsPath }

    @Test fun duringRecordingLightThenManifestThenSegments() {
        val root = tree()
        assertEquals(listOf("version-legere/seg_000001.mp4.age", "version-legere/seg_000002.mp4.age", "manifest.json", "version-legere/manifest.json",
            "morceaux/seg_000001.mp4.age", "morceaux/seg_000002.mp4.age"),
            names(root, UploadPlan.pending(root, "webdav", metered = false, fullOnMobile = false)))
    }

    @Test fun finishedSessionSendsSegmentsThenCompleteFile() {
        val root = tree(finished = true)
        assertEquals(listOf("version-legere/seg_000001.mp4.age", "version-legere/seg_000002.mp4.age", "manifest.json", "version-legere/manifest.json",
            "morceaux/seg_000001.mp4.age", "morceaux/seg_000002.mp4.age", "$S.mp4.age"),
            names(root, UploadPlan.pending(root, "webdav", false, false)))
    }

    @Test fun plaintextNeverSentWhileEncryptionActive() {
        val root = tree()
        File(root, "$S/morceaux/seg_000004.mp4").writeText("en clair, pas encore chiffré")
        val l = names(root, UploadPlan.pending(root, "webdav", false, false, encrypt = true))
        assertEquals(false, l.any { it.endsWith(".mp4") })
        assertEquals(true, names(root, UploadPlan.pending(root, "webdav", false, false, encrypt = false)).contains("morceaux/seg_000004.mp4"))
    }

    @Test fun mobileHoldSurvivesDeletionOfSentLightFiles() {
        val root = tree()
        File(root, "$S/version-legere").listFiles()!!.filter { it.name.endsWith(".age") }.forEach { it.delete() }
        assertEquals(listOf("manifest.json", "version-legere/manifest.json"), names(root, UploadPlan.pending(root, "webdav", metered = true, fullOnMobile = false)))
    }

    @Test fun onceCompleteConfirmedNothingElseExceptChangedManifests() {
        val root = tree(finished = true)
        val c = File(root, "$S/$S.mp4.age"); UploadPlan.markDone(c, "webdav", "")
        assertEquals(listOf("manifest.json", "version-legere/manifest.json"), names(root, UploadPlan.pending(root, "webdav", false, false)))
        assertEquals(7, UploadPlan.pending(root, "s3", false, false).size) // destinations indépendantes
    }

    @Test fun bigFilesWaitForWifiOnMobileData() {
        val root = tree(finished = true)
        assertEquals(listOf("version-legere/seg_000001.mp4.age", "version-legere/seg_000002.mp4.age", "manifest.json", "version-legere/manifest.json"),
            names(root, UploadPlan.pending(root, "webdav", metered = true, fullOnMobile = false)))
    }

    @Test fun withoutLightVersionSegmentsGoOnMobileData() {
        val root = tree()
        File(root, "$S/version-legere").deleteRecursively()
        assertEquals(3, UploadPlan.pending(root, "webdav", metered = true, fullOnMobile = false).size)
    }

    @Test fun manifestReuploadedWhenChanged() {
        val root = tree()
        UploadPlan.pending(root, "webdav", false, false).forEach { UploadPlan.markDone(it, "webdav", UploadPlan.stamp(it)) }
        assertEquals(0, UploadPlan.pending(root, "webdav", false, false).size)
        val m = File(root, "$S/manifest.json"); m.writeText("segment ajouté"); m.setLastModified(m.lastModified() + 5000)
        assertEquals(listOf("manifest.json"), names(root, UploadPlan.pending(root, "webdav", false, false)))
    }

    @Test fun dualCameraFoldersAndManifestsAreSent() {
        val root = tree()
        val s = File(root, S)
        File(s, "morceaux-avant").mkdirs(); File(s, "morceaux-avant/seg_000001.mp4.age").writeText("f")
        File(s, "manifest-avant.json").writeText("fa"); File(s, "manifest-avant.tsr").writeText("ts")
        val l = names(root, UploadPlan.pending(root, "webdav", false, false))
        assertEquals(true, l.containsAll(listOf("morceaux-avant/seg_000001.mp4.age", "manifest-avant.json", "manifest-avant.tsr")))
        assertEquals(true, l.indexOf("manifest-avant.json") < l.indexOf("morceaux/seg_000001.mp4.age"))
    }

    @Test fun liveManifestIsThrottledButSentAtOnceAfterStop() {
        val root = tree()
        UploadPlan.pending(root, "webdav", false, false).forEach { UploadPlan.markDone(it, "webdav", UploadPlan.stamp(it)) }
        val m = File(root, "$S/manifest.json"); m.writeText("nouveau segment"); m.setLastModified(m.lastModified() + 5000)
        assertEquals(0, UploadPlan.pending(root, "webdav", false, false, live = S).size)       // prise en cours : pas plus d'une fois par 30 s
        assertEquals(listOf("manifest.json"), names(root, UploadPlan.pending(root, "webdav", false, false))) // prise arrêtée : tout de suite
    }

    @Test fun httpErrorsClassified() {
        assertEquals(true, HttpException(404, "x").permanent); assertEquals(true, HttpException(413, "x").permanent)
        assertEquals(false, HttpException(401, "x").permanent); assertEquals(false, HttpException(429, "x").permanent)
        assertEquals(false, HttpException(503, "x").permanent)
    }
}
