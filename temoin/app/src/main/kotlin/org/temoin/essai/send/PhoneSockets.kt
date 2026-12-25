package org.temoin.essai.send

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import org.temoin.contrat.Journal
import org.temoin.envoi.SocketTuner
import java.net.Socket

/**
 * Demande à Android d'abandonner une connexion dont plus rien ne revient. Sans cela, après une coupure muette (tunnel,
 * ascenseur), il attend jusqu'à 30 s alors que le réseau est déjà revenu. Un réseau lent mais vivant n'est pas coupé.
 */
class PhoneSockets(private val journal: Journal) : SocketTuner {
    override fun tune(socket: Socket, deadMs: Int) {
        socket.tcpNoDelay = true // crée la connexion auprès du système, sans l'ouvrir
        socket.keepAlive = true
        ParcelFileDescriptor.fromSocket(socket).use { p ->
            fun set(option: Int, value: Int) =
                Os.setsockoptInt(p.fileDescriptor, OsConstants.IPPROTO_TCP, option, value)
            try {
                set(OsConstants.TCP_USER_TIMEOUT, deadMs)
                // Pendant l'attente d'une réponse, rien ne part : une petite sonde vérifie que le chemin tient.
                set(KEEP_IDLE, 2)
                set(KEEP_INTERVAL, 2)
                set(KEEP_COUNT, 3)
            } catch (e: ErrnoException) { // l'envoi marche quand même, avec plus d'attente après une coupure
                journal.note("réseau", "connexion non surveillée", e)
            }
        }
    }

    /** Constantes de Linux, absentes de celles d'Android. */
    private companion object {
        const val KEEP_IDLE = 4
        const val KEEP_INTERVAL = 5
        const val KEEP_COUNT = 6
    }
}
