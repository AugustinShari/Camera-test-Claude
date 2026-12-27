package org.temoin.envoi

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import java.io.File

/** Une prise et sa copie légère, inventées, et ce que l'envoi en fait. Commun aux essais de l'étape 4. */
abstract class Filming {
    @get:Rule val tmp = TemporaryFolder()
    protected var clock = 1_000_000L
    protected var allowed = Allowed.ALL
    /** Dans la rue, avec le choix d'origine : la haute qualité attend le Wi-Fi. */
    protected var mobile
        get() = allowed != Allowed.ALL
        set(on) { allowed = if (on) Allowed.LIGHT_ONLY else Allowed.ALL }
    protected val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) = Unit
    }
    protected val outbox by lazy { Outbox(tmp.root, "pc", journal, { allowed }) { clock } }
    protected val take = "2026-12-26_10-00-00_abcdefgh"
    protected val dir by lazy { File(tmp.root, take) }
    protected val lightDir by lazy { File(dir, Names.LIGHT_DIR).apply { mkdirs() } }
    protected val light by lazy { Manifest.begin(lightDir, "Témoin", journal) { clock } }
    protected val high by lazy {
        File(dir, Names.PIECES_DIR).mkdirs()
        light
        Manifest.begin(dir, "Témoin", journal) { clock }
    }
    protected val last = Arrival.entries.associateWith { 0 }.toMutableMap()

    /** Filme ces secondes, par morceaux de deux, dans les listes choisies. */
    protected fun film(seconds: IntRange, full: Boolean = true, small: Boolean = true) {
        for (s in seconds step 2) {
            fun add(list: Manifest, folder: File) {
                val f = File(folder, Names.piece(list.pieces().size + 1)).apply { writeBytes(ByteArray(100)) }
                list.add(f, s * 1_000_000L, 1_967_000L)
            }
            if (small) add(light, lightDir)
            if (full) add(high, File(dir, Names.PIECES_DIR))
        }
    }

    /** Tout ce qui part maintenant : « L1 » copie légère, « H1 » haute qualité, « l » et « h » leurs listes. */
    protected fun sent(most: Int = 100): String = generateSequence {
        outbox.next()?.let { p ->
            outbox.answered(p, Answer.Kept).let { last[it] = last.getValue(it) + 1 }
            val number = p.name.filter(Char::isDigit).trimStart('0').removeSuffix("4")
            val list = p.name.endsWith(Manifest.NAME)
            val small = p.name.startsWith(Names.LIGHT_DIR)
            if (list) (if (small) "l" else "h") else (if (small) "L" else "H") + number
        }
    }.take(most).joinToString(" ")

    protected fun safe() = outbox.safe()!!.second / 1000
    protected fun follow() = outbox.follow(dir, high, light)
    protected fun finish() {
        light.finish()
        high.finish()
    }
}
