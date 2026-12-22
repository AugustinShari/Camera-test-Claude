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

    @Test fun onlyHdPiecesAndTheCompleteFileAreLarge() {
        val root = tree(finished = true); File(root, "$S/morceaux-avant").mkdirs(); File(root, "$S/morceaux-avant/seg_000001.mp4.age").writeText("f")
        val (big, small) = UploadPlan.pending(root, "webdav", false, false).partition { UploadPlan.big(root, it) }
        assertEquals(setOf("morceaux/seg_000001.mp4.age", "morceaux/seg_000002.mp4.age", "morceaux-avant/seg_000001.mp4.age", "$S.mp4.age"), names(root, big).toSet())
        assertEquals(setOf("version-legere/seg_000001.mp4.age", "version-legere/seg_000002.mp4.age", "manifest.json", "version-legere/manifest.json"), names(root, small).toSet())
    }

    // ---- Plusieurs prises, téléphone en danger : le plus utile d'abord

    @Test fun theNewestRecordingGoesFirst() {
        val root = createTempDir(); val live = "2026-12-22_08-00-00"
        for (n in listOf("2026-12-20_10-00-00", S, live)) listOf("manifest.json", "version-legere/manifest.json", "version-legere/seg_000001.mp4", "morceaux/seg_000001.mp4").forEach { File(root, "$n/$it").apply { parentFile!!.mkdirs(); writeText("x") } }
        fun order(live: String?) = UploadPlan.pending(root, "pc", false, true, live = live).map { it.relativeTo(root).invariantSeparatorsPath }
        val l = order(live)
        assertEquals(listOf(live, S, "2026-12-20_10-00-00"), l.filter { it.endsWith("version-legere/seg_000001.mp4") }.map { it.substringBefore('/') })
        assertEquals("manifeste de la prise en cours en tout premier", "$live/manifest.json", l.first())
        assertEquals("aucun gros fichier avant la dernière version légère", true, l.indexOfFirst { "/morceaux/" in it } > l.indexOfLast { "version-legere" in it })
        assertEquals("la prise en cours passe devant même si une autre porte une date plus récente", S, order(S).first().substringBefore('/'))
    }

    /** En 4G, la pleine qualité attend le Wi-Fi seulement tant que la version légère couvre la prise. */
    @Test fun whenTheLightVersionStopsTheFullOneTakesOverOnMobileData() {
        val root = tree(); File(root, "$S/morceaux/seg_000003.mp4.age").writeText("x")
        fun full() = names(root, UploadPlan.pending(root, "pc", metered = true, fullOnMobile = false)).filter { it.startsWith("morceaux") }
        assertEquals(emptyList<String>(), full())
        File(root, "$S/version-legere/${UploadPlan.LIGHT_ENDED}").writeText("1")
        assertEquals(listOf("morceaux/seg_000002.mp4.age", "morceaux/seg_000003.mp4.age"), full())
    }

    // ---- « À l'abri » doit être vrai

    @Test fun aCompleteFileOnlyCoversItsOwnCamera() {
        val root = tree(finished = true); val s = File(root, S)
        File(s, "morceaux-avant").mkdirs(); File(s, "morceaux-avant/seg_000001.mp4.age").writeText("f")
        UploadPlan.markDone(File(s, "$S.mp4.age"), "webdav", "")
        assertEquals(listOf("morceaux-avant/seg_000001.mp4.age"), names(root, UploadPlan.pending(root, "webdav", false, true)).filter { it.endsWith(".age") })
        assertEquals(false, File(s, "morceaux-avant/seg_000001.mp4.age") in UploadPlan.deletable(s, listOf("webdav" to false)))
    }

    @Test fun onePartIsNotTheWholeRecording() {
        val root = tree(); val s = File(root, S)
        val p2 = File(s, "$S-partie2.mp4.age").apply { writeText("b") }; UploadPlan.markDone(p2, "webdav", "")
        assertEquals("partie 2 seule (app coupée pendant la publication)", false, UploadPlan.covered(s, "webdav", front = false))
        val p1 = File(s, "$S-partie1.mp4.age").apply { writeText("a") }
        assertEquals("partie 1 pas encore reçue", false, UploadPlan.covered(s, "webdav", false))
        UploadPlan.markDone(p1, "webdav", ""); assertEquals(true, UploadPlan.covered(s, "webdav", false))
        p1.delete(); p2.delete(); assertEquals("retirées du téléphone, toujours reçues", true, UploadPlan.covered(s, "webdav", false))
    }

    @Test fun aReplacedComputerReceivesEverythingAgain() {
        val root = tree(finished = true); val dests = listOf("webdav", "pc")
        for (d in dests) UploadPlan.pending(root, d, false, true).forEach { UploadPlan.markDone(it, d, UploadPlan.stamp(it)) }
        assertEquals(0, UploadPlan.pending(root, "pc", false, true).size)
        UploadPlan.forget(root, "pc")
        assertEquals(7, UploadPlan.pending(root, "pc", false, true).size); assertEquals(0, UploadPlan.pending(root, "webdav", false, true).size)
        // Empreinte du certificat connue des deux côtés : elle seule décide. Sinon, l'adresse.
        assertEquals(true, Destination.sameServer("AA:BB|192.168.1.5", "aa:bb|100.64.0.2")); assertEquals(false, Destination.sameServer("AA:BB|192.168.1.5", "CC:DD|192.168.1.5"))
        assertEquals(true, Destination.sameServer("|nas.local", "AA|nas.local")); assertEquals(false, Destination.sameServer("|s3.fr/a", "|s3.fr/b"))
    }

    @Test fun historyTellsWhatWasRemovedTooEarly() {
        val root = tree(); val s = File(root, S); val files = listOf("morceaux/seg_000001.mp4", "morceaux/seg_000002.mp4", "morceaux/seg_000003.mp4")
        UploadPlan.markDone(File(s, "morceaux/seg_000001.mp4.age"), "pc", ""); File(s, "morceaux/seg_000001.mp4.age").delete()
        assertEquals("le 1 est reçu, le 2 est encore là, le 3 a disparu", 1, UploadPlan.lost(s, "pc", files))
        File(s, "$S.mp4.age").writeText("complet"); assertEquals("le fichier complet, encore là, contient tout", 0, UploadPlan.lost(s, "webdav", files))
        assertEquals("mais l'ordinateur ne le reçoit pas", 1, UploadPlan.lost(s, "pc", files, assembling = true))
    }

    /** Mémoire du téléphone pleine : une vidéo reçue ne doit pas être renvoyée en boucle parce que son marqueur n'a pas pu être écrit. */
    @Test fun aMarkerThatCannotBeWrittenIsKeptInMemory() {
        val root = tree(); val f = File(root, "$S/morceaux/" + "x".repeat(242) + ".mp4").apply { writeText("v") } // nom trop long avec « .ok-pc… »
        assertEquals(false, UploadPlan.markDone(f, "pc-du-bureau", "")); assertEquals(true, UploadPlan.marked(f, "pc-du-bureau"))
        assertEquals(false, UploadPlan.saveMarks()); f.parentFile!!.deleteRecursively(); assertEquals(true, UploadPlan.saveMarks())
    }

    @Test fun httpErrorsClassified() {
        assertEquals(true, HttpException(404, "x").permanent); assertEquals(true, HttpException(413, "x").permanent)
        assertEquals(false, HttpException(401, "x").permanent); assertEquals(false, HttpException(429, "x").permanent)
        assertEquals(false, HttpException(503, "x").permanent)
    }

    @Test fun computerThatAssemblesDoesNotReceiveTheCompleteFile() {
        val root = tree(finished = true)
        val l = names(root, UploadPlan.pending(root, "pc", false, false, assembling = true))
        assertEquals(false, l.contains("$S.mp4.age"))                       // il l'assemble lui-même : pas d'envoi en double
        assertEquals(true, l.contains("morceaux/seg_000001.mp4.age"))
        assertEquals(true, names(root, UploadPlan.pending(root, "webdav", false, false)).contains("$S.mp4.age"))
    }

    @Test fun lightVersionIsAlwaysSentInFull() {
        val root = tree()
        UploadPlan.markDone(File(root, "$S/morceaux/seg_000001.mp4.age"), "pc", "")
        val l = names(root, UploadPlan.pending(root, "pc", false, false))
        assertEquals(true, l.contains("version-legere/seg_000001.mp4.age")); assertEquals(true, l.contains("version-legere/seg_000002.mp4.age"))
    }

    @Test fun videosLeaveThePhoneOnlyWhenNobodyNeedsThem() {
        val root = tree(finished = true); val s = File(root, S)
        val dests = listOf("webdav" to false, "pc" to true)
        fun done(rel: String, id: String) = UploadPlan.markDone(File(s, rel), id, "")
        fun left() = UploadPlan.deletable(s, dests).map { it.relativeTo(s).invariantSeparatorsPath }.toSet()
        assertEquals(emptySet<String>(), left())
        // Le NAS a le fichier complet : il n'a plus besoin des morceaux, mais l'ordinateur, si.
        done("$S.mp4.age", "webdav")
        assertEquals(emptySet<String>(), left())
        done("morceaux/seg_000001.mp4.age", "pc")
        assertEquals(setOf("morceaux/seg_000001.mp4.age"), left())
        done("morceaux/seg_000002.mp4.age", "pc")                          // tous les morceaux HD : l'ordinateur peut assembler
        assertEquals(setOf("morceaux/seg_000001.mp4.age", "morceaux/seg_000002.mp4.age", "$S.mp4.age"), left())
        done("version-legere/seg_000001.mp4.age", "pc"); done("version-legere/seg_000002.mp4.age", "pc")
        assertEquals(5, left().size)                                       // tout est à l'abri des deux côtés
        assertEquals(0, UploadPlan.deletable(s, emptyList()).size)          // aucune destination : on ne supprime jamais rien
    }

    /** HD et version légère : coupes aux mêmes instants, sans dérive, même si les images clés n'arrivent pas à la même cadence. */
    @Test fun fullAndLightAreCutAtTheSameMoments() {
        fun cuts(keyEveryMs: Double, segS: Int): List<Double> {
            val seg = segS * 1_000_000L; val out = arrayListOf(0.0); var next = SegmentMuxer.cutAfter(0, seg)
            for (k in 1..5000) { val t = (k * keyEveryMs * 1000).toLong(); if (t >= next) { out += t / 1e6; next = SegmentMuxer.cutAfter(t, seg) } }
            return out
        }
        for (seg in 2..6) { val a = cuts(1000.0, seg); val b = cuts(1133.0, seg)
            for (i in 0 until minOf(a.size, b.size)) assertEquals("coupe $i, morceaux de $seg s", a[i], b[i], 1.2) }
    }
}
