package org.temoin.envoi

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.coroutines.resume

/** Ce qui compte dans une réponse. */
internal class Reply(val code: Int, private val headers: okhttp3.Headers) {
    val diskFull get() = headers["X-Temoin-Disque"] == "plein"

    val take get() = headers["X-Temoin-Prise"]
    val noticeKey get() = headers["X-Temoin-Avis"]

    /** Pour une demande dont le succès veut dire que l'ordinateur est là et nous reconnaît. */
    fun answer(good: Boolean): Answer = when {
        good -> Answer.Kept
        code == 401 -> Answer.WrongPassword
        code == 507 -> Answer.Full
        code == 408 || code == 429 || code >= 500 -> Answer.Busy(code)
        else -> Answer.Refused(code)
    }
}

/** Fait la demande ; abandonnée aussitôt si l'appelant est arrêté. Une erreur de réseau devient une [Answer]. */
internal suspend fun Call.reply(read: (Reply) -> Answer): Answer = suspendCancellableCoroutine { waiting ->
    waiting.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            val reply = response.use { Reply(it.code, it.headers) }
            waiting.resume(read(reply))
        }

        override fun onFailure(call: Call, e: IOException) = waiting.resume(failure(e))
    })
}

/** Le genre d'erreur, sans son texte : il contient l'adresse de l'ordinateur. */
internal fun failure(e: IOException): Answer {
    val causes = generateSequence<Throwable>(e) { it.cause }.take(6).toList()
    if (causes.any { it is CertificateException || it is SSLPeerUnverifiedException }) return Answer.Stranger
    return Answer.Silent(causes.joinToString(" < ") { it.javaClass.simpleName })
}
