package org.temoin

import java.io.File

/** Test de charge manuel : assemble N morceaux (répétés) pour simuler un très long enregistrement. */
fun main(a: Array<String>) {
    val seg = File(a[0]).listFiles()!!.sortedBy { it.name }; val n = a[1].toInt(); val t0 = System.nanoTime()
    val r = Mp4Join.join((0 until n).map { Mp4Join.Piece(seg[it % seg.size]) }, File(a[2]))
    val mb = File(a[2]).length() / 1e6; val s = (System.nanoTime() - t0) / 1e9
    println("morceaux=$n fichiers=${r.size} taille=${"%.0f".format(mb)}Mo durée=${r[0].durationMs / 1000}s temps=${"%.1f".format(s)}s débit=${"%.0f".format(mb / s)}Mo/s mémoire=${(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1_000_000}Mo")
}
