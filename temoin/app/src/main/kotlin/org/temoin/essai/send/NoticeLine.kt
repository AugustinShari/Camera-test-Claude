package org.temoin.essai.send

import android.content.Context
import org.temoin.contrat.Journal
import org.unifiedpush.android.connector.UnifiedPush

/**
 * Le canal par où l'ordinateur prévient à tout moment (docs/ECHANGE.md, partie 9). Témoin fermé n'écoute rien et ne se
 * réveille pas : c'est Android qui l'ouvre quand un avis arrive, par la connexion que le téléphone a déjà avec Google.
 * Sans les services de Google, il n'y a pas d'avis, et l'ouverture de Témoin suffit comme avant.
 */
class NoticeLine(private val context: Context, private val journal: Journal) {
    /** Demande une adresse dont seul l'ordinateur qui a [key] pourra se servir ; elle arrive à [NoticeService]. */
    fun open(computer: String, key: String) = tried("adresse demandée") {
        UnifiedPush.saveDistributor(context, context.packageName)
        UnifiedPush.register(context, computer, vapid = key)
    }

    /** Cet ordinateur n'est plus relié : son adresse ne vaut plus rien. */
    fun close(computer: String) = tried("adresse rendue") { UnifiedPush.unregister(context, computer) }

    /** Les clés sont gardées par le coffre d'Android, qui peut refuser : jamais au prix de l'envoi des vidéos. */
    private fun tried(what: String, action: () -> Unit) = try {
        action()
        journal.note("avis", what)
    } catch (e: Exception) {
        journal.note("avis", "$what : impossible", e)
    }
}
