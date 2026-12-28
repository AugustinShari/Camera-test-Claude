package org.temoin.essai.send

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import org.temoin.contrat.Journal
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.embedded_fcm_distributor.impl.FirebaseReceiver
import java.io.File

/**
 * Le canal par où l'ordinateur prévient à tout moment (docs/ECHANGE.md, partie 9). Témoin fermé n'écoute rien et ne se
 * réveille pas : c'est Android qui l'ouvre quand un avis arrive, par la connexion que le téléphone a déjà avec Google.
 * Sans les services de Google, il n'y a pas d'avis, et l'ouverture de Témoin suffit comme avant.
 */
class NoticeLine(private val context: Context, private val journal: Journal) {
    private val leaving = File(context.noBackupFilesDir, "avis-a-rendre.txt")

    /**
     * Le récepteur des avis n'est ouvert qu'à Google, par une autorisation que Google déclare. Sur un téléphone sans
     * Google, n'importe quelle application pourrait la déclarer à sa place, et le faire tomber en pleine prise.
     */
    init {
        val google = try {
            context.packageManager.getApplicationInfo(GOOGLE, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
        val state = if (google) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val door = ComponentName(context, FirebaseReceiver::class.java)
        context.packageManager.setComponentEnabledSetting(door, state, PackageManager.DONT_KILL_APP)
        if (!google) journal.note("avis", "pas de services Google : récepteur fermé")
    }

    /** Demande une adresse dont seul l'ordinateur qui a [key] pourra se servir ; elle arrive à [NoticeService]. */
    fun open(computer: String, key: String) = tried("adresse demandée") {
        UnifiedPush.saveDistributor(context, context.packageName)
        UnifiedPush.register(context, computer, vapid = key)
    }

    /** Cet ordinateur n'est plus relié : son adresse sera rendue à Google, avec du réseau, par [settle]. */
    fun close(computer: String) = tried("adresse à rendre") {
        leaving.writeText((left() + computer).distinct().joinToString("\n"))
    }

    /**
     * Rend les adresses devenues inutiles. À n'appeler qu'avec du réseau : la bibliothèque oublie l'adresse sans
     * réessayer, et Témoin fermé serait réveillé pour rien à chaque vidéo supprimée là-bas.
     */
    fun settle() {
        val computers = left().ifEmpty { return }
        for (c in computers) tried("adresse rendue") { UnifiedPush.unregister(context, c) }
        tried("plus rien à rendre") { leaving.delete() }
    }

    private fun left() = if (leaving.exists()) leaving.readLines().filter { it.isNotEmpty() } else emptyList()

    /** Les clés sont gardées par le coffre d'Android, qui peut refuser : jamais au prix de l'envoi des vidéos. */
    private fun tried(what: String, action: () -> Unit) = try {
        action()
        journal.note("avis", what)
    } catch (e: Exception) {
        journal.note("avis", "$what : impossible", e)
    }

    private companion object { const val GOOGLE = "com.google.android.gms" }
}
