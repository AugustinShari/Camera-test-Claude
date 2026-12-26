package org.temoin.essai.send

import org.json.JSONObject
import org.temoin.Notice
import org.temoin.essai.TemoinApp
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/** Ouvert par Android quand Google donne une adresse ou apporte un avis. Quelques instants, puis plus rien. */
class NoticeService : PushService() {
    private val app get() = application as TemoinApp

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        val keys = endpoint.pubKeySet ?: return app.diagnostics.note("avis", "adresse reçue sans sa clé")
        val address = JSONObject().put("url", endpoint.url).put("p256dh", keys.pubKey).put("auth", keys.auth)
        app.sending.noticeAddress(instance, address.toString().toByteArray())
    }

    /** Traité sur-le-champ, sans réseau : Android peut refermer l'application juste après. */
    override fun onMessage(message: PushMessage, instance: String) {
        if (!message.decrypted) return app.diagnostics.note("avis", "message illisible, ignoré")
        app.sending.noticed(instance, Notice.parse(message.content))
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) =
        app.diagnostics.note("avis", "pas d'adresse ($reason) : la prochaine ouverture réessaiera")

    override fun onUnregistered(instance: String) = app.diagnostics.note("avis", "plus d'adresse")
}
