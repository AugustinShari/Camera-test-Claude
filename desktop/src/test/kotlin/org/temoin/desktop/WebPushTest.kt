package org.temoin.desktop

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.temoin.Notice
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECPrivateKeySpec
import kotlin.io.path.createTempDirectory

/** Avis au téléphone : chiffrement contrôlé avec l'exemple officiel, et règles de docs/ECHANGE.md, partie 9. */
class WebPushTest {
    private val config = createTempDirectory("avis").toFile()
    private val logs = ArrayList<String>()
    private val sent = ArrayList<Pair<String, ByteArray>>()
    private var answer = 201
    private fun notices() = Notices(config, { logs += it }) { b, p, _ -> if (answer == 0) throw IOException("pas de réseau"); sent += p.url to b; answer }
    private fun url(n: Int) = "https://fcm.googleapis.com/fcm/send/telephone-numero-$n:abcdefgh"
    private fun address(url: String) = JSONObject().put("url", url).put("p256dh", UA_PUBLIC).put("auth", AUTH).toString().toByteArray()

    /** RFC 8291, annexe A : mêmes entrées, même résultat, octet pour octet. */
    @Test fun theOfficialExampleGivesTheOfficialResult() {
        val public = WebPush.publicKey(WebPush.bytes("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8"))
        val private = KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, WebPush.bytes("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw")), (public as ECPublicKey).params))
        val got = WebPush.encrypt("When I grow up, I want to be a watermelon".toByteArray(), WebPush.Phone(url(1), WebPush.bytes(UA_PUBLIC), WebPush.bytes(AUTH)), WebPush.bytes("DGv6ra1nlYgDCS1FRnbzlw"), KeyPair(public, private))
        assertEquals("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN", WebPush.text(got))
    }

    @Test fun theAuthorizationIsSignedForGoogleOnly() {
        val keys = WebPush.newKeys(); val a = WebPush.authorization(url(1), keys, 1_000)
        val (head, claim, sign) = a.substringAfter("t=").substringBefore(",").split('.')
        assertEquals("https://fcm.googleapis.com", JSONObject(WebPush.bytes(claim).decodeToString()).getString("aud"))
        assertTrue(Signature.getInstance("SHA256withECDSAinP1363Format").run { initVerify(keys.public); update("$head.$claim".toByteArray()); verify(WebPush.bytes(sign)) })
        assertArrayEquals(WebPush.raw(keys.public), WebPush.bytes(a.substringAfter("k=")))
    }

    /** Un téléphone volé connaît le mot de passe : il ne doit pas pouvoir faire écrire cet ordinateur n'importe où. */
    @Test fun onlyGoogleAddressesAreAccepted() {
        val n = notices()
        for (bad in listOf("http://fcm.googleapis.com/fcm/send/abcdefghijklmnopqrstuvwxyz", "https://192.168.1.1/fcm/send/abcdefghijklmnopqrstuvwxyz", "https://fcm.googleapis.com.voleur.example/fcm/send/abcdefghijklmnopqrstuvwxyz",
            "https://voleur@fcm.googleapis.com/fcm/send/abcdefghijklmnopqrstuvwxyz", "https://fcm.googleapis.com/fcm/send/../../v1/abcdefghijklmnopqrst", "https://fcm.googleapis.com:8443/fcm/send/abcdefghijklmnopqrstuvwxyz", "https://fcm.googleapis.com/fcm/send/%zzabcdefghijklmnopqrstuvwxyz")) assertFalse(bad, n.register(address(bad)))
        assertFalse("clé hors de la courbe", n.register(JSONObject().put("url", url(1)).put("p256dh", WebPush.text(ByteArray(65) { if (it == 0) 4 else 7 })).put("auth", AUTH).toString().toByteArray()))
        assertFalse(n.register("n'importe quoi".toByteArray())); n.gone(listOf(TAKE)); n.flush(); assertTrue(sent.isEmpty())
        assertTrue(n.register(address(url(1))))
    }

    @Test fun severalDeletionsMakeOneNoticeWithoutAnyName() {
        val n = notices(); n.register(address(url(1))); n.gone(listOf(TAKE), 60_000); n.gone(listOf("autre"), 60_000); n.flush()
        assertEquals(1, sent.size); assertEquals(setOf(Notice.mark(TAKE), Notice.mark("autre")), Notice.parse(sent[0].second))
        assertFalse(TAKE in sent[0].second.decodeToString()); n.flush(); assertEquals("dit une seule fois", 1, sent.size)
    }

    /** Pas de réseau, puis logiciel fermé et rouvert : l'avis part quand même, avec la même clé. */
    @Test fun aNoticeWaitsForTheNetwork() {
        answer = 0; val n = notices(); n.register(address(url(1))); n.gone(listOf(TAKE), 60_000); n.flush(); n.close(); assertTrue(sent.isEmpty())
        answer = 201; val again = notices(); assertEquals(n.key, again.key); again.flush(); assertEquals(1, sent.size)
    }

    @Test fun aPhoneThatStoppedListeningIsForgotten() {
        answer = 410; val n = notices(); n.register(address(url(1))); n.gone(listOf(TAKE), 60_000); n.flush(); assertEquals(1, sent.size)
        n.gone(listOf(TAKE), 60_000); n.flush(); assertEquals(1, sent.size)
    }

    @Test fun tenPhonesAtMost() {
        val n = notices(); repeat(12) { assertTrue(n.register(address(url(it)))) }; n.gone(listOf(TAKE), 60_000); n.flush()
        assertEquals((2..11).map(::url).toSet(), sent.map { it.first }.toSet())
    }

    /** Téléphone volé : après « changer le mot de passe », il n'apprend plus rien. */
    @Test fun aNewPasswordSilencesTheStolenPhone() {
        val r = Receiver(config, { }) { logs += it }; val n = notices(); r.notices = n
        n.register(address(url(1))); r.newPassword(); n.gone(listOf(TAKE), 60_000); n.flush(); assertTrue(sent.isEmpty())
    }

    /** Fichier des avis impossible à écrire : le logiciel s'ouvre, reçoit et prévient quand même. */
    @Test fun anUnwritableFileStopsNothing() {
        File(config, "avis.json.nouveau").mkdirs() // à la place du fichier de passage
        val n = notices(); assertTrue(n.register(address(url(1)))); n.gone(listOf(TAKE), 60_000); n.flush(); assertEquals(1, sent.size)
        assertEquals("dit une fois", 1, logs.count { "non enregistrés" in it })
        File(config, "avis.json.nouveau").delete(); n.flush(); assertEquals("gardé dès que possible", n.key, notices().key)
    }

    /** Disque débranché : le dossier des vidéos est introuvable, personne n'est alarmé. */
    @Test fun anUnpluggedDiskHoldsTheNotices() {
        var here: List<String>? = null
        val n = Notices(config, { logs += it }, { here }) { b, p, _ -> sent += p.url to b; 201 }
        n.register(address(url(1))); n.gone(listOf(TAKE), 60_000); n.flush(); assertTrue(sent.isEmpty())
        here = emptyList(); n.flush(); assertEquals(1, sent.size)
    }

    private companion object {
        const val TAKE = "2026-12-26_10-00-00_abcdefgh"
        const val UA_PUBLIC = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"
        const val AUTH = "BTBZMqHH6r4Tts7J_aSIgg"
    }

    /** Google transporte l'avis chiffré : sa taille ne doit pas dire combien de vidéos sont parties. */
    @Test fun theSizeOfANoticeTellsNothing() {
        fun marks(n: Int) = (1..n).map { Notice.mark("prise $it") }
        for (n in listOf(1, 5, 100)) { assertEquals(Notice.encode(marks(1)).size, Notice.encode(marks(n)).size); assertEquals(marks(n).toSet(), Notice.parse(Notice.encode(marks(n)))) }
    }
}
