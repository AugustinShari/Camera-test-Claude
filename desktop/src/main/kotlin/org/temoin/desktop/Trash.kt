package org.temoin.desktop

import java.awt.Desktop
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Où vont les enregistrements supprimés. Windows efface pour de bon, sans le dire, ce qu'il ne peut pas mettre à la corbeille : clé USB, dossier réseau,
 * corbeille désactivée, vidéo trop grosse pour elle. Au moindre doute, c'est donc un dossier ordinaire du même disque, que la personne vide elle-même.
 */
internal class Trash(private val reception: () -> File, private val settings: () -> String? = ::windowsSettings) {
    val folder: File get() = File(reception(), FOLDER)

    /** La corbeille du système rendra-t-elle bien ces fichiers ? */
    fun binKeeps(files: List<File>): Boolean = runCatching {
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)) return false
        if (!windows) return true // Mac refuse de lui-même quand il ne peut pas
        val root = reception().canonicalFile.toPath().root ?: return false
        val store = Files.getFileStore(reception().toPath())
        val bin = File(root.toFile(), "\$Recycle.Bin")
        // Ce qu'elle contient déjà compte aussi : pleine, elle efface d'elle-même les plus anciens.
        !root.toString().startsWith("\\\\") && store.getAttribute("volume:isRemovable") == false && bin.isDirectory &&
            size(bin) + files.sumOf(::size) <= limit(settings() ?: return false, store.totalSpace)
    }.getOrDefault(false)

    private fun size(f: File) = f.walkTopDown().onFail { _, _ -> }.filter { it.isFile }.sumOf { it.length() }

    /** Faux : rien n'a bougé, le fichier est retenu par un autre logiciel. */
    fun take(f: File, bin: Boolean): Boolean = if (bin) runCatching { Desktop.getDesktop().moveToTrash(f) }.getOrDefault(false) else runCatching {
        folder.mkdirs(); var dst = File(folder, f.name); var i = 2
        while (dst.exists()) dst = File(folder, "${f.name.removeSuffix(".mp4")} (${i++})" + if (f.name.endsWith(".mp4")) ".mp4" else "")
        Files.move(f.toPath(), dst.toPath()); true
    }.getOrDefault(false)

    companion object {
        const val FOLDER = "Supprimees"
        private val windows = System.getProperty("os.name").startsWith("Windows")

        /** Réglages de la corbeille de ce compte ; null s'ils ne se lisent pas. */
        private fun windowsSettings(): String? = runCatching {
            val base = "Software\\Microsoft\\Windows\\CurrentVersion"
            listOf("HKCU\\$base\\Explorer\\BitBucket", "HKCU\\$base\\Policies\\Explorer", "HKLM\\$base\\Policies\\Explorer").joinToString("\n") { key ->
                val p = ProcessBuilder(File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\reg.exe").path, "query", key, "/s").redirectErrorStream(true).start()
                val text = p.inputStream.bufferedReader().readText(); if (!p.waitFor(5, TimeUnit.SECONDS)) { p.destroyForcibly(); error("trop long") }
                text
            }
        }.getOrNull()

        /**
         * Taille acceptée sans crainte, en octets : la moitié de la plus petite corbeille réglée sur cet ordinateur, à défaut de celle que Windows donne à un
         * disque de cette taille (un dixième des 40 premiers Go, un vingtième du reste). Zéro si l'une d'elles est désactivée.
         */
        internal fun limit(settings: String, disk: Long): Long {
            fun values(name: String) = Regex("\\b$name\\s+REG_DWORD\\s+0x([0-9a-fA-F]+)").findAll(settings).map { it.groupValues[1].toLong(16) }.toList()
            if ((values("NukeOnDelete") + values("NoRecycleFiles")).any { it != 0L }) return 0
            val forty = 40L shl 30; val usual = minOf(disk, forty) / 10 + maxOf(0, disk - forty) / 20
            return minOf(usual, values("MaxCapacity").minOrNull()?.let { it shl 20 } ?: usual) / 2
        }
    }
}
