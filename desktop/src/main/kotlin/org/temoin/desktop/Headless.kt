package org.temoin.desktop

import org.temoin.Age
import java.io.File

/**
 * Récepteur sans fenêtre, pour un ordinateur sans écran (mini-serveur, vieux PC, Raspberry Pi) :
 *   Temoin --sans-fenetre [--reglages DOSSIER] [--dossier DOSSIER] [--port N] [--code] [--cle-fichier FICHIER] [--attente SECONDES]
 * --code affiche le code d'appairage à coller dans l'app (il contient le mot de passe de réception).
 * --essai-avis : essaie seulement de parler au service qui prévient les téléphones, avec une adresse qui n'existe pas. Réussi s'il la refuse.
 * --attente : silence au bout duquel un enregistrement interrompu est assemblé (120 secondes par défaut).
 */
object Headless {
    fun run(args: List<String>) {
        fun opt(n: String) = args.indexOf(n).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        fun say(m: String) = println("${java.time.LocalTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)}  $m")
        if ("--essai-avis" in args) {
            val keys = WebPush.newKeys(); val nobody = WebPush.Phone("https://fcm.googleapis.com/fcm/send/adresse-qui-n-existe-pas", WebPush.raw(WebPush.newKeys().public), ByteArray(16))
            val code = runCatching { WebPush.send(byteArrayOf(1), nobody, keys) }.getOrElse { say("$it"); 0 }
            say("Réponse du service d'avis : $code"); kotlin.system.exitProcess(if (code in 400..499) 0 else 1)
        }
        val config = File(opt("--reglages") ?: File(System.getProperty("user.home"), ".temoin").path); val only = OnlyOne(config)
        if (!only.first()) { say("Témoin est déjà ouvert avec ces réglages."); kotlin.system.exitProcess(2) }
        lateinit var assembler: Assembler
        val receiver = Receiver(config, { assembler.onReceived(it) }, ::say)
        val notices = Notices(config, ::say, { receiver.takesHere() }).also { receiver.notices = it }
        opt("--dossier")?.let { receiver.folder = File(it).absoluteFile }
        opt("--port")?.toIntOrNull()?.let { receiver.port = it }
        assembler = Assembler({ receiver.folder }, ::say, idleMs = (opt("--attente")?.toLongOrNull() ?: 120) * 1000, onGone = { notices.gone(it) })
        opt("--cle-fichier")?.let { f -> assembler.identities = File(f).readLines().filter { it.trim().uppercase().startsWith("AGE-SECRET-KEY-") }.map { Age.parseIdentity(it) } }
        while (true) try { receiver.start(); break }
            catch (e: java.net.BindException) { say("Le port ${receiver.port} est déjà utilisé : Témoin est sans doute déjà ouvert."); kotlin.system.exitProcess(2) }
            catch (e: java.io.IOException) { say("Démarrage impossible : ${e.message}. Nouvel essai dans 15 s."); Thread.sleep(15_000) }
        assembler.start()
        val a = receiver.addresses()
        say(if (a.isEmpty()) "Aucun réseau trouvé." else "Adresses : " + a.joinToString("  ") { it.url + if (it.tailscale) " (Tailscale)" else "" })
        if ("--code" in args) receiver.pairingCode(a).let { println(it); say("Numéro de contrôle : ${org.temoin.PairingCode.parse(it)?.control} (le téléphone doit afficher le même)") } else say("Ajoutez --code pour afficher le code d'appairage à coller dans l'app.")
        Runtime.getRuntime().addShutdownHook(Thread { receiver.stop(); assembler.stop(); only.release() })
        Thread.currentThread().join()
    }
}
