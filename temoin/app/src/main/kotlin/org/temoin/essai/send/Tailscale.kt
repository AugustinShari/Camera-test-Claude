package org.temoin.essai.send

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri

/** Où en est la liaison hors de la maison : la prochaine chose à faire, une seule à la fois. */
enum class Outside { NOT_INSTALLED, OFF, COMPUTER_WITHOUT, READY }

/**
 * Tailscale relie le téléphone et l'ordinateur où qu'ils soient, sans rien ouvrir sur la box. Témoin ne le commande
 * pas : il regarde seulement s'il est là, et guide la personne. L'envoi, lui, reste chiffré par Témoin de bout en bout.
 */
class Tailscale(private val context: Context) {
    /** [computer] : adresses de l'ordinateur, telles que lues dans son code. */
    fun state(computer: List<String>): Outside = when {
        !installed() -> Outside.NOT_INSTALLED
        !connected() -> Outside.OFF
        computer.none { isTailscale(Uri.parse(it).host) } -> Outside.COMPUTER_WITHOUT
        else -> Outside.READY
    }

    /** L'écran de Tailscale, ou sa page dans la boutique du téléphone. */
    fun open(): Intent = context.packageManager.getLaunchIntentForPackage(APP)
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$APP"))

    private fun installed() = try {
        context.packageManager.getPackageInfo(APP, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false // la réponse attendue s'il n'est pas là
    }

    /** Un autre VPN ne compte pas : celui-ci doit porter une adresse de Tailscale. */
    @Suppress("DEPRECATION") // demandé pendant que la personne regarde l'écran, pas suivi en continu
    private fun connected(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager.allNetworks.any { n ->
            manager.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true &&
                manager.getLinkProperties(n)?.linkAddresses.orEmpty().any { isTailscale(it.address.hostAddress) }
        }
    }

    companion object {
        private const val APP = "com.tailscale.ipn"

        /** Adresses 100.64.0.0 à 100.127.255.255, ou nom en « .ts.net ». */
        fun isTailscale(host: String?): Boolean {
            if (host == null) return false
            if (host.endsWith(".ts.net")) return true
            val p = host.split('.').map { it.toIntOrNull() ?: return false }
            return p.size == 4 && p[0] == 100 && p[1] in 64..127
        }
    }
}
