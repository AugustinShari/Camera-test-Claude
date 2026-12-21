package org.temoin

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class UploadPlanTest {
    private fun tree(): File {
        val root = createTempDir()
        val s = File(root, "2026-12-21_10-00-00").apply { mkdirs() }
        File(s, "light").mkdirs()
        listOf("seg_000001.mp4.age", "seg_000002.mp4.age", "manifest.json").forEach { File(s, it).writeText("x") }
        listOf("seg_000001.mp4.age", "seg_000002.mp4.age").forEach { File(s, "light/$it").writeText("y") }
        File(s, "seg_000003.mp4.part").writeText("en cours") // jamais envoyé
        return root
    }
    private fun names(root: File, l: List<File>) = l.map { it.relativeTo(root).invariantSeparatorsPath.substringAfter('/') }

    @Test fun lightFirstThenManifestThenFull() {
        val root = tree()
        assertEquals(listOf("light/seg_000001.mp4.age", "light/seg_000002.mp4.age", "manifest.json", "seg_000001.mp4.age", "seg_000002.mp4.age"),
            names(root, UploadPlan.pending(root, "webdav", metered = false, fullOnMobile = false)))
    }

    @Test fun fullWaitsForWifiOnMobileData() {
        val root = tree()
        assertEquals(listOf("light/seg_000001.mp4.age", "light/seg_000002.mp4.age", "manifest.json"),
            names(root, UploadPlan.pending(root, "webdav", metered = true, fullOnMobile = false)))
    }

    @Test fun destinationsAreIndependentAndManifestReuploadedWhenChanged() {
        val root = tree()
        val all = UploadPlan.pending(root, "webdav", false, false)
        all.forEach { UploadPlan.markDone(it, "webdav", UploadPlan.stamp(it)) }
        assertEquals(0, UploadPlan.pending(root, "webdav", false, false).size)
        assertEquals(5, UploadPlan.pending(root, "s3", false, false).size)
        val m = all.first { it.name == "manifest.json" }
        m.writeText("segment ajouté"); m.setLastModified(m.lastModified() + 5000)
        assertEquals(listOf("manifest.json"), names(root, UploadPlan.pending(root, "webdav", false, false)))
    }

    @Test fun withoutLightVersionFullIsSentOnMobileData() {
        val root = tree()
        File(root, "2026-12-21_10-00-00/light").deleteRecursively()
        assertEquals(3, UploadPlan.pending(root, "webdav", metered = true, fullOnMobile = false).size)
    }
}
