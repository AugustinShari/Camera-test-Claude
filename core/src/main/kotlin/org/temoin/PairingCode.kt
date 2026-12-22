package org.temoin

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Code d'appairage affiché en QR par le logiciel d'ordinateur et scanné par l'app : aucune adresse à taper.
 * Il contient l'identité du récepteur (empreinte SHA-256 de son certificat), transmise par l'écran et donc
 * hors du réseau : le téléphone ne peut pas être trompé par un autre appareil qui se ferait passer pour l'ordinateur.
 * Plusieurs adresses (Tailscale d'abord, puis Wi-Fi local) : l'app utilise la première qui répond.
 */
data class PairingCode(val user: String, val password: String, val fingerprint: String, val urls: List<String>) {
    fun encode(): String = buildString {
        append(PREFIX).append("v=1&u=").append(enc(user)).append("&p=").append(enc(password))
        append("&f=").append(fingerprint.replace(":", "").lowercase())
        urls.forEach { append("&a=").append(enc(it)) }
    }

    /**
     * Numéro affiché des deux côtés quand le code est collé : une autre app du téléphone peut remplacer le contenu du presse-papiers.
     * Il dépend du mot de passe, qu'elle ne connaît pas : elle ne peut pas fabriquer un code qui donne le même numéro.
     */
    val control: String get() = java.security.MessageDigest.getInstance("SHA-256").digest("controle\n$user\n$password\n${fingerprint.replace(":", "").lowercase()}".toByteArray())
        .take(7).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xff) }.mod(100_000_000L).toString().padStart(8, '0').chunked(4).joinToString(" ")

    companion object {
        const val PREFIX = "temoin://ordinateur?"
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")

        /** Lit un code ; renvoie null si ce n'est pas un code Témoin, lève IllegalArgumentException s'il est abîmé. */
        fun parse(text: String): PairingCode? {
            val t = text.trim()
            if (!t.startsWith(PREFIX)) return null
            val params = t.removePrefix(PREFIX).split('&').filter { it.contains('=') }.map { it.substringBefore('=') to dec(it.substringAfter('=')) }
            fun one(k: String) = params.firstOrNull { it.first == k }?.second ?: throw IllegalArgumentException("QR code incomplet ($k)")
            require(one("v") == "1") { "QR code d'une version plus récente du logiciel : mettez l'app à jour" }
            val f = one("f")
            require(Regex("[0-9a-f]{64}").matches(f)) { "Empreinte illisible dans le QR code" }
            val urls = params.filter { it.first == "a" }.map { it.second }.filter { u ->
                runCatching { URI(u).let { it.scheme == "https" && it.host != null && it.port > 0 } }.getOrDefault(false)
            }
            require(urls.isNotEmpty()) { "Aucune adresse dans le QR code : vérifiez que l'ordinateur est relié au réseau" }
            return PairingCode(one("u"), one("p"), f.uppercase().chunked(2).joinToString(":"), urls)
        }
    }
}
