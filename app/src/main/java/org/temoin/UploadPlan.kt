package org.temoin

import java.io.File

/**
 * Plan d'envoi : fonctions pures sur le système de fichiers (testées sur JVM).
 *
 * Organisation d'une prise : <prise>/<prise>.mp4[.age] (fichier complet, créé à l'arrêt),
 * <prise>/morceaux/ (pleine qualité, envoyés pendant la prise), <prise>/version-legere/,
 * et les manifestes. Ordre : version légère, manifestes, morceaux, puis fichier complet.
 * Une fois le fichier complet CONFIRMÉ par une destination, ce qui reste de la prise devient
 * inutile pour elle et n'est plus envoyé. Avant cette confirmation, les morceaux font foi.
 *
 * Une destination qui assemble elle-même (logiciel d'ordinateur) ne reçoit que les morceaux et les
 * manifestes : le fichier complet serait envoyé en double, ce qui compte en 4G.
 */
object UploadPlan {
    private const val LIGHT_DIR = "version-legere"
    private const val SEG_DIR = "morceaux"

    private fun isMedia(f: File, encrypt: Boolean) = (f.name.endsWith(".mp4.age") || (!encrypt && f.name.endsWith(".mp4"))) && f.isFile
    fun stamp(f: File) = "${f.lastModified()}:${f.length()}"
    private fun mark(f: File, id: String) = File(f.parentFile, f.name + ".ok-" + id)
    private fun done(f: File, id: String) = mark(f, id).exists()
    /**
     * Manifeste à (re)envoyer ; pendant la prise en cours ([throttle]), au plus toutes les 30 s, puis de moins en moins souvent
     * quand il grossit (2 Ko/s en moyenne) : sinon une prise de 3 h coûterait autant de données en manifestes qu'en vidéo légère.
     */
    private fun manifestDirty(m: File, id: String, throttle: Boolean = false) =
        m.exists() && mark(m, id).let { ok ->
            !ok.exists() || (ok.readText() != stamp(m) && (!throttle || System.currentTimeMillis() - ok.lastModified() > maxOf(30_000L, m.length() / 2)))
        }
    private fun media(dir: File, encrypt: Boolean) = dir.listFiles().orEmpty().filter { isMedia(it, encrypt) }.sortedBy { it.name }

    fun markDone(f: File, id: String, before: String) =
        mark(f, id).writeText(if (f.name.endsWith(".json") || f.name.endsWith(".tsr")) before else "")

    // "light" : versions 0.2.0 à 0.2.3
    private fun lightDir(s: File) = File(s, LIGHT_DIR).takeIf { it.exists() } ?: File(s, "light")
    /** morceaux/ (caméra principale) et morceaux-avant/ (double caméra) */
    private fun segDirs(s: File) = s.listFiles { f -> f.isDirectory && f.name.startsWith(SEG_DIR) }.orEmpty().sortedBy { it.name }
    /** Gros fichier (morceau HD ou fichier complet), par opposition à la version légère et aux manifestes. */
    fun big(root: File, f: File) = f.parentFile?.name.orEmpty().startsWith(SEG_DIR) || isComplete(root, f)

    fun isComplete(root: File, f: File) = f.parentFile?.parentFile == root && (f.name.endsWith(".mp4") || f.name.endsWith(".mp4.age"))

    fun pending(root: File, id: String, metered: Boolean, fullOnMobile: Boolean, encrypt: Boolean = false, live: String? = null, assembling: Boolean = false): List<File> {
        val sessions = root.listFiles { f -> f.isDirectory }?.sortedBy { it.name }.orEmpty()
        val light = ArrayList<File>(); val meta = ArrayList<File>(); val whole = ArrayList<File>(); val full = ArrayList<File>()
        for (s in sessions) {
            val lightDir = lightDir(s)
            val complete = if (assembling) emptyList() else media(s, encrypt)
            val completeDone = complete.isNotEmpty() && complete.all { done(it, id) }
            for (dir in listOf(s, lightDir)) {
                dir.listFiles { f -> f.name.startsWith("manifest") && (f.name.endsWith(".json") || f.name.endsWith(".tsr")) && f.isFile }
                    .orEmpty().sortedBy { it.name }.filter { manifestDirty(it, id, throttle = s.name == live) }.forEach { meta += it }
            }
            if (completeDone) continue
            // Toujours envoyée en entier (environ 7 % de données en plus) : elle comble les morceaux HD jamais arrivés si le téléphone est détruit.
            light += media(lightDir, encrypt).filter { !done(it, id) }
            // Les gros fichiers attendent le Wi-Fi seulement si une version légère a été produite pour cette prise
            // (on regarde le dossier, pas les fichiers : ils peuvent avoir été supprimés après envoi).
            val holdBig = metered && !fullOnMobile && lightDir.isDirectory && File(lightDir, "manifest.json").exists()
            if (holdBig) continue
            segDirs(s).forEach { d -> full += media(d, encrypt).filter { !done(it, id) } }
            whole += complete.filter { !done(it, id) }
        }
        return light + meta + full + whole
    }

    /**
     * Vidéos d'une prise dont plus AUCUNE destination n'a besoin : elles peuvent quitter le téléphone (réglage).
     * [dests] : identifiant, et vrai si la destination assemble elle-même les morceaux.
     */
    fun deletable(session: File, dests: List<Pair<String, Boolean>>): List<File> {
        if (dests.isEmpty()) return emptyList()
        val all = { d: File -> media(d, false) + media(d, true).filter { it.name.endsWith(".age") } }
        val complete = all(session).distinct(); val segs = segDirs(session).flatMap(all).distinct(); val light = all(lightDir(session)).distinct()
        fun completeDone(id: String) = complete.isNotEmpty() && complete.all { done(it, id) }
        fun segsDone(id: String) = segs.all { done(it, id) }
        fun needed(f: File, id: String, assembling: Boolean): Boolean = when {
            f in complete -> if (assembling) !segsDone(id) else !done(f, id)
            done(f, id) -> false
            else -> assembling || !completeDone(id)
        }
        return (complete + segs + light).filter { f -> dests.none { (id, asm) -> needed(f, id, asm) } }
    }
}
