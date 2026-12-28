package org.temoin.desktop

import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * État de Tailscale sur cet ordinateur. Tailscale relie le téléphone et l'ordinateur même s'ils sont sur des réseaux
 * différents (4G et box), sans ouvrir de port sur la box ; tout est chiffré d'un appareil à l'autre (WireGuard).
 */
object Tailscale {
    enum class State { ABSENT, DISCONNECTED, CONNECTED }
    /** [direct] : liaison en cours directe (vrai) ou par un relais de Tailscale (faux) ; null si rien ne passe en ce moment. */
    data class Phone(val name: String, val online: Boolean, val direct: Boolean? = null)
    /** [expiry] : date à laquelle Tailscale déconnectera le premier de ces appareils (180 jours après l'installation, sauf réglage contraire) ; null si jamais. */
    data class Status(val state: State, val name: String? = null, val phones: List<Phone> = emptyList(), val expiry: java.time.Instant? = null)

    private val windows = System.getProperty("os.name").startsWith("Windows")
    private val mac = System.getProperty("os.name").startsWith("Mac")
    private const val WIN_DIR = "C:\\Program Files\\Tailscale"
    private const val MAC_EXE = "/Applications/Tailscale.app/Contents/MacOS/Tailscale"

    /** Programme de commande de Tailscale : celui du système, ou celui indiqué par TEMOIN_TAILSCALE (installation particulière). */
    private fun commands(): List<List<String>> = System.getenv("TEMOIN_TAILSCALE")?.takeIf { it.isNotBlank() }?.let { listOf(it.split(' ')) }
        ?: commands(windows, mac)

    /**
     * Seulement les endroits propres à ce système. Sous Windows, jamais un nom seul, cherché d'abord dans le dossier courant, ni un chemin de Mac, qui y
     * désigne la racine du disque : un autre compte de l'ordinateur pourrait y déposer son propre programme.
     */
    internal fun commands(windows: Boolean, mac: Boolean) =
        if (windows) listOf(listOf("$WIN_DIR\\tailscale.exe")) else listOfNotNull(listOf("tailscale"), listOf(MAC_EXE).takeIf { mac })

    fun status(): Status {
        var installed = false
        for (cmd in commands()) {
            val out = runCatching {
                val p = ProcessBuilder(cmd + listOf("status", "--json")).redirectErrorStream(false).start()
                installed = true
                val reader = java.util.concurrent.CompletableFuture.supplyAsync { p.inputStream.bufferedReader().readText() }
                if (!p.waitFor(4, TimeUnit.SECONDS)) { p.destroyForcibly(); return@runCatching null }
                reader.get(1, TimeUnit.SECONDS)
            }.getOrNull() ?: continue
            return parse(out) ?: continue
        }
        return Status(if (installed) State.DISCONNECTED else State.ABSENT)
    }

    internal fun parse(json: String): Status? = runCatching {
        val j = JSONObject(json)
        val name = j.optJSONObject("Self")?.optString("DNSName")?.trimEnd('.')?.takeIf { it.isNotBlank() }
        val peers = j.optJSONObject("Peer")
        val mobiles = peers?.keySet().orEmpty().map { peers!!.getJSONObject(it) }.filter { it.optString("OS").lowercase() in setOf("android", "ios") }
        val expiry = (mobiles + listOfNotNull(j.optJSONObject("Self"))).mapNotNull { d -> runCatching { java.time.Instant.parse(d.getString("KeyExpiry")) }.getOrNull() }.minOrNull()
        val phones = mobiles.map { Phone(it.optString("DNSName").substringBefore('.').ifBlank { it.optString("HostName") }, it.optBoolean("Online"),
                if (it.optBoolean("Active")) it.optString("CurAddr").isNotBlank() else null) }.sortedBy { it.name }
        Status(if (j.optString("BackendState") == "Running") State.CONNECTED else State.DISCONNECTED, name, phones, expiry)
    }.getOrNull()

    /** Ouvre l'application Tailscale installée ; faux si ce n'est pas possible depuis ce programme (Linux : ligne de commande). */
    fun open(): Boolean = runCatching {
        when {
            windows -> { ProcessBuilder(File(WIN_DIR, "tailscale-ipn.exe").path).start(); true }
            mac -> { ProcessBuilder("open", "-a", "Tailscale").start(); true }
            else -> false
        }
    }.getOrDefault(false)

    const val DOWNLOAD = "https://tailscale.com/download"
    const val MACHINES = "https://login.tailscale.com/admin/machines"
    const val LINUX_COMMAND = "sudo tailscale up"
}
