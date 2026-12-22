package org.temoin.desktop

import java.net.InetAddress
import java.net.UnknownHostException
import java.net.spi.InetAddressResolver
import java.net.spi.InetAddressResolverProvider
import java.util.stream.Stream

/**
 * Supprime la recherche du nom d'un appareil à partir de son adresse (DNS inversé) dans tout le logiciel.
 *
 * Le serveur HTTPS de Java la fait à chaque connexion, AVANT la poignée de main sécurisée. Or beaucoup de box, et Windows, mettent
 * 5 s ou plus à répondre pour une adresse locale ou Tailscale : le téléphone abandonnait avant (défaut trouvé sur le banc d'essai).
 * Ce nom ne sert à rien ici. La recherche normale (nom vers adresse) reste celle du système.
 *
 * Chargé par Java au démarrage : META-INF/services/java.net.spi.InetAddressResolverProvider.
 */
class NoReverseLookup : InetAddressResolverProvider() {
    override fun name() = "temoin-sans-dns-inverse"
    override fun get(configuration: Configuration): InetAddressResolver = object : InetAddressResolver {
        private val system = configuration.builtinResolver()
        override fun lookupByName(host: String, policy: InetAddressResolver.LookupPolicy): Stream<InetAddress> = system.lookupByName(host, policy)
        override fun lookupByAddress(addr: ByteArray): String = throw UnknownHostException("recherche inversée désactivée") // Java utilise alors l'adresse
    }
}
