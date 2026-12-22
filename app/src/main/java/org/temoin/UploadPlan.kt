package org.temoin

import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Plan d'envoi : fonctions sur le système de fichiers (testées sur JVM).
 *
 * Organisation d'une prise : <prise>/<prise>.mp4[.age] (fichier complet, créé à l'arrêt),
 * <prise>/morceaux/ (pleine qualité, envoyés pendant la prise), <prise>/version-legere/,
 * et les manifestes. La prise EN COURS passe avant toutes les autres, puis de la plus récente à la plus ancienne :
 * c'est elle qui est en danger. Dans une prise : version légère, manifestes, morceaux, puis fichier complet.
 * Une fois le fichier complet CONFIRMÉ par une destination, les morceaux de la MÊME caméra deviennent
 * inutiles pour elle et ne sont plus envoyés. Avant cette confirmation, les morceaux font foi.
 *
 * Une destination qui assemble elle-même (logiciel d'ordinateur) ne reçoit que les morceaux et les
 * manifestes : le fichier complet serait envoyé en double, ce qui compte en 4G.
 */
object UploadPlan {
    private const val LIGHT_DIR = "version-legere"
    private const val SEG_DIR = "morceaux"
    /** Présent dans version-legere/ quand cette version s'est arrêtée avant la fin : contient le numéro du dernier morceau qu'elle couvre. */
    const val LIGHT_ENDED = "arretee"

    private fun isMedia(f: File, encrypt: Boolean) = (f.name.endsWith(".mp4.age") || (!encrypt && f.name.endsWith(".mp4"))) && f.isFile
    fun stamp(f: File) = "${f.lastModified()}:${f.length()}"
    private fun mark(f: File, id: String) = File(f.parentFile, f.name + ".ok-" + id)

    /** Marqueurs qui n'ont pas pu être écrits (mémoire du téléphone pleine) : l'envoi a bien eu lieu, il ne doit pas être refait en boucle. */
    private val unsaved = ConcurrentHashMap<String, String>()
    private fun done(f: File, id: String) = mark(f, id).let { unsaved.containsKey(it.path) || it.exists() }

    /** Note que [f] est reçu par [id]. Faux si le marqueur n'a pas pu être écrit (retenu en mémoire, réécrit par [saveMarks]). */
    fun markDone(f: File, id: String, before: String): Boolean {
        val m = mark(f, id); val text = if (f.name.endsWith(".json") || f.name.endsWith(".tsr")) before else ""
        return try { m.writeText(text); unsaved.remove(m.path); true } catch (e: IOException) { unsaved[m.path] = text; false }
    }

    /** Écrit les marqueurs restés en mémoire ; vrai s'il n'en reste aucun. */
    fun saveMarks(): Boolean {
        for ((path, text) in unsaved) {
            val f = File(path)
            if (f.parentFile?.isDirectory != true || runCatching { f.writeText(text) }.isSuccess) unsaved.remove(path, text)
        }
        return unsaved.isEmpty()
    }

    /** La destination [id] n'est plus le même appareil (nouvel ordinateur, autre NAS) : elle n'a encore rien reçu. */
    fun forget(root: File, id: String) {
        unsaved.keys.removeIf { it.endsWith(".ok-$id") }
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".ok-$id") }.toList().forEach { it.delete() }
        settled.clear()
    }

    /** Marqueurs d'un fichier dont le nom change (chiffrement après coup) : il ne doit pas être envoyé une seconde fois. */
    fun moveMarks(from: File, to: File) {
        from.parentFile?.listFiles { m -> m.name.startsWith(from.name + ".ok-") }.orEmpty().forEach { m -> m.renameTo(File(m.parentFile, to.name + m.name.removePrefix(from.name))) }
        unsaved.keys.filter { it.startsWith(from.path + ".ok-") }.forEach { k -> unsaved.remove(k)?.let { unsaved[to.path + k.removePrefix(from.path)] = it } }
    }
    fun marked(f: File, id: String) = done(f, id)

    /** Morceaux en pleine qualité que [id] n'aurait jamais si les vidéos de la prise étaient retirées maintenant (ce que [lost] dirait ensuite). */
    fun wouldLose(session: File, id: String, among: (File) -> Boolean = { true }): Int = listOf("morceaux" to false, "morceaux-avant" to true).sumOf { (sub, front) ->
        if (covered(session, id, front)) 0 else media(File(session, sub), false).count { among(it) && !done(it, id) }
    }

    /**
     * Manifeste à (re)envoyer ; pendant la prise en cours ([throttle]), au plus toutes les 30 s, puis de moins en moins souvent
     * quand il grossit (2 Ko/s en moyenne) : sinon une prise de 3 h coûterait autant de données en manifestes qu'en vidéo légère.
     */
    private fun manifestDirty(m: File, id: String, throttle: Boolean = false): Boolean {
        val ok = mark(m, id); val text = unsaved[ok.path] ?: runCatching { ok.readText() }.getOrNull() ?: return true // absent, ou effacé à l'instant (ordinateur remplacé)
        return text != stamp(m) && (!throttle || System.currentTimeMillis() - ok.lastModified() > maxOf(30_000L, m.length() / 2))
    }
    private fun media(dir: File, encrypt: Boolean) = dir.listFiles().orEmpty().filter { isMedia(it, encrypt) }.sortedBy { it.name }
    private fun manifests(dir: File) = dir.listFiles { f -> f.name.startsWith("manifest") && (f.name.endsWith(".json") || f.name.endsWith(".tsr")) && f.isFile }.orEmpty().sortedBy { it.name }

    // "light" : versions 0.2.0 à 0.2.3
    private fun lightDir(s: File) = File(s, LIGHT_DIR).takeIf { it.exists() } ?: File(s, "light")
    /** morceaux/ (caméra principale) et morceaux-avant/ (double caméra) */
    private fun segDirs(s: File) = s.listFiles { f -> f.isDirectory && f.name.startsWith(SEG_DIR) }.orEmpty().sortedBy { it.name }
    /** Gros fichier (morceau HD ou fichier complet), par opposition à la version légère et aux manifestes. */
    fun big(root: File, f: File) = f.parentFile?.name.orEmpty().startsWith(SEG_DIR) || isComplete(root, f)

    fun isComplete(root: File, f: File) = f.parentFile?.parentFile == root && (f.name.endsWith(".mp4") || f.name.endsWith(".mp4.age"))
    private fun isFront(session: File, completeName: String) = completeName.startsWith(session.name + "-avant")

    /**
     * Vrai si [id] a reçu le fichier complet de cette caméra, en entier. La partie 1 est publiée en DERNIER (RecorderService) :
     * sa présence prouve que toutes les autres parties l'ont été. Se fonde aussi sur les marqueurs, qui restent quand la vidéo a quitté le téléphone.
     */
    fun covered(session: File, id: String, front: Boolean): Boolean {
        val names = session.list().orEmpty().filter { ".mp4" in it && !it.startsWith(".") && !it.endsWith(".part") }
            .map { it.substringBefore(".ok-") }.filter { isFront(session, it) == front }.distinct()
        return names.isNotEmpty() && names.all { done(File(session, it), id) } && names.any { "-partie" !in it || "-partie1.mp4" in it }
    }

    private fun number(f: File) = f.name.removePrefix("seg_").substringBefore('.').toIntOrNull() ?: Int.MAX_VALUE

    /** Prises où il ne reste rien à envoyer, avec leur état à ce moment-là : inutile de relire des milliers de fichiers à chaque nouveau morceau. */
    private val settled = ConcurrentHashMap<String, Long>()

    /** Empreinte de l'état d'une prise (dates des dossiers et des manifestes) ; 0 si elle vient de changer, donc pas encore fiable. */
    private fun state(s: File): Long {
        var newest = s.lastModified(); var h = newest
        for (f in s.listFiles().orEmpty()) {
            val dir = f.isDirectory
            if (!dir && !f.name.startsWith("manifest")) continue
            val t = f.lastModified(); newest = maxOf(newest, t); h = h * 31 + t + f.name.hashCode()
            if (dir) manifests(f).forEach { m -> val u = m.lastModified(); newest = maxOf(newest, u); h = h * 31 + u }
        }
        return if (System.currentTimeMillis() - newest < 3_000) 0 else h
    }

    /**
     * Fichiers à envoyer à [id], dans l'ordre. [enough] : s'arrêter dès qu'il y en a assez pour une voie d'envoi ([big] : les gros fichiers),
     * sans relire toutes les anciennes prises : avec 45 h en attente, un cœur du téléphone y passait pendant qu'il filmait.
     */
    fun pending(root: File, id: String, metered: Boolean, fullOnMobile: Boolean, encrypt: Boolean = false, live: String? = null, assembling: Boolean = false,
                big: Boolean = false, enough: Int = Int.MAX_VALUE): List<File> {
        val sessions = root.listFiles { f -> f.isDirectory }.orEmpty().sortedWith(compareByDescending<File> { it.name == live }.thenByDescending { it.name })
        val small = ArrayList<File>(); val full = ArrayList<File>(); val whole = ArrayList<File>()
        for (s in sessions) {
            if ((if (big) full.size else small.size) >= enough) break
            val key = "${s.path}|$id|$encrypt|$assembling"; val state = if (s.name == live) 0L else state(s)
            if (state != 0L && settled[key] == state) continue
            val before = small.size + full.size + whole.size
            val lightDir = lightDir(s)
            val complete = if (assembling) emptyList() else media(s, encrypt)
            val mainDone = !assembling && covered(s, id, front = false); val frontDone = !assembling && covered(s, id, front = true)
            val meta = listOf(s, lightDir).flatMap { manifests(it) }.filter { manifestDirty(it, id, throttle = s.name == live) }
            // Toujours envoyée en entier (environ 7 % de données en plus) : elle comble les morceaux HD jamais arrivés si le téléphone est détruit.
            val light = if (mainDone) emptyList() else media(lightDir, encrypt).filter { !done(it, id) }
            // Prise en cours : le manifeste (rare, une fois par 30 s) passe devant. Sinon, sur un réseau un peu trop lent pour la version
            // légère, il n'arriverait jamais, et avec lui les empreintes qui prouvent que rien n'a été retiré.
            small += if (s.name == live) meta + light else light + meta
            // Les gros fichiers attendent le Wi-Fi seulement si une version légère a été produite pour cette prise
            // (on regarde le dossier, pas les fichiers : ils peuvent avoir été supprimés après envoi), et seulement pour ce qu'elle couvre.
            val hold = metered && !fullOnMobile && lightDir.isDirectory && File(lightDir, "manifest.json").exists()
            val lightUntil = if (hold) File(lightDir, LIGHT_ENDED).let { if (it.exists()) it.readText().trim().toIntOrNull() ?: 0 else Int.MAX_VALUE } else -1
            var held = 0
            fun keep(l: List<File>, into: MutableList<File>, waits: (File) -> Boolean) { for (f in l) if (waits(f)) held++ else into += f }
            for (d in segDirs(s)) if (!(if (d.name == SEG_DIR) mainDone else frontDone)) keep(media(d, encrypt).filter { !done(it, id) }, full) { hold && number(it) <= lightUntil }
            keep(complete.filter { !done(it, id) }, whole) { hold }
            if (state != 0L && held == 0 && small.size + full.size + whole.size == before) settled[key] = state
        }
        return small + full + whole
    }

    /**
     * Vidéos d'une prise dont plus AUCUNE destination n'a besoin : elles peuvent quitter le téléphone (réglage).
     * [dests] : identifiant, et vrai si la destination assemble elle-même les morceaux.
     */
    fun deletable(session: File, dests: List<Pair<String, Boolean>>): List<File> {
        if (dests.isEmpty()) return emptyList()
        val out = ArrayList<File>()
        for (front in listOf(false, true)) {
            val complete = media(session, false).filter { isFront(session, it.name) == front }
            val segs = segDirs(session).filter { (it.name != SEG_DIR) == front }.flatMap { media(it, false) }
            val light = if (front) emptyList() else media(lightDir(session), false)
            fun needed(f: File, id: String, assembling: Boolean): Boolean = when {
                f in complete -> if (assembling) !segs.all { done(it, id) } else !done(f, id)
                done(f, id) -> false
                else -> assembling || !covered(session, id, front)
            }
            out += (complete + segs + light).filter { f -> dests.none { (id, asm) -> needed(f, id, asm) } }
        }
        return out
    }

    /**
     * Morceaux inscrits au manifeste qui ne sont plus sur le téléphone et que [id] n'a jamais reçus (vidéos retirées trop tôt) :
     * l'historique ne doit pas prétendre qu'ils sont à l'abri. [files] : chemins « morceaux/seg_000001.mp4 » du manifeste.
     */
    fun lost(session: File, id: String, files: List<String>, assembling: Boolean = false): Int {
        if (files.isEmpty()) return 0
        // Fichier complet reçu, ou encore sur le téléphone et donc en attente d'envoi : il contient tous les morceaux.
        val whole = if (assembling) emptyList() else media(session, false)
        val main = covered(session, id, front = false) || whole.any { !isFront(session, it.name) }
        val frontDone = covered(session, id, front = true) || whole.any { isFront(session, it.name) }
        val names = HashMap<String, Set<String>>()
        return files.count { rel ->
            val dir = rel.substringBeforeLast('/', ""); val name = rel.substringAfterLast('/')
            if (if (dir == SEG_DIR || dir.isEmpty()) main else frontDone) return@count false
            val there = names.getOrPut(dir) { File(session, dir).list().orEmpty().toHashSet() }
            listOf(name, "$name.age").none { it in there || "$it.ok-$id" in there }
        }
    }
}
